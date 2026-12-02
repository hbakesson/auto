package com.example.nearestcirclek

import android.util.Log
import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * "Where to?": the car's search field (with the host's voice input), the max detour from
 * the route, and a row to clear the current destination. Picking a match, or clearing,
 * pops back to [HomeScreen] with a [Result]. Back alone changes nothing.
 */
class DestinationScreen(
    carContext: CarContext,
    private val current: Destination?,
) : Screen(carContext) {

    /** What the driver chose: a new destination, or null to search near the car again. */
    class Result(val destination: Destination?)

    private val locationProvider = LocationProvider(carContext)
    private val destinationSearch = DestinationSearch()
    private val settings = Settings(carContext)

    private var submitted: String? = null // the last submitted search; null shows the settings list
    private var searchResults: List<Destination> = emptyList()
    private var searching = false
    private var searchError: Int? = null // message to show instead of results
    private var searchJob: Job? = null

    // Biases destination search towards where the car is.
    private var carLat: Double? = null
    private var carLon: Double? = null

    init {
        lifecycleScope.launch {
            locationProvider.current()?.let {
                carLat = it.latitude
                carLon = it.longitude
            }
        }
    }

    override fun onGetTemplate(): Template {
        val builder = SearchTemplate.Builder(searchCallback)
            .setHeaderAction(Action.BACK)
            .setSearchHint(carContext.getString(R.string.search_hint))
            // The host ignores new initial text while the field is showing (and newer hosts
            // clear it when the template refreshes), so this mostly matters on first show.
            .setInitialSearchText(submitted.orEmpty())
            .setShowKeyboardByDefault(false)

        if (submitted != null && searching) return builder.setLoading(true).build()
        return builder.setItemList(if (submitted == null) settingsItems() else searchItems()).build()
    }

    private fun settingsItems(): ItemList = ItemList.Builder().apply {
        addItem(detourRow())
        current?.let { dest ->
            addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.destination_clear_title))
                    .addText(dest.name)
                    .setImage(icon(R.drawable.ic_close))
                    .setOnClickListener { finishWith(null) }
                    .build(),
            )
        }
    }.build()

    /**
     * "Max detour from route: 3 km" with down/up arrow buttons (1 km steps). Row actions
     * need Car API 6; on older hosts tapping the row steps up instead, wrapping at the top.
     */
    private fun detourRow(): Row {
        val km = settings.maxDetourKm
        val row = Row.Builder()
            .setTitle(carContext.getString(R.string.detour_row_title))
            .addText(carContext.getString(R.string.detour_row_value, km))
            .setImage(icon(R.drawable.ic_detour))
        if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_6) {
            row.addAction(stepAction(R.drawable.ic_arrow_down, -1))
            row.addAction(stepAction(R.drawable.ic_arrow_up, +1))
        } else {
            row.setOnClickListener {
                settings.maxDetourKm =
                    if (km >= Settings.MAX_MAX_DETOUR_KM) Settings.MIN_MAX_DETOUR_KM else km + 1
                invalidate()
            }
        }
        return row.build()
    }

    // Icon only: row actions are compact buttons at the end of the row.
    private fun stepAction(@DrawableRes iconRes: Int, step: Int): Action =
        Action.Builder()
            .setIcon(icon(iconRes))
            .setOnClickListener {
                // Clamped by Settings; at the limit, say why nothing changed.
                val before = settings.maxDetourKm
                settings.maxDetourKm = before + step
                if (settings.maxDetourKm != before) {
                    invalidate()
                } else {
                    CarToast.makeText(
                        carContext,
                        carContext.getString(R.string.detour_limit, Settings.MIN_MAX_DETOUR_KM, Settings.MAX_MAX_DETOUR_KM),
                        CarToast.LENGTH_SHORT,
                    ).show()
                }
            }
            .build()

    private fun searchItems(): ItemList {
        val items = ItemList.Builder().setNoItemsMessage(
            carContext.getString(searchError ?: R.string.no_destinations),
        )
        for (result in searchResults) {
            items.addItem(
                Row.Builder()
                    .setTitle(result.name)
                    .apply { result.description?.let { addText(it) } }
                    .setImage(icon(R.drawable.ic_destination))
                    .setOnClickListener { finishWith(result) }
                    .build(),
            )
        }
        return items.build()
    }

    private fun finishWith(destination: Destination?) {
        searchJob?.cancel()
        setResult(Result(destination))
        finish()
    }

    /**
     * Searching starts only on submit (Return / the search key, or voice input), so the driver
     * can type the whole destination first. Typing makes no network calls and no template
     * refresh, which on newer hosts would clear the field mid-word.
     */
    private val searchCallback = object : SearchTemplate.SearchCallback {
        override fun onSearchTextChanged(searchText: String) {
            // Clearing the field (e.g. with its ✕) goes back from results to the settings list.
            if (searchText.isBlank() && submitted != null) {
                searchJob?.cancel()
                submitted = null
                searching = false
                searchResults = emptyList()
                invalidate()
            }
        }

        override fun onSearchSubmitted(searchText: String) {
            // Hosts also send a submit for an unchanged field; don't repeat a running search.
            if (searchText.isBlank() || (searchText == submitted && searching)) return
            search(searchText.trim())
        }
    }

    private fun search(text: String) {
        searchJob?.cancel()
        submitted = text
        searchJob = lifecycleScope.launch {
            searching = true
            invalidate()
            try {
                searchResults = destinationSearch.search(text, carLat, carLon)
                searchError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Destination search failed", e)
                searchResults = emptyList()
                searchError = R.string.search_failed
            }
            searching = false
            invalidate()
        }
    }

    private fun icon(@DrawableRes res: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, res))
            .setTint(CarColor.DEFAULT)
            .build()

    private companion object {
        const val TAG = "NearbyStations"
    }
}
