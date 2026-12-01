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
 * and time from the car. Places are searched near [destination] if set, else near the car.
 * Tapping a row hands the place to the car's navigation app.
 */
class ResultsScreen(
    carContext: CarContext,
    private val category: Category,
    private val destination: Destination?,
) : Screen(carContext) {

    private sealed interface UiState {
        data object Loading : UiState
        /** [detourKm] is the max deviation used, or null when searching near the car. */
        data class Loaded(
            val stations: List<Station>,
            val carLat: Double,
            val carLon: Double,
            val detourKm: Int?,
        ) : UiState
        data class Error(val messageRes: Int) : UiState
    }

    private val locationProvider = LocationProvider(carContext)
    private val stationRepository = StationRepository()
    private val routeRepository = RouteRepository()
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
            .setTitle(title(destination?.let { settings.maxDetourKm }))
            .setHeaderAction(Action.BACK)
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.retry))
                    .setOnClickListener { load() }
                    .build(),
            )
            .build()

        UiState.Loading -> mapTemplate().setLoading(true).build()

        is UiState.Loaded -> {
            // Along a route, point at the setting that would find more.
            val noItems = when {
                s.detourKm != null -> carContext.getString(R.string.no_along_route, s.detourKm)
                category.pairedWith.isEmpty() -> carContext.getString(R.string.no_stations)
                else -> carContext.getString(R.string.no_combos)
            }
            val items = ItemList.Builder().setNoItemsMessage(noItems)
            var number = 0
            for (station in s.stations) {
                // Number the main chain 1, 2, 3; mark the extra McDonald's with "M".
                val label = if (station.brand == Brand.MCDONALDS && category == Category.BURGER) "M"
                else (++number).toString()
                items.addItem(stationRow(station, label, s.carLat, s.carLon, showAddress = s.stations.size <= 3))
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
     * "Circle K", or along a route "≤ 3 km · Circle K" with the max deviation the results were
     * searched with. The value goes first because the host cuts the title off after about 17
     * characters. (The action strip isn't used for it: newer hosts hide the strip until the
     * map is touched.) The destination itself shows on the home screen and as the map anchor.
     */
    private fun title(detourKm: Int?): String {
        val base = carContext.getString(
            when (category) {
                Category.FUEL -> R.string.results_fuel
                Category.BURGER -> R.string.results_burger
                Category.COMBO -> R.string.results_combo
            },
        )
        return detourKm?.let { carContext.getString(R.string.results_title_detour, it, base) } ?: base
    }

    private fun mapTemplate(detourKm: Int? = destination?.let { settings.maxDetourKm }) = PlaceListMapTemplate.Builder()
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
            .setTitle(title(station))
            .addText(details)
            .apply { if (showAddress) station.address?.let { addText(it) } }
            .setMetadata(Metadata.Builder().setPlace(place).build())
            .setOnClickListener { navigateTo(station) }
            .build()
    }

    /**
     * For combo results every row is a Circle K (the screen title says so), so the row title
     * names the burger chain next door instead. "Circle K + McDonald's" is too wide for the
     * portrait map panel: it wraps, and four rows no longer fit without scrolling.
     */
    private fun title(station: Station): String {
        // The chain name, not the OSM name: "Circle K Boländerna +2 min" wraps in the panel.
        // The map marker and the address line show which one it is.
        val brand = station.nearbyFood?.brand ?: station.brand
        // On the way to a destination, show what the stop costs: "Max +3 min". Nothing when
        // it's under a minute, i.e. right on the way.
        val detourMinutes = station.detourSeconds?.let { (it / 60).roundToInt() } ?: 0
        return if (detourMinutes >= 1) {
            carContext.getString(R.string.detour_title, brand.shortName, detourMinutes)
        } else {
            brand.displayName
        }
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
        state = UiState.Loading
        invalidate()
        loadJob = lifecycleScope.launch {
            state = try {
                val car = locationProvider.current()
                if (car == null) {
                    UiState.Error(R.string.no_location)
                } else {
                    // Read once, so the search and the label shown with the results agree.
                    val detourKm = destination?.let { settings.maxDetourKm }
                    UiState.Loaded(findStations(car.latitude, car.longitude, detourKm), car.latitude, car.longitude, detourKm)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RouteUnavailableException) {
                Log.w(TAG, "No route to the destination", e)
                UiState.Error(R.string.route_failed)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load places", e)
                UiState.Error(R.string.load_failed)
            }
            invalidate()
        }
    }

    private suspend fun findStations(carLat: Double, carLon: Double, detourKm: Int?): List<Station> {
        val dest = destination ?: return nearCar(carLat, carLon)
        val widthMeters = (detourKm ?: Settings.DEFAULT_MAX_DETOUR_KM) * 1_000.0
        return alongRoute(LatLon(carLat, carLon), LatLon(dest.latitude, dest.longitude), widthMeters)
    }

    /**
     * With a destination: places within the driver's max detour ([Settings.maxDetourKm],
     * straight line) of the driving route, ranked
     * by the detour a stop adds, so the list has no needless detours. The chosen places are
     * then listed in the order you reach them.
     */
    private suspend fun alongRoute(car: LatLon, dest: LatLon, widthMeters: Double): List<Station> = coroutineScope {
        val path = try {
            routeRepository.path(car, dest)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw RouteUnavailableException(e)
        }
        val fetch: suspend (Brand) -> List<Station> = { brand ->
            stationRepository.alongRoute(brand, path.points, widthMeters)
        }

        val candidates = if (category.pairedWith.isEmpty()) {
            category.brands.map { (brand, _) -> async { runCatching { fetch(brand) } } }
                .awaitAll().orFailIfAllFailed()
        } else {
            category.brands.map { (brand, _) -> pairWithFood(brand, fetch) }
        }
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
                .take(category.brands[i].second)
                .sortedBy { it.driveSeconds ?: Double.MAX_VALUE }
        }.flatten()
    }

    /**
     * Without a destination: the places nearest the car. A few extra candidates are fetched
     * and the fastest to drive to are kept, since the straight-line nearest isn't always the
     * quickest to reach.
     */
    private suspend fun nearCar(carLat: Double, carLon: Double): List<Station> = coroutineScope {
        val candidates = if (category.pairedWith.isEmpty()) {
            category.brands.map { (brand, count) ->
                async { runCatching { stationRepository.nearest(brand, carLat, carLon, count + EXTRA_CANDIDATES) } }
            }.awaitAll().orFailIfAllFailed()
        } else {
            category.brands.map { (brand, count) ->
                pairWithFood(brand) { b ->
                    // A wide pool of each chain, taking whatever Photon finds (no slow Overpass).
                    val size = if (b == brand) COMBO_STATION_POOL else COMBO_FOOD_POOL
                    stationRepository.nearest(b, carLat, carLon, size, required = 1)
                }.take(count + EXTRA_CANDIDATES)
            }
        }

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
                .take(category.brands[i].second)
        }.flatten()
    }

    /**
     * Places of [brand] that have one of the category's paired chains next door. Fetches a
     * wide set of each chain with [fetch] and pairs them locally, so it costs one search per
     * chain rather than one per station.
     */
    private suspend fun pairWithFood(brand: Brand, fetch: suspend (Brand) -> List<Station>): List<Station> =
        coroutineScope {
            val stations = async { fetch(brand) }
            val food = category.pairedWith.map { foodBrand -> async { runCatching { fetch(foodBrand) } } }
                .awaitAll().orFailIfAllFailed().flatten()
            Combos.pair(stations.await(), food)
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
    }
}

/** OSRM could not route from the car to the destination. */
private class RouteUnavailableException(cause: Throwable) : Exception(cause)
