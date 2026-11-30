package com.example.nearestcirclek

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template

/** A radio list for choosing how far from the road to the destination places may be. */
class DetourScreen(carContext: CarContext) : Screen(carContext) {

    private val settings = Settings(carContext)

    // ListTemplate.setTitle/setHeaderAction are deprecated in favour of setHeader(Header),
    // which needs a newer Car API level than the car's host may offer; keep the old calls.
    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template {
        val options = Settings.DETOUR_OPTIONS_KM
        val items = ItemList.Builder()
        for (km in options) {
            items.addItem(Row.Builder().setTitle(carContext.getString(R.string.detour_option, km)).build())
        }
        items.setSelectedIndex(options.indexOf(settings.maxDetourKm).coerceAtLeast(0))
        items.setOnSelectedListener { index ->
            settings.maxDetourKm = options[index]
            screenManager.pop()
        }
        return ListTemplate.Builder()
            .setTitle(carContext.getString(R.string.detour_screen_title))
            .setHeaderAction(Action.BACK)
            .setSingleList(items.build())
            .build()
    }
}
