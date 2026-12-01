package com.example.nearestcirclek

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.versioning.CarAppApiLevels
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The start screen: the car's own search field (with the host's voice input) on top, then a
 * "max deviation from route" row with up/down arrows, then three large buttons: a fuel pump
 * for Circle K, a burger for Max/McDonald's, and both together.
 *
 * Typing replaces the list with matching destinations. Picking one makes the buttons search
 * along the route to that destination instead of near the car.
 */
class HomeScreen(carContext: CarContext) : Screen(carContext) {

    private val locationProvider = LocationProvider(carContext)
    private val destinationSearch = DestinationSearch()
    private val settings = Settings(carContext)

    private var destination: Destination? = null
    private var query = ""
    private var searchResults: List<Destination> = emptyList()
    private var searching = false
    private var searchError: Int? = null // message to show instead of results
    private var searchJob: Job? = null

    // Biases destination search towards where the car is.
    private var carLat: Double? = null
    private var carLon: Double? = null

    init {
        if (hasLocationPermission()) fetchCarLocation()
    }

    // MessageTemplate.setTitle/setHeaderAction are deprecated in favour of setHeader(Header),
    // which needs a newer Car API level than the car's host may offer; keep the old calls.
    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        if (!hasLocationPermission()) {
            return MessageTemplate.Builder(carContext.getString(R.string.permission_needed))
                .setTitle(carContext.getString(R.string.app_name))
                .setHeaderAction(Action.APP_ICON)
                .addAction(
                    Action.Builder()
                        .setTitle(carContext.getString(R.string.grant_permission))
                        .setOnClickListener { requestPermission() }
                        .build(),
                )
                .build()
        }

        val builder = SearchTemplate.Builder(searchCallback)
            .setHeaderAction(Action.APP_ICON)
            .setSearchHint(carContext.getString(R.string.search_hint))
            // The host ignores new initial text while the field is showing, so after a pick the
            // typed text stays until the template is shown again (e.g. after Back from results).
            .setInitialSearchText(query.ifBlank { destination?.name.orEmpty() })
            .setShowKeyboardByDefault(false)

        if (query.isNotBlank() && searching) return builder.setLoading(true).build()
        return builder.setItemList(if (query.isBlank()) homeItems() else searchItems()).build()
    }

    private fun homeItems(): ItemList {
        val near = destination?.let { carContext.getString(R.string.toward_destination, it.name) }
            ?: carContext.getString(R.string.near_car)
        return ItemList.Builder().apply {
            addItem(detourRow())
            destination?.let { dest ->
                addItem(
                    Row.Builder()
                        .setTitle(dest.name)
                        .addText(carContext.getString(R.string.destination_clear))
                        .setImage(icon(R.drawable.ic_destination))
                        .setOnClickListener {
                            destination = null
                            invalidate()
                        }
                        .build(),
                )
            }
            addItem(categoryRow(R.drawable.ic_fuel_pump, R.string.fuel_title, R.string.fuel_text, near, Category.FUEL))
            addItem(categoryRow(R.drawable.ic_burger, R.string.burger_title, R.string.burger_text, near, Category.BURGER))
            addItem(categoryRow(R.drawable.ic_fuel_burger, R.string.combo_title, R.string.combo_text, near, Category.COMBO))
        }.build()
    }

    /**
     * "Max deviation from route: 3 km" with up/down arrow buttons (1 km steps). Row actions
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
                // Clamped by Settings; nothing to redraw if already at the limit.
                val before = settings.maxDetourKm
                settings.maxDetourKm = before + step
                if (settings.maxDetourKm != before) invalidate()
            }
            .build()

    private fun categoryRow(
        @DrawableRes iconRes: Int,
        titleRes: Int,
        textRes: Int,
        near: String,
        category: Category,
    ): Row = Row.Builder()
        .setTitle(carContext.getString(titleRes))
        .addText(carContext.getString(textRes))
        .addText(near)
        .setImage(icon(iconRes), Row.IMAGE_TYPE_LARGE)
        .setOnClickListener { screenManager.push(ResultsScreen(carContext, category, destination)) }
        .build()

    private fun searchItems(): ItemList {
        val items = ItemList.Builder().setNoItemsMessage(
            carContext.getString(searchError ?: R.string.no_destinations),
        )
        if (searchError == R.string.search_failed_press_search) {
            // Photon failed while typing. Offer the fallback as a tap rather than relying on the
            // search key: some hosts clear the field when the template refreshes, so a submit
            // would arrive empty. A tap is also an explicit request, as Nominatim requires.
            val typed = query.trim()
            items.addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.search_fallback_title, typed))
                    .addText(carContext.getString(R.string.search_failed_press_search))
                    .setImage(icon(R.drawable.ic_destination))
                    .setOnClickListener { search(typed, debounce = false) }
                    .build(),
            )
        }
        for (result in searchResults) {
            items.addItem(
                Row.Builder()
                    .setTitle(result.name)
                    .apply { result.description?.let { addText(it) } }
                    .setImage(icon(R.drawable.ic_destination))
                    .setOnClickListener {
                        destination = result
                        query = ""
                        searchResults = emptyList()
                        invalidate()
                    }
                    .build(),
            )
        }
        return items.build()
    }

    private val searchCallback = object : SearchTemplate.SearchCallback {
        override fun onSearchTextChanged(searchText: String) = search(searchText, debounce = true)
        override fun onSearchSubmitted(searchText: String) = search(searchText, debounce = false)
    }

    private fun search(text: String, debounce: Boolean) {
        // The host reports a text change with the same text right after a submit. Restarting
        // then would cancel the submitted search (the only one allowed to use the fallback).
        if (debounce && text == query) return
        searchJob?.cancel()
        query = text
        if (text.isBlank()) {
            searching = false
            searchResults = emptyList()
            invalidate()
            return
        }
        searchJob = lifecycleScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            searching = true
            invalidate()
            try {
                // Only an explicit submit may fall back to Nominatim (no search-as-you-type there).
                searchResults = destinationSearch.search(text.trim(), carLat, carLon, allowFallback = !debounce)
                searchError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Destination search failed", e)
                searchResults = emptyList()
                // While typing, the fallback wasn't tried; a submit (search key or voice) will.
                searchError = if (debounce) R.string.search_failed_press_search else R.string.search_failed
            }
            searching = false
            invalidate()
        }
    }

    private fun fetchCarLocation() {
        lifecycleScope.launch {
            locationProvider.current()?.let {
                carLat = it.latitude
                carLon = it.longitude
            }
        }
    }

    private fun icon(@DrawableRes res: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, res))
            .setTint(CarColor.DEFAULT)
            .build()

    private fun requestPermission() {
        carContext.requestPermissions(LOCATION_PERMISSIONS) { granted, _ ->
            if (granted.isNotEmpty()) {
                fetchCarLocation()
                invalidate()
            }
        }
    }

    private fun hasLocationPermission(): Boolean = LOCATION_PERMISSIONS.any {
        ContextCompat.checkSelfPermission(carContext, it) == PackageManager.PERMISSION_GRANTED
    }

    private companion object {
        const val TAG = "NearbyStations"
        const val SEARCH_DEBOUNCE_MS = 500L
        val LOCATION_PERMISSIONS =
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}
