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
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Where to look, after the driver picked a [Category] on the home screen. Three large-icon
 * rows, like the home screen:
 *  - "Längs denna vägen (40)": ahead on the road the car is on. The road number is looked up
 *    when the screen opens and filled in when it arrives.
 *  - "Mot destinationen": along the route to the destination searched for on the home
 *    screen. Without one, it says so and tapping it goes back to the search field.
 *  - "Rakt av närmast": the nearest places in any direction.
 */
class ModeScreen(
    carContext: CarContext,
    private val category: Category,
    private val destination: Destination?,
) : Screen(carContext) {

    private val locationProvider = LocationProvider(carContext)
    private val routeRepository = RouteRepository()

    /** The road's number or name once known; null while looking it up or if it has none. */
    private var roadLabel: String? = null

    /** The direction of travel is unknown, so "along this road" can't work yet. */
    private var noHeading = false

    init {
        lookUpRoad()
    }

    // ListTemplate.setTitle/setHeaderAction: the setHeader replacement needs a newer Car API.
    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val items = ItemList.Builder()
            .addItem(
                row(
                    R.drawable.ic_road,
                    roadLabel?.let { carContext.getString(R.string.mode_road, it) }
                        ?: carContext.getString(R.string.mode_road_plain),
                    if (noHeading) carContext.getString(R.string.mode_no_heading) else null,
                ) { show(SearchMode.AlongRoad) },
            )
            .addItem(
                row(
                    R.drawable.ic_toward_destination,
                    carContext.getString(R.string.mode_destination),
                    destination?.name ?: carContext.getString(R.string.mode_destination_none),
                ) {
                    val dest = destination
                    if (dest != null) {
                        show(SearchMode.ToDestination(dest))
                    } else {
                        // Back to the home screen, where the search field is.
                        CarToast.makeText(
                            carContext, R.string.mode_destination_none, CarToast.LENGTH_LONG,
                        ).show()
                        screenManager.pop()
                    }
                },
            )
            .addItem(row(R.drawable.ic_nearest, carContext.getString(R.string.mode_nearest), null) {
                show(SearchMode.Nearest)
            })
            .build()

        return ListTemplate.Builder()
            .setTitle(carContext.getString(categoryTitle(category)))
            .setHeaderAction(Action.BACK)
            .setSingleList(items)
            .build()
    }

    private fun show(mode: SearchMode) {
        screenManager.push(ResultsScreen(carContext, category, mode))
    }

    // A large icon and a short title; a second line only where it tells the driver something.
    private fun row(@DrawableRes iconRes: Int, title: String, text: String?, onClick: () -> Unit): Row =
        Row.Builder()
            .setTitle(title)
            .apply { text?.let { addText(it) } }
            .setImage(
                CarIcon.Builder(IconCompat.createWithResource(carContext, iconRes))
                    .setTint(CarColor.DEFAULT)
                    .build(),
                Row.IMAGE_TYPE_LARGE,
            )
            .setOnClickListener(onClick)
            .build()

    /** Finds the road's number for the first row. One refresh at most, when it's known. */
    private fun lookUpRoad() {
        lifecycleScope.launch {
            try {
                val fix = locationProvider.current() ?: return@launch
                val heading = locationProvider.heading(fix)
                if (heading == null) {
                    noHeading = true
                } else {
                    val road = routeRepository.roadAhead(LatLon(fix.latitude, fix.longitude), heading)
                    roadLabel = roadLabel(road.ref, road.name) ?: return@launch
                }
                invalidate()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not look up the road ahead", e)
            }
        }
    }

    companion object {
        private const val TAG = "NearbyStations"

        fun categoryTitle(category: Category): Int = when (category) {
            Category.FUEL -> R.string.fuel_title
            Category.BURGER -> R.string.burger_title
            Category.COMBO -> R.string.results_combo
        }

        /**
         * How the road is named in the row: its number as signposted ("E4" for OSM's "E 4",
         * "40"), else its street name.
         */
        internal fun roadLabel(ref: String?, name: String?): String? =
            ref?.trim()?.replace(EUROPE_ROAD) { "E${it.groupValues[1]}" }?.ifEmpty { null }
                ?: name?.trim()?.ifEmpty { null }

        private val EUROPE_ROAD = Regex("""^E\s+(\d+)$""")
    }
}
