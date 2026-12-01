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

    companion object {
        const val DEFAULT_MAX_DETOUR_KM = 3
        const val MIN_MAX_DETOUR_KM = 1
        const val MAX_MAX_DETOUR_KM = 10
        private const val KEY_MAX_DETOUR_KM = "max_detour_km"
    }
}
