package com.example.nearestcirclek

import android.content.Intent
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarLocation
import androidx.car.app.model.Distance
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.DurationSpan
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Metadata
import androidx.car.app.model.Place
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.PlaceMarker
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A host-drawn map with the nearest places for a [Category], each showing driving distance
 * and time from the car. Where it searches depends on [mode]: ahead on the road the car is
 * on, along the route to a destination, or near the car.
 * Tapping a row hands the place to the car's navigation app.
 */
class ResultsScreen(
    carContext: CarContext,
    private val category: Category,
    private val mode: SearchMode,
) : Screen(carContext) {

    private val destination = (mode as? SearchMode.ToDestination)?.destination

    private sealed interface UiState {
        data object Loading : UiState
        /** "Längs denna vägen": finding the direction of travel and the road (a pop-up). */
        data object FindingDirection : UiState
        /**
         * [detourKm] is the max deviation used, or null when searching near the car. [plan]
         * is the search the results came from (the driver may change the chains later).
         */
        data class Loaded(
            val stations: List<Station>,
            val carLat: Double,
            val carLon: Double,
            val detourKm: Int?,
            val plan: SearchPlan,
            /** Ids of the places to number 1, 2, 3; null to number the first group's chains. */
            val numberedIds: Set<String>? = null,
        ) : UiState
        data class Error(val messageRes: Int) : UiState
    }

    /** The max deviation from the road or route, or null when searching near the car. */
    private fun currentDetourKm(): Int? = if (mode == SearchMode.Nearest) null else settings.maxDetourKm

    private val locationProvider = LocationProvider(carContext)
    private val stationRepository = StationRepository()
    private val routeRepository = RouteRepository()
    private val googleRoutes = GoogleRoutes(carContext)
    private val settings = Settings(carContext)
    private var state: UiState = UiState.Loading
    private var loadJob: Job? = null

    init {
        load()
    }

    // MessageTemplate.setTitle/setHeaderAction are deprecated in favour of setHeader(Header),
    // which needs a newer Car API level than the car's host may offer; keep the old calls.
    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template = when (val s = state) {
        is UiState.Error -> MessageTemplate.Builder(carContext.getString(s.messageRes))
            .setTitle(title(currentDetourKm()))
            .setHeaderAction(Action.BACK)
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.retry))
                    .setOnClickListener { load() }
                    .build(),
            )
            .build()

        UiState.Loading -> mapTemplate().setLoading(true).build()

        // Replaced by the map as soon as the direction and the road are known.
        UiState.FindingDirection -> MessageTemplate.Builder(carContext.getString(R.string.mode_no_heading))
            .setTitle(title(currentDetourKm()))
            .setHeaderAction(Action.BACK)
            .setIcon(
                CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_road))
                    .setTint(CarColor.DEFAULT)
                    .build(),
            )
            .build()

        is UiState.Loaded -> {
            // Along a route, point at the setting that would find more.
            val noItems = when {
                s.detourKm != null -> carContext.getString(R.string.no_along_route, s.detourKm)
                s.plan.pairedWith.isEmpty() -> carContext.getString(R.string.no_stations)
                else -> carContext.getString(R.string.no_combos)
            }
            val items = ItemList.Builder().setNoItemsMessage(noItems)
            val numbered = s.plan.groups.first().brands.toSet()
            // Combo rows name both chains when the driver uses more than one fuel chain.
            val namesStation = s.plan.pairedWith.isNotEmpty() && numbered.size > 1
            var number = 0
            for (station in s.stations) {
                // Number the primary chain 1, 2, 3; mark another chain with its initial ("M").
                val isNumbered = s.numberedIds?.contains(station.id) ?: (station.brand in numbered)
                val label = if (isNumbered) (++number).toString() else station.brand.markerLabel
                items.addItem(
                    stationRow(station, label, s.carLat, s.carLon, showAddress = s.stations.size <= 3, namesStation),
                )
            }
            mapTemplate(s.detourKm)
                .setItemList(items.build())
                .setActionStrip(
                    ActionStrip.Builder()
                        .addAction(
                            Action.Builder()
                                .setTitle(carContext.getString(R.string.refresh))
                                .setOnClickListener { load() }
                                .build(),
                        )
                        .build(),
                )
                .build()
        }
    }

    /**
     * "Bensin", or along a route "≤ 3 km · Bensin" with the max deviation the results were
     * searched with. The value goes first because the host cuts the title off after about 17
     * characters. (The action strip isn't used for it: newer hosts hide the strip until the
     * map is touched.) The destination itself shows on the home screen and as the map anchor.
     */
    private fun title(detourKm: Int?): String {
        val base = carContext.getString(ModeScreen.categoryTitle(category))
        return detourKm?.let { carContext.getString(R.string.results_title_detour, it, base) } ?: base
    }

    private fun mapTemplate(detourKm: Int? = currentDetourKm()) = PlaceListMapTemplate.Builder()
        .setTitle(title(detourKm))
        .setHeaderAction(Action.BACK)
        .setCurrentLocationEnabled(true)
        .apply {
            destination?.let { setAnchor(Place.Builder(CarLocation.create(it.latitude, it.longitude)).build()) }
        }

    /**
     * One result. Rows are kept to a title plus one short line ("1.2 km · 3 min") so that four
     * of them fit in the narrow portrait map panel without scrolling; the address only gets a
     * line of its own when there are at most three rows.
     */
    private fun stationRow(
        station: Station,
        label: String,
        carLat: Double,
        carLon: Double,
        showAddress: Boolean,
        namesStation: Boolean,
    ): Row {
        // Distance and time spans let the host format them in the driver's units and locale.
        val meters = station.driveMeters
            ?: StationRepository.haversineMeters(carLat, carLon, station.latitude, station.longitude)
        val seconds = station.driveSeconds
        // Each span replaces one placeholder character. EXCLUSIVE so that appending more
        // text doesn't stretch a span over it (the host then drops the span).
        val details = SpannableStringBuilder(" ").apply {
            setSpan(
                DistanceSpan.create(Distance.create(meters / 1000.0, Distance.UNIT_KILOMETERS)),
                0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            if (seconds != null) {
                append(SEPARATOR)
                append(" ")
                setSpan(DurationSpan.create(seconds.toLong()), length - 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val place = Place.Builder(CarLocation.create(station.latitude, station.longitude))
            .setMarker(PlaceMarker.Builder().setLabel(label).build())
            .build()
        return Row.Builder()
            .setTitle(title(station, namesStation))
            .addText(details)
            .apply { if (showAddress) station.address?.let { addText(it) } }
            .setMetadata(Metadata.Builder().setPlace(place).build())
            .setOnClickListener { navigateTo(station) }
            .build()
    }

    /**
     * The chain name, not the OSM name: "Circle K Boländerna +2 min" wraps in the panel.
     * The map marker and the address line show which one it is.
     *
     * For combo results with a single fuel chain, every row is that chain, so the title names
     * the burger chain next door instead. With several fuel chains ([namesStation]) it names
     * both in short form ("OKQ8 + Max"). "Circle K + McDonald's" is too wide for the portrait
     * map panel: it wraps, and four rows no longer fit without scrolling.
     */
    private fun title(station: Station, namesStation: Boolean): String {
        val food = station.nearbyFood?.brand
        val (full, short) = when {
            food == null -> station.brand.displayName to station.brand.shortName
            namesStation -> "${station.brand.shortName} + ${food.shortName}".let { it to it }
            else -> food.displayName to food.shortName
        }
        // On the way to a destination, show what the stop costs: "Max +3 min". Nothing when
        // it's under a minute, i.e. right on the way.
        val detourMinutes = station.detourSeconds?.let { (it / 60).roundToInt() } ?: 0
        return if (detourMinutes >= 1) carContext.getString(R.string.detour_title, short, detourMinutes) else full
    }

    private fun navigateTo(station: Station) {
        val uri = ("geo:${station.latitude},${station.longitude}" +
            "?q=${station.latitude},${station.longitude}(${Uri.encode(station.name)})").toUri()
        try {
            carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, uri))
        } catch (e: Exception) {
            Log.w(TAG, "Could not start navigation", e)
            CarToast.makeText(carContext, station.name, CarToast.LENGTH_LONG).show()
        }
    }

    private fun load() {
        loadJob?.cancel()
        // Along this road, the "drive a little" pop-up shows while the direction is found.
        // Not on a refresh of the map: switching template types back and forth uses up the
        // host's step limit.
        state = if (mode == SearchMode.AlongRoad && state !is UiState.Loaded) UiState.FindingDirection else UiState.Loading
        invalidate()
        loadJob = lifecycleScope.launch {
            state = try {
                // The car's fix, or the default position until it has one.
                val car = locationProvider.current()
                // Read once, so the search and the labels shown with the results agree.
                val detourKm = currentDetourKm()
                val plan = SearchPlan.of(category, settings)
                if (mode == SearchMode.AlongRoad) {
                    alongThisRoad(car, (detourKm ?: Settings.DEFAULT_MAX_DETOUR_KM) * 1_000.0, plan, detourKm)
                } else {
                    val stations = findStations(car, detourKm, plan)
                    UiState.Loaded(stations, car.latitude, car.longitude, detourKm, plan)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouteUnavailableException) {
                Log.w(TAG, "No route to search along", e)
                UiState.Error(e.messageRes)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load places", e)
                UiState.Error(R.string.load_failed)
            }
            invalidate()
        }
    }

    private suspend fun findStations(fix: android.location.Location, detourKm: Int?, plan: SearchPlan): List<Station> {
        val car = LatLon(fix.latitude, fix.longitude)
        val widthMeters = (detourKm ?: Settings.DEFAULT_MAX_DETOUR_KM) * 1_000.0
        return when (mode) {
            SearchMode.Nearest -> nearCar(car.lat, car.lon, plan)
            is SearchMode.ToDestination -> {
                val dest = LatLon(mode.destination.latitude, mode.destination.longitude)
                if (category == Category.FUEL || category == Category.BURGER) {
                    stopsToDestination(car, dest, widthMeters, plan)
                } else {
                    val path = route(R.string.route_failed) { routeRepository.path(car, dest) }
                    alongRoute(car, dest, path, widthMeters, plan)
                }
            }
            SearchMode.AlongRoad -> error("Searched by alongThisRoad")
        }
    }

    /**
     * "Längs denna vägen", as the driver specified:
     *  1. the direction of travel: the car's own bearing while moving, else from [first] and a
     *     second fix 4 s later ([LocationProvider.direction]); with it, the road the car is on
     *     and its number, ahead in that direction ([RouteRepository.roadAhead]). The
     *     "drive a little" pop-up shows meanwhile and closes when both are known;
     *  2. the first three places of the primary chain (for combos: the primary fuel chain
     *     next to the primary burger chain) you pass ahead on that road, then the first place
     *     of any other chosen chain or pairing ([RouteStops]);
     *  3. never a place further than the max detour (Inställningar › GPS) from the road.
     * Rows show the driving distance and time from the car.
     */
    private suspend fun alongThisRoad(
        first: android.location.Location,
        maxOffRoadMeters: Double,
        plan: SearchPlan,
        detourKm: Int?,
    ): UiState {
        val direction = locationProvider.direction(first)
            ?: throw RouteUnavailableException(R.string.road_failed, null)
        val car = LatLon(direction.fix.latitude, direction.fix.longitude)
        val road = route(R.string.road_failed) { routeRepository.roadAhead(car, direction.bearing, maxOffRoadMeters) }
        Log.i(TAG, "Along ${ModeScreen.roadLabel(road.ref, road.name)}, heading ${direction.bearing.roundToInt()}°")
        if (state == UiState.FindingDirection) {
            state = UiState.Loading
            invalidate()
        }

        val line = road.path.points
        val fetch: (Double) -> suspend (Brand) -> List<Station> = { width ->
            { brand -> stationRepository.alongRoute(brand, line, width) }
        }
        val stops = coroutineScope {
            if (plan.pairedWith.isEmpty()) {
                val groups = listOf(plan.groups.first().brands, plan.groups.drop(1).flatMap { it.brands })
                val found = groups.map { brands ->
                    async { runCatching { if (brands.isEmpty()) emptyList() else fetchGroup(brands, fetch(maxOffRoadMeters)) } }
                }.awaitAll().orFailIfAllFailed()
                RouteStops.pick(line, found[0], found[1], maxOffRoadMeters)
            } else {
                val fuel = plan.groups.first().brands
                val food = plan.pairedWith
                // Food next door to a station may be a little further from the road.
                val found = listOf(
                    async { runCatching { fetchGroup(fuel, fetch(maxOffRoadMeters)) } },
                    async { runCatching { fetchGroup(food, fetch(maxOffRoadMeters + Combos.MAX_PAIR_METERS)) } },
                ).awaitAll().orFailIfAllFailed()
                // chosen() lists the primary chain first.
                RouteStops.pickCombos(line, found[0], found[1], fuel.first(), food.first(), maxOffRoadMeters)
            }
        }
        val stations = withDriveTimes(car, stops.map { it.station })
        val numbered = stops.filter { it.primary }.map { it.station.id }.toSet()
        return UiState.Loaded(stations, car.lat, car.lon, detourKm, plan, numbered)
    }

    /** [stations] with the driving distance and time from [car]; straight-line if that fails. */
    private suspend fun withDriveTimes(car: LatLon, stations: List<Station>): List<Station> {
        if (stations.isEmpty()) return stations
        val places = stations.map { LatLon(it.latitude, it.longitude) }
        val drives = try {
            if (googleRoutes.available) {
                googleRoutes.fromOrigin(car, places)
            } else {
                routeRepository.fromOrigin(car.lat, car.lon, places.map { it.lat to it.lon })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Drive times failed; showing straight-line distances", e)
            null
        }
        return stations.mapIndexed { i, station ->
            val drive = drives?.getOrNull(i)
            station.copy(driveMeters = drive?.meters, driveSeconds = drive?.seconds)
        }
    }

    private suspend fun <T> route(messageRes: Int, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw RouteUnavailableException(messageRes, e)
    }

    /**
     * Bensin and Burgare towards a destination, as the driver specified:
     *  1. a driving route from the car to the destination (Google Routes API; OSRM if there
     *     is no API key or Google fails),
     *  2. the first three places of the primary chain you pass on it, then the first
     *     place of the other chosen chains ([RouteStops]),
     *  3. never a place whose straight-line distance from the route exceeds the max
     *     detour (Inställningar › GPS), nor one beside or behind the car.
     * Rows show the driving distance and time from the car to each place.
     */
    private suspend fun stopsToDestination(
        car: LatLon,
        dest: LatLon,
        maxOffRouteMeters: Double,
        plan: SearchPlan,
    ): List<Station> {
        val path = route(R.string.route_failed) { routeTo(car, dest) }
        val primary = plan.groups.first().brands
        val others = plan.groups.drop(1).flatMap { it.brands }

        suspend fun stops(line: List<LatLon>): List<RouteStops.Stop> = coroutineScope {
            val fetch: suspend (Brand) -> List<Station> = { brand ->
                stationRepository.alongRoute(brand, line, maxOffRouteMeters)
            }
            val found = listOf(primary, others).map { brands ->
                async { runCatching { if (brands.isEmpty()) emptyList() else fetchGroup(brands, fetch) } }
            }.awaitAll().orFailIfAllFailed()
            RouteStops.pick(path.points, found[0], found[1], maxOffRouteMeters)
        }

        // Most stops are near the start: search the first stretch, the whole route only if
        // that is too little (a long route is otherwise searched in coarse pieces).
        val start = Corridor.prefix(path.points, NEAREST_FIRST_METERS)
        var stops = stops(start)
        val primaryFound = stops.count { it.station.brand in primary }
        val othersMissing = others.isNotEmpty() && stops.none { it.station.brand in others }
        if ((primaryFound < 3 || othersMissing) && start.size < path.points.size) stops = stops(path.points)

        return withDriveTimes(car, stops.map { it.station })
    }

    /** Google's route when there is an API key, else (or if Google fails) OSRM's. */
    private suspend fun routeTo(car: LatLon, dest: LatLon): RouteRepository.Path {
        if (googleRoutes.available) {
            try {
                return googleRoutes.route(car, dest)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Google route failed; using OSRM", e)
            }
        } else {
            Log.i(TAG, "No GOOGLE_MAPS_API_KEY; routing with OSRM")
        }
        return routeRepository.path(car, dest)
    }

    /**
     * Along a road or route: places within the driver's max detour ([Settings.maxDetourKm],
     * straight line) of [path], ranked by the detour a stop adds on the way to [dest], so the
     * list has no needless detours. The chosen places are then listed in the order you reach
     * them.
     */
    private suspend fun alongRoute(
        car: LatLon,
        dest: LatLon,
        path: RouteRepository.Path,
        widthMeters: Double,
        plan: SearchPlan,
    ): List<Station> = coroutineScope {
        val fetch: suspend (Brand) -> List<Station> = { brand ->
            stationRepository.alongRoute(brand, path.points, widthMeters)
        }
        val candidates = plan.groups.map { group ->
            async {
                runCatching {
                    if (plan.pairedWith.isEmpty()) fetchGroup(group.brands, fetch)
                    else pairWithFood(group.brands, plan.pairedWith, fetch)
                }
            }
        }.awaitAll().orFailIfAllFailed()
            // OSRM's table is limited in size; keep the places closest to the road.
            .let { lists -> lists.map { it.take(MAX_VIA_CANDIDATES / lists.size) } }

        val via = try {
            routeRepository.via(car, dest, candidates.flatten().map { it.latitude to it.longitude })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Detour lookup failed; ordering by distance from the route", e)
            null
        }

        var index = 0
        candidates.mapIndexed { i, list ->
            list.map { station ->
                val v = via?.getOrNull(index++)
                station.copy(
                    driveMeters = v?.toPlace?.meters,
                    driveSeconds = v?.toPlace?.seconds,
                    detourSeconds = v?.detourSeconds,
                )
            }
                .sortedBy { it.detourSeconds ?: Double.MAX_VALUE } // stable: ties keep road distance order
                .take(plan.groups[i].count)
                .sortedBy { it.driveSeconds ?: Double.MAX_VALUE }
        }.flatten()
    }

    /**
     * Without a destination: the places nearest the car. A few extra candidates are fetched
     * and the fastest to drive to are kept, since the straight-line nearest isn't always the
     * quickest to reach.
     */
    private suspend fun nearCar(carLat: Double, carLon: Double, plan: SearchPlan): List<Station> = coroutineScope {
        val candidates = plan.groups.map { group ->
            val keep = group.count + EXTRA_CANDIDATES
            async {
                runCatching {
                    if (plan.pairedWith.isEmpty()) {
                        fetchGroup(group.brands) { b -> stationRepository.nearest(b, carLat, carLon, keep) }
                    } else {
                        pairWithFood(group.brands, plan.pairedWith) { b ->
                            // A wide pool of each chain, taking whatever Photon finds (no slow Overpass).
                            val size = if (b.kind == Brand.Kind.FUEL) COMBO_STATION_POOL else COMBO_FOOD_POOL
                            stationRepository.nearest(b, carLat, carLon, size, required = 1)
                        }
                    }.take(keep)
                }
            }
        }.awaitAll().orFailIfAllFailed()

        val routes = try {
            routeRepository.fromOrigin(carLat, carLon, candidates.flatten().map { it.latitude to it.longitude })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Routing failed; showing straight-line distances", e)
            null
        }

        var index = 0
        candidates.mapIndexed { i, list ->
            list.map { station ->
                val route = routes?.getOrNull(index++)
                station.copy(driveMeters = route?.meters, driveSeconds = route?.seconds)
            }
                .sortedBy { it.driveSeconds ?: Double.MAX_VALUE }
                .take(plan.groups[i].count)
        }.flatten()
    }

    /**
     * Places of all [brands], fetched in parallel with [fetch] and merged, nearest first
     * (by [Station.distanceMeters]: from the car, or from the route). Fails only if every
     * chain failed.
     */
    private suspend fun fetchGroup(brands: List<Brand>, fetch: suspend (Brand) -> List<Station>): List<Station> =
        coroutineScope {
            brands.map { brand -> async { runCatching { fetch(brand) } } }
                .awaitAll().orFailIfAllFailed().flatten()
                .sortedBy { it.distanceMeters }
        }

    /**
     * Places of [brands] that have one of the [food] chains next door. Fetches a wide set of
     * each chain with [fetch] and pairs them locally, so it costs one search per chain rather
     * than one per station.
     */
    private suspend fun pairWithFood(
        brands: List<Brand>,
        food: List<Brand>,
        fetch: suspend (Brand) -> List<Station>,
    ): List<Station> = coroutineScope {
        val stations = async { fetchGroup(brands, fetch) }
        val places = fetchGroup(food, fetch)
        Combos.pair(stations.await(), places)
    }

    /** Shows what we have if one chain fails; fails only if every chain failed. */
    private fun List<Result<List<Station>>>.orFailIfAllFailed(): List<List<Station>> {
        if (all { it.isFailure }) throw first().exceptionOrNull()!!
        forEach { r -> r.exceptionOrNull()?.let { Log.w(TAG, "One chain failed", it) } }
        return map { it.getOrDefault(emptyList()) }
    }

    private companion object {
        const val TAG = "NearbyStations"
        const val EXTRA_CANDIDATES = 3
        const val SEPARATOR = " · "

        // How many stations and food places to fetch around the car before pairing.
        const val COMBO_STATION_POOL = 25
        const val COMBO_FOOD_POOL = 50

        // The OSRM demo server's table limit is 100 coordinates; car and destination use two.
        const val MAX_VIA_CANDIDATES = 60

        // How much of the route to search first for the first fuel stops on the way.
        const val NEAREST_FIRST_METERS = 120_000.0
    }
}

/** OSRM could not give a route or road to search along; [messageRes] says which. */
private class RouteUnavailableException(val messageRes: Int, cause: Throwable?) : Exception(cause)
