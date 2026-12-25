package com.example.nearestcirclek

import android.content.Context
import androidx.core.content.edit

/** The driver's saved choices. */
class Settings(context: Context) {

    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /**
     * How far from the road to the destination (straight line) a place may be, in km, for
     * all three buttons. Only used when a destination is set. Always within
     * [MIN_MAX_DETOUR_KM]..[MAX_MAX_DETOUR_KM].
     */
    var maxDetourKm: Int
        get() = prefs.getInt(KEY_MAX_DETOUR_KM, DEFAULT_MAX_DETOUR_KM).coerceIn(MIN_MAX_DETOUR_KM, MAX_MAX_DETOUR_KM)
        set(value) = prefs.edit { putInt(KEY_MAX_DETOUR_KM, value.coerceIn(MIN_MAX_DETOUR_KM, MAX_MAX_DETOUR_KM)) }

    /**
     * The chains of [kind] the driver uses, never empty, primary first and then in
     * [Brand] order (largest chains first).
     */
    fun chosen(kind: Brand.Kind): List<Brand> {
        val primary = primary(kind)
        return listOf(primary) + (storedChosen(kind) - primary).sortedBy { it.ordinal }
    }

    /** The chain of [kind] starred as primary: always one of [chosen]. */
    fun primary(kind: Brand.Kind): Brand {
        val chosen = storedChosen(kind)
        val stored = prefs.getString(primaryKey(kind), null)?.let { parse(it, kind) }
        return stored?.takeIf { it in chosen }
            ?: defaultPrimary(kind).takeIf { it in chosen }
            ?: chosen.minBy { it.ordinal }
    }

    /**
     * Turns [brand] on or off. Returns false (and changes nothing) when it is the only chosen
     * chain of its kind: at least one must stay. Turning off the primary passes the star on
     * to the largest remaining chain.
     */
    fun toggle(brand: Brand): Boolean {
        val chosen = storedChosen(brand.kind)
        if (brand in chosen) {
            if (chosen.size == 1) return false
            val rest = chosen - brand
            prefs.edit {
                putString(chosenKey(brand.kind), rest.joinToString(",") { it.name })
                if (primary(brand.kind) == brand) putString(primaryKey(brand.kind), rest.minBy { it.ordinal }.name)
            }
        } else {
            prefs.edit { putString(chosenKey(brand.kind), (chosen + brand).joinToString(",") { it.name }) }
        }
        return true
    }

    /** Stars [brand] as the primary chain of its kind, choosing it if it wasn't already. */
    fun setPrimary(brand: Brand) {
        val chosen = storedChosen(brand.kind)
        prefs.edit {
            if (brand !in chosen) putString(chosenKey(brand.kind), (chosen + brand).joinToString(",") { it.name })
            putString(primaryKey(brand.kind), brand.name)
        }
    }

    private fun storedChosen(kind: Brand.Kind): Set<Brand> =
        prefs.getString(chosenKey(kind), null)
            ?.split(",")
            ?.mapNotNull { parse(it, kind) }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }
            ?: defaultChosen(kind)

    private fun parse(name: String, kind: Brand.Kind): Brand? =
        Brand.entries.firstOrNull { it.name == name && it.kind == kind }

    companion object {
        const val DEFAULT_MAX_DETOUR_KM = 3
        const val MIN_MAX_DETOUR_KM = 1
        const val MAX_MAX_DETOUR_KM = 10
        private const val KEY_MAX_DETOUR_KM = "max_detour_km"

        // Defaults: Circle K (primary) and Ingo for fuel; Max (primary) and McDonald's for burgers.
        private fun defaultChosen(kind: Brand.Kind): Set<Brand> = when (kind) {
            Brand.Kind.FUEL -> setOf(Brand.CIRCLE_K, Brand.INGO)
            Brand.Kind.BURGER -> setOf(Brand.MAX, Brand.MCDONALDS)
        }

        private fun defaultPrimary(kind: Brand.Kind): Brand = when (kind) {
            Brand.Kind.FUEL -> Brand.CIRCLE_K
            Brand.Kind.BURGER -> Brand.MAX
        }

        private fun chosenKey(kind: Brand.Kind) = "chosen_${kind.name.lowercase()}"
        private fun primaryKey(kind: Brand.Kind) = "primary_${kind.name.lowercase()}"
    }
}
