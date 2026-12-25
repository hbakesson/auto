package com.example.nearestcirclek

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.SectionedItemList
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.drawable.IconCompat

/**
 * Which chains the buttons search for, in two tabs: "Bensinstationer" (the ten largest fuel
 * chains in Sweden) and "Hamburgare" (the five most common burger chains). A third tab,
 * "GPS", holds the max detour from the road or route (default 3 km) with down/up arrows.
 *
 * The icon on the left of a row shows its state: a filled star for the primary chain, a
 * check mark for another chosen chain, an empty ring for one that's off. Tapping a row
 * turns a chain on or off; the star button at the end of the row makes it the primary
 * chain. Bensin and Burgare show three places of the primary chain, then the nearest place
 * of any other chosen chain. At least one chain of each kind stays chosen.
 *
 * Host quirks this works around:
 * - A [TabTemplate] must use the app icon as its header action, so there's no back arrow
 *   (and the car has no back button). The host doesn't show a tab list's action strip
 *   either, so each tab starts with a "Done" row (back arrow) that pops back.
 * - The host crashes on a tab's list without a title, so it gets one (not shown).
 * - The host doesn't redraw row action icons when the template refreshes (row images it
 *   does), so the star button always shows the same outline icon and the state lives in the
 *   row image.
 *
 * Tabs and row actions need Car API 6. Older hosts get one list with all three sections and
 * a back arrow; tapping a chain cycles off → on → primary (★) → off, and tapping the detour
 * row steps it up, wrapping at the top.
 */
class SettingsScreen(carContext: CarContext) : Screen(carContext) {

    private val settings = Settings(carContext)
    private val api6 = carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_6
    /** The shown tab: a [Brand.Kind] name, or [GPS_TAB]. */
    private var activeTab = Brand.Kind.FUEL.name

    override fun onGetTemplate(): Template = if (api6) tabs() else sections()

    private fun tabs(): Template = TabTemplate.Builder(
        object : TabTemplate.TabCallback {
            override fun onTabSelected(tabContentId: String) {
                activeTab = tabContentId
                invalidate()
            }
        },
    )
        .setHeaderAction(Action.APP_ICON)
        .addTab(tab(Brand.Kind.FUEL.name, R.string.settings_fuel, R.drawable.ic_fuel_pump))
        .addTab(tab(Brand.Kind.BURGER.name, R.string.settings_burger, R.drawable.ic_burger))
        .addTab(tab(GPS_TAB, R.string.settings_gps, R.drawable.ic_nearest))
        .setTabContents(TabContents.Builder(tabList(activeTab)).build())
        .setActiveTabContentId(activeTab)
        .build()

    private fun tab(contentId: String, @StringRes titleRes: Int, @DrawableRes iconRes: Int): Tab =
        Tab.Builder()
            .setTitle(carContext.getString(titleRes))
            .setIcon(icon(iconRes))
            .setContentId(contentId)
            .build()

    // ListTemplate.setTitle is deprecated in favour of setHeader (newer Car API). The
    // templates host crashes on a tab's list without a title ("Either the title or start
    // header action must be set").
    @Suppress("DEPRECATION")
    private fun tabList(tab: String): ListTemplate = ListTemplate.Builder()
        .setTitle(carContext.getString(R.string.settings_title))
        .setSingleList(
            if (tab == GPS_TAB) gpsItems(withDone = true) else brandItems(Brand.Kind.valueOf(tab), withDone = true),
        )
        .build()

    // ListTemplate.setTitle/setHeaderAction are deprecated in favour of setHeader(Header),
    // which needs a newer Car API level than the car's host may offer; keep the old calls.
    @Suppress("DEPRECATION")
    private fun sections(): Template = ListTemplate.Builder()
        .setTitle(carContext.getString(R.string.settings_title))
        .setHeaderAction(Action.BACK)
        .addSectionedList(SectionedItemList.create(brandItems(Brand.Kind.FUEL), carContext.getString(R.string.settings_fuel)))
        .addSectionedList(SectionedItemList.create(brandItems(Brand.Kind.BURGER), carContext.getString(R.string.settings_burger)))
        .addSectionedList(SectionedItemList.create(gpsItems(), carContext.getString(R.string.settings_gps)))
        .build()

    private fun ItemList.Builder.addDone(withDone: Boolean) = apply {
        if (withDone) {
            addItem(
                Row.Builder()
                    .setTitle(carContext.getString(R.string.settings_done))
                    .setImage(icon(R.drawable.ic_back))
                    .setOnClickListener { finish() }
                    .build(),
            )
        }
    }

    private fun gpsItems(withDone: Boolean = false): ItemList =
        ItemList.Builder().addDone(withDone).addItem(detourRow()).build()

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
        if (api6) {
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

    private fun brandItems(kind: Brand.Kind, withDone: Boolean = false): ItemList {
        val chosen = settings.chosen(kind).toSet()
        val primary = settings.primary(kind)
        val items = ItemList.Builder().addDone(withDone)
        for (brand in Brand.of(kind)) items.addItem(brandRow(brand, brand in chosen, brand == primary))
        return items.build()
    }

    private fun brandRow(brand: Brand, chosen: Boolean, primary: Boolean): Row {
        val row = Row.Builder()
            .setTitle(brand.displayName)
            .setImage(
                icon(
                    when {
                        primary -> R.drawable.ic_star
                        chosen -> R.drawable.ic_checked
                        else -> R.drawable.ic_unchecked
                    },
                ),
            )
        if (primary) row.addText(carContext.getString(R.string.settings_primary))
        if (api6) {
            row.setOnClickListener { toggle(brand) }
            row.addAction(
                Action.Builder()
                    .setIcon(icon(R.drawable.ic_star_outline))
                    .setOnClickListener {
                        if (!primary) {
                            settings.setPrimary(brand)
                            invalidate()
                        }
                    }
                    .build(),
            )
        } else {
            row.setOnClickListener {
                when {
                    !chosen -> toggle(brand)
                    !primary -> settings.setPrimary(brand).also { invalidate() }
                    else -> toggle(brand)
                }
            }
        }
        return row.build()
    }

    private fun toggle(brand: Brand) {
        if (settings.toggle(brand)) {
            invalidate()
        } else {
            CarToast.makeText(carContext, carContext.getString(R.string.settings_keep_one), CarToast.LENGTH_SHORT).show()
        }
    }

    private fun icon(@DrawableRes res: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, res))
            .setTint(CarColor.DEFAULT)
            .build()

    private companion object {
        const val GPS_TAB = "GPS"
    }
}
