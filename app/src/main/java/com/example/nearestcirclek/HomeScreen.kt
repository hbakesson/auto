package com.example.nearestcirclek

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.CarToast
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
    private var query = "" // what's in the field now; only searched on submit
    private var submitted: String? = null // the last submitted search; null shows the home list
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
            // The host ignores new initial text while the field is showing (and newer hosts
            // clear it when the template refreshes), so this mostly matters after Back.
            .setInitialSearchText(submitted ?: destination?.name.orEmpty())
            .setShowKeyboardByDefault(false)

        if (submitted != null && searching) return builder.setLoading(true).build()
        return builder.setItemList(if (submitted == null) homeItems() else searchItems()).build()
    }

    private fun homeItems(): ItemList {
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
            addItem(categoryRow(R.drawable.ic_fuel_pump, R.string.fuel_title, R.string.fuel_text, R.string.fuel_text_route, Category.FUEL))
            addItem(categoryRow(R.drawable.ic_burger, R.string.burger_title, R.string.burger_text, R.string.burger_text_route, Category.BURGER))
            addItem(categoryRow(R.drawable.ic_fuel_burger, R.string.combo_title, R.string.combo_text, R.string.combo_text_route, Category.COMBO))
        }.build()
    }

    /**
     * "Max deviation from route: 3 km" with up/down arrow buttons (1 km steps). Row actions
     * need Car API 6; on older hosts tapping the row steps up instead, wrapping at the top.
     */
    private fun detourRow(): Row {
        val km = settings.maxDetourKm
        // Say when the setting has no effect, so the driver isn't left wondering.
        val value = if (destination != null) R.string.detour_row_value else R.string.detour_row_value_idle
        val row = Row.Builder()
            .setTitle(carContext.getString(R.string.detour_row_title))
            .addText(carContext.getString(value, km))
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

    private fun categoryRow(
        @DrawableRes iconRes: Int,
        titleRes: Int,
        textRes: Int,
        routeTextRes: Int,
        category: Category,
    ): Row = Row.Builder()
        .setTitle(carContext.getString(titleRes))
        // One short line that also says where it searches: glanceable, and the rows stay low.
        .addText(carContext.getString(if (destination != null) routeTextRes else textRes))
        .setImage(icon(iconRes), Row.IMAGE_TYPE_LARGE)
        .setOnClickListener { screenManager.push(ResultsScreen(carContext, category, destination)) }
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
                    .setOnClickListener {
                        destination = result
                        query = ""
                        submitted = null
                        searchResults = emptyList()
                        invalidate()
                    }
                    .build(),
            )
        }
        return items.build()
    }

    /**
     * Searching starts only on submit (Return / the search key, or voice input), so the driver
     * can type the whole destination first. Typing just records the text: no network calls,
     * and no template refresh, which on newer hosts would clear the field mid-word.
     */
    private val searchCallback = object : SearchTemplate.SearchCallback {
        override fun onSearchTextChanged(searchText: String) {
            query = searchText
            // Clearing the field (e.g. with its ✕) goes back from results to the home list.
            if (searchText.isBlank() && submitted != null) {
                searchJob?.cancel()
                submitted = null
                searching = false
                searchResults = emptyList()
                invalidate()
            }
        }

        override fun onSearchSubmitted(searchText: String) {
            query = searchText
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
        val LOCATION_PERMISSIONS =
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}
