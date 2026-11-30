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
        data class Loaded(val stations: List<Station>, val carLat: Double, val carLon: Double) : UiState
        data class Error(val messageRes: Int) : UiState
    }

    private val locationProvider = LocationProvider(carContext)
    private val stationRepository = StationRepository()
    private val routeRepository = RouteRepository()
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
            .setTitle(title())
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
            val noItems = if (category.pairedWith.isEmpty()) R.string.no_stations else R.string.no_combos
            val items = ItemList.Builder().setNoItemsMessage(carContext.getString(noItems))
            var number = 0
            for (station in s.stations) {
                // Number the main chain 1, 2, 3; mark the extra McDonald's with "M".
                val label = if (station.brand == Brand.MCDONALDS && category == Category.BURGER) "M"
                else (++number).toString()
                items.addItem(stationRow(station, label, s.carLat, s.carLon, showAddress = s.stations.size <= 3))
            }
            mapTemplate()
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

    private fun title(): String {
        val base = carContext.getString(
            when (category) {
                Category.FUEL -> R.string.results_fuel
                Category.BURGER -> R.string.results_burger
                Category.COMBO -> R.string.results_combo
            },
        )
        return destination?.let { "$base · ${carContext.getString(R.string.near_destination, it.name)}" } ?: base
    }

    private fun mapTemplate() = PlaceListMapTemplate.Builder()
        .setTitle(title())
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
    private fun title(station: Station): String = station.nearbyFood?.brand?.displayName ?: station.name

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
                    UiState.Loaded(findStations(car.latitude, car.longitude), car.latitude, car.longitude)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load places", e)
                UiState.Error(R.string.load_failed)
            }
            invalidate()
        }
    }

    /**
     * Finds the places for every brand in the category, then adds driving distance and time.
     * Near the car, a few extra candidates are fetched and the fastest to drive to are kept,
     * since the straight-line nearest isn't always the quickest to reach.
     */
    private suspend fun findStations(carLat: Double, carLon: Double): List<Station> = coroutineScope {
        val centerLat = destination?.latitude ?: carLat
        val centerLon = destination?.longitude ?: carLon
        val extra = if (destination == null) EXTRA_CANDIDATES else 0

        val candidates = if (category.pairedWith.isEmpty()) {
            category.brands.map { (brand, count) ->
                async { runCatching { stationRepository.nearest(brand, centerLat, centerLon, count + extra) } }
            }.awaitAll().orFailIfAllFailed()
        } else {
            category.brands.map { (brand, count) ->
                comboCandidates(brand, centerLat, centerLon).take(count + extra)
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
            val withRoutes = list.map { station ->
                val route = routes?.getOrNull(index++)
                station.copy(driveMeters = route?.meters, driveSeconds = route?.seconds)
            }
            val ordered = if (destination == null) {
                withRoutes.sortedBy { it.driveSeconds ?: Double.MAX_VALUE }
            } else {
                withRoutes
            }
            ordered.take(category.brands[i].second)
        }.flatten()
    }

    /**
     * Places of [brand] near the centre that have one of the category's paired chains next
     * door. Fetches a wide set of both and pairs them locally, so it costs one request per chain.
     */
    private suspend fun comboCandidates(brand: Brand, centerLat: Double, centerLon: Double): List<Station> =
        coroutineScope {
            val stations = async {
                stationRepository.nearest(brand, centerLat, centerLon, COMBO_STATION_POOL, required = 1)
            }
            val food = category.pairedWith.map { foodBrand ->
                async {
                    runCatching {
                        stationRepository.nearest(foodBrand, centerLat, centerLon, COMBO_FOOD_POOL, required = 1)
                    }
                }
            }.awaitAll().orFailIfAllFailed().flatten()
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

        // How many stations and food places to fetch around the centre before pairing.
        const val COMBO_STATION_POOL = 25
        const val COMBO_FOOD_POOL = 50
    }
}
