package com.example.nearestcirclek

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.text.SpannableString
import android.text.Spanned
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarLocation
import androidx.car.app.model.Distance
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Metadata
import androidx.car.app.model.Place
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.PlaceMarker
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The app's only screen: a host-drawn map (PlaceListMapTemplate) with the three nearest
 * Circle K stations as tappable rows. Tapping a row hands the destination to the car's
 * navigation app.
 */
class NearbyStationsScreen(carContext: CarContext) : Screen(carContext) {

    private sealed interface UiState {
        data object NeedsPermission : UiState
        data object Loading : UiState
        data class Loaded(val stations: List<Station>) : UiState
        data class Error(val messageRes: Int) : UiState
    }

    private val locationProvider = LocationProvider(carContext)
    private val repository = StationRepository()
    private var state: UiState = UiState.Loading
    private var loadJob: Job? = null

    init {
        if (hasLocationPermission()) load() else state = UiState.NeedsPermission
    }

    // MessageTemplate.setTitle/setHeaderAction are deprecated in favour of setHeader(Header),
    // which needs a newer Car API level than the car's host may offer; keep the old calls.
    @Suppress("DEPRECATION")
    override fun onGetTemplate(): Template = when (val s = state) {
        UiState.NeedsPermission -> MessageTemplate.Builder(carContext.getString(R.string.permission_needed))
            .setTitle(carContext.getString(R.string.title))
            .setHeaderAction(Action.APP_ICON)
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.grant_permission))
                    .setOnClickListener { requestPermission() }
                    .build(),
            )
            .build()

        is UiState.Error -> MessageTemplate.Builder(carContext.getString(s.messageRes))
            .setTitle(carContext.getString(R.string.title))
            .setHeaderAction(Action.APP_ICON)
            .addAction(
                Action.Builder()
                    .setTitle(carContext.getString(R.string.retry))
                    .setOnClickListener { load() }
                    .build(),
            )
            .build()

        UiState.Loading -> mapTemplate().setLoading(true).build()

        is UiState.Loaded -> {
            val items = ItemList.Builder()
                .setNoItemsMessage(carContext.getString(R.string.no_stations))
            s.stations.forEachIndexed { index, station -> items.addItem(stationRow(index, station)) }
            mapTemplate()
                .setItemList(items.build())
                .setActionStrip(
                    ActionStrip.Builder()
                        .addAction(
                            Action.Builder()
                                .setTitle(carContext.getString(R.string.refresh))
                                .setOnClickListener { load() }
                                .build(),
                        )
                        .build(),
                )
                .build()
        }
    }

    private fun mapTemplate() = PlaceListMapTemplate.Builder()
        .setTitle(carContext.getString(R.string.title))
        .setHeaderAction(Action.APP_ICON)
        .setCurrentLocationEnabled(hasLocationPermission())

    private fun stationRow(index: Int, station: Station): Row {
        // DistanceSpan lets the host format the distance in the driver's preferred units.
        val distance = SpannableString(" ").apply {
            setSpan(
                DistanceSpan.create(Distance.create(station.distanceMeters / 1000.0, Distance.UNIT_KILOMETERS)),
                0, 1, Spanned.SPAN_INCLUSIVE_INCLUSIVE,
            )
        }
        val place = Place.Builder(CarLocation.create(station.latitude, station.longitude))
            .setMarker(PlaceMarker.Builder().setLabel((index + 1).toString()).build())
            .build()
        return Row.Builder()
            .setTitle(station.name)
            .addText(distance)
            .apply { station.address?.let { addText(it) } }
            .setMetadata(Metadata.Builder().setPlace(place).build())
            .setOnClickListener { navigateTo(station) }
            .build()
    }

    private fun navigateTo(station: Station) {
        val uri = ("geo:${station.latitude},${station.longitude}" +
            "?q=${station.latitude},${station.longitude}(${Uri.encode(station.name)})").toUri()
        try {
            carContext.startCarApp(Intent(CarContext.ACTION_NAVIGATE, uri))
        } catch (e: Exception) {
            Log.w(TAG, "Could not start navigation", e)
            CarToast.makeText(carContext, station.name, CarToast.LENGTH_LONG).show()
        }
    }

    private fun load() {
        loadJob?.cancel()
        state = UiState.Loading
        invalidate()
        loadJob = lifecycleScope.launch {
            state = try {
                val location = locationProvider.current()
                if (location == null) {
                    UiState.Error(R.string.no_location)
                } else {
                    UiState.Loaded(repository.nearest(location.latitude, location.longitude))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load stations", e)
                UiState.Error(R.string.load_failed)
            }
            invalidate()
        }
    }

    private fun requestPermission() {
        carContext.requestPermissions(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        ) { granted, _ ->
            if (granted.isNotEmpty()) load()
        }
    }

    private fun hasLocationPermission(): Boolean =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
            ContextCompat.checkSelfPermission(carContext, it) == PackageManager.PERMISSION_GRANTED
        }

    private companion object {
        const val TAG = "NearbyStations"
    }
}
