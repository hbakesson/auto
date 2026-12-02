package com.example.nearestcirclek

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** One-shot access to the car's position. Callers must hold a location permission. */
class LocationProvider(private val context: Context) {

    private val lm = context.getSystemService(LocationManager::class.java)

    @SuppressLint("MissingPermission")
    suspend fun current(timeoutMs: Long = 15_000): Location? {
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
        if (fix.hasBearing() && (!fix.hasSpeed() || fix.speed >= MIN_SPEED_MPS)) return fix.bearing
        val before = moved ?: return null
        if (fix.time - before.time > MAX_AGE_MS || before.distanceTo(fix) < MIN_MOVE_METERS) return null
        return (before.bearingTo(fix) + 360f) % 360f
    }

    private fun remember(fix: Location) {
        synchronized(LocationProvider) {
            val previous = last
            if (previous != null && previous.distanceTo(fix) >= MIN_MOVE_METERS) moved = previous
            last = fix
        }
    }

    private companion object {
        const val MIN_SPEED_MPS = 1.5f
        const val MIN_MOVE_METERS = 30f
        const val MAX_AGE_MS = 10 * 60 * 1000L

        // Shared by every screen: the latest fix, and the latest one the car has since moved from.
        @Volatile var last: Location? = null
        @Volatile var moved: Location? = null
    }
}
