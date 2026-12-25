package com.example.nearestcirclek

import android.Manifest
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat

/**
 * The start screen: three large-icon rows with a single word each, Bensin, Burgare and
 * Ett stopp. The icons carry the meaning, so there is no secondary text. Each opens
 * [ModeScreen], which asks where to look. The destination search lives on
 * [DestinationScreen], behind "Mot destinationen".
 *
 * A small gear at the top right opens the settings.
 */
class HomeScreen(carContext: CarContext) : Screen(carContext) {

    // MessageTemplate/ListTemplate setTitle/setHeaderAction are deprecated in favour of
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

        val items = ItemList.Builder()
            .addItem(categoryRow(R.drawable.ic_fuel_pump, R.string.fuel_title, Category.FUEL))
            .addItem(categoryRow(R.drawable.ic_burger, R.string.burger_title, Category.BURGER))
            .addItem(categoryRow(R.drawable.ic_fuel_burger, R.string.combo_title, Category.COMBO))
            .build()
        return ListTemplate.Builder()
            .setTitle(carContext.getString(R.string.app_name))
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(items)
            // The gear sits in the header, top right.
            .setActionStrip(ActionStrip.Builder().addAction(settingsAction()).build())
            .build()
    }

    // A small gear: which chains to search for.
    private fun settingsAction(): Action =
        Action.Builder()
            .setIcon(icon(R.drawable.ic_settings))
            .setOnClickListener { screenManager.push(SettingsScreen(carContext)) }
            .build()

    // A large icon and one word: the icon does the talking.
    private fun categoryRow(@DrawableRes iconRes: Int, @StringRes titleRes: Int, category: Category): Row =
        Row.Builder()
            .setTitle(carContext.getString(titleRes))
            .setImage(icon(iconRes), Row.IMAGE_TYPE_LARGE)
            .setOnClickListener { screenManager.push(ModeScreen(carContext, category)) }
            .build()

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
