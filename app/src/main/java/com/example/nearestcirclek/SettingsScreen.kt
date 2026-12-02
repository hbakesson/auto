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
import androidx.car.app.model.Template
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.drawable.IconCompat

/**
 * Which chains the buttons search for: the ten largest fuel station chains and the ten
 * largest burger chains in Sweden, in two sections. The icon on the left shows the state:
 * a filled star for the primary chain, a check mark for another chosen chain, an empty ring
 * for one that's off. Tapping a row turns a chain on or off; the star button at the end of
 * the row makes it the primary chain. Bensin and Burgare show three places of the primary
 * chain, then the nearest place of any other chosen chain. At least one chain of each kind
 * stays chosen.
 *
 * The star button always shows the same outline icon: the templates host doesn't redraw
 * row action icons when the template refreshes (row images it does), so the state lives in
 * the row image.
 *
 * The star is a row action, which needs Car API 6. On older hosts, tapping a row cycles
 * off → on → primary (★) → off instead.
 */
class SettingsScreen(carContext: CarContext) : Screen(carContext) {

    private val settings = Settings(carContext)
    private val rowActions = carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_6

    // ListTemplate.setTitle/setHeaderAction are deprecated in favour of setHeader(Header),
    // which needs a newer Car API level than the car's host may offer; keep the old calls.
    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template = ListTemplate.Builder()
        .setTitle(carContext.getString(R.string.settings_title))
        .setHeaderAction(Action.BACK)
        .addSectionedList(section(Brand.Kind.FUEL, R.string.settings_fuel))
        .addSectionedList(section(Brand.Kind.BURGER, R.string.settings_burger))
        .build()

    private fun section(kind: Brand.Kind, @StringRes headerRes: Int): SectionedItemList {
        val chosen = settings.chosen(kind).toSet()
        val primary = settings.primary(kind)
        val items = ItemList.Builder()
        for (brand in Brand.of(kind)) items.addItem(brandRow(brand, brand in chosen, brand == primary))
        return SectionedItemList.create(items.build(), carContext.getString(headerRes))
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
        if (rowActions) {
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
}
