package com.example.nearestcirclek

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * One-shot access to the car's position. Callers must hold a location permission.
 * Until the car has given a real fix (none now and no last known one), it returns
 * [DEFAULT_POSITION], Renstiernas gata 16 in Stockholm.
 */
class LocationProvider(private val context: Context) {

    private val lm = context.getSystemService(LocationManager::class.java)

    suspend fun current(timeoutMs: Long = 15_000): Location = real(timeoutMs) ?: defaultPosition()

    @SuppressLint("MissingPermission")
    private suspend fun real(timeoutMs: Long): Location? {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        val provider = candidates
            .firstOrNull { lm.allProviders.contains(it) && lm.isProviderEnabled(it) }
            ?: return null

        val fresh = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                LocationManagerCompat.getCurrentLocation(
                    lm, provider, signal, ContextCompat.getMainExecutor(context),
                ) { cont.resume(it) }
            }
        }
        return (fresh ?: lm.getLastKnownLocation(provider))?.also(::remember)
    }

    /**
     * The direction of travel at [fix] in degrees (0 = north, clockwise), or null if unknown.
     * Uses the fix's own bearing when the car is moving. Otherwise it takes the direction
     * from an earlier fix this process saw at least [MIN_MOVE_METERS] away, so a parked car
     * (or an emulator fed `geo fix` points) still gets one after it has moved.
     */
    fun heading(fix: Location): Float? {
        if (fix.provider == DEFAULT_PROVIDER) return null
        if (fix.hasBearing() && (!fix.hasSpeed() || fix.speed >= MIN_SPEED_MPS)) return fix.bearing
        val before = moved ?: return null
        if (fix.time - before.time > MAX_AGE_MS || before.distanceTo(fix) < MIN_MOVE_METERS) return null
        return (before.bearingTo(fix) + 360f) % 360f
    }

    /** Where the car is and the direction it is driving in (degrees, 0 = north, clockwise). */
    data class Direction(val fix: Location, val bearing: Float)

    /**
     * The direction of travel for "Längs denna vägen", as the driver specified: the car's
     * own bearing when it is moving, otherwise a second fix [waitMs] after [first] and the
     * direction from [first] to it. Null without a real fix, or if the car moved less than
     * [MIN_STEP_METERS] in that time.
     */
    suspend fun direction(first: Location, waitMs: Long = DIRECTION_WAIT_MS): Direction? {
        if (first.provider == DEFAULT_PROVIDER) return null
        movingBearing(first)?.let { return Direction(first, it) }
        delay(waitMs)
        val second = real(SECOND_FIX_TIMEOUT_MS) ?: return null
        movingBearing(second)?.let { return Direction(second, it) }
        if (first.distanceTo(second) < MIN_STEP_METERS) return null
        return Direction(second, (first.bearingTo(second) + 360f) % 360f)
    }

    private fun movingBearing(fix: Location): Float? =
        fix.bearing.takeIf { fix.hasBearing() && fix.hasSpeed() && fix.speed >= MIN_SPEED_MPS }

    private fun remember(fix: Location) {
        synchronized(LocationProvider) {
            val previous = last
            if (previous != null && previous.distanceTo(fix) >= MIN_MOVE_METERS) moved = previous
            last = fix
        }
    }

    // Not remembered: it isn't where the car is, so it mustn't feed the heading.
    private fun defaultPosition() = Location(DEFAULT_PROVIDER).apply {
        latitude = DEFAULT_POSITION.lat
        longitude = DEFAULT_POSITION.lon
        time = System.currentTimeMillis()
    }

    companion object {
        /** Renstiernas gata 16, Stockholm: used until the car reports a real position. */
        val DEFAULT_POSITION = LatLon(59.3148, 18.0872)
        private const val DEFAULT_PROVIDER = "default"

        private const val MIN_SPEED_MPS = 1.5f
        private const val MIN_MOVE_METERS = 30f
        private const val MAX_AGE_MS = 10 * 60 * 1000L

        // "Längs denna vägen": a second fix this long after the first, which must be this far away.
        const val DIRECTION_WAIT_MS = 4_000L
        private const val SECOND_FIX_TIMEOUT_MS = 5_000L
        private const val MIN_STEP_METERS = 10f

        // Shared by every screen: the latest fix, and the latest one the car has since moved from.
        @Volatile private var last: Location? = null
        @Volatile private var moved: Location? = null
    }
}
