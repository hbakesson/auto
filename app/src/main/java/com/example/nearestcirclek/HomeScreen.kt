package com.example.nearestcirclek

import android.Manifest
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat

/**
 * The start screen: a grid of four large icon tiles and nothing else. No dividers, little
 * text. The icon carries the meaning and a one-word title confirms it.
 *
 * Fuel, burgers and both together come first, since they're what the driver came for. The
 * fourth tile is the destination ("Where to?"). It opens [DestinationScreen], which holds
 * the search field and the max detour setting, because both only matter on the way
 * somewhere. Once a destination is set, the tile shows its name and the detour used, and
 * the other three tiles search along the route.
 */
class HomeScreen(carContext: CarContext) : Screen(carContext) {

    private val settings = Settings(carContext)
    private var destination: Destination? = null

    // GridTemplate/MessageTemplate.setTitle/setHeaderAction are deprecated in favour of
    // setHeader(Header), which needs a newer Car API level than the car's host may offer.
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

        val tiles = ItemList.Builder()
            .addItem(categoryTile(R.drawable.ic_fuel_pump, R.string.fuel_title, Category.FUEL))
            .addItem(categoryTile(R.drawable.ic_burger, R.string.burger_title, Category.BURGER))
            .addItem(categoryTile(R.drawable.ic_fuel_burger, R.string.combo_title, Category.COMBO))
            .addItem(destinationTile())
            .build()

        return GridTemplate.Builder()
            .setTitle(carContext.getString(R.string.app_name))
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(tiles)
            .build()
    }

    private fun categoryTile(
        @DrawableRes iconRes: Int,
        @StringRes titleRes: Int,
        category: Category,
    ): GridItem = GridItem.Builder()
        .setImage(icon(iconRes), GridItem.IMAGE_TYPE_LARGE)
        // One word: the host fits four tiles per row in portrait, so longer text is cut off.
        .setTitle(carContext.getString(titleRes))
        .setOnClickListener { screenManager.push(ResultsScreen(carContext, category, destination)) }
        .build()

    /** "Where to?", or the destination's name and the max detour once one is set. */
    private fun destinationTile(): GridItem {
        val dest = destination
        return GridItem.Builder()
            .setImage(icon(if (dest == null) R.drawable.ic_search else R.drawable.ic_destination), GridItem.IMAGE_TYPE_LARGE)
            .setTitle(dest?.name ?: carContext.getString(R.string.destination_tile_title))
            .apply {
                if (dest != null) setText(carContext.getString(R.string.destination_tile_text, settings.maxDetourKm))
            }
            .setOnClickListener {
                screenManager.pushForResult(DestinationScreen(carContext, destination)) { result ->
                    // Back without choosing leaves the destination as it was.
                    if (result is DestinationScreen.Result) destination = result.destination
                    invalidate() // also picks up a changed max detour
                }
            }
            .build()
    }

    private fun icon(@DrawableRes res: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, res))
            .setTint(CarColor.DEFAULT)
            .build()

    private fun requestPermission() {
        carContext.requestPermissions(LOCATION_PERMISSIONS) { granted, _ ->
            if (granted.isNotEmpty()) invalidate()
        }
    }

    private fun hasLocationPermission(): Boolean = LOCATION_PERMISSIONS.any {
        ContextCompat.checkSelfPermission(carContext, it) == PackageManager.PERMISSION_GRANTED
    }

    private companion object {
        val LOCATION_PERMISSIONS =
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}
