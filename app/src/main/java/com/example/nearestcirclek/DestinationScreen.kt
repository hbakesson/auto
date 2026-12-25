package com.example.nearestcirclek

import android.util.Log
import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * "Mot destinationen": the car's search field for a destination (with the host's voice
 * input) on top. Under it is the last destination, if any, for a quick repeat. The max
 * detour from the route is set on the settings' GPS tab.
 *
 * A submitted search replaces the list with matching destinations. Picking one remembers it
 * ([Trip.destination]) and opens the [category]'s results along the route to it.
 */
class DestinationScreen(
    carContext: CarContext,
    private val category: Category,
) : Screen(carContext) {

    private val destinationSearch = DestinationSearch()

    private var submitted: String? = null // the last submitted search; null shows the start list
    private var searchResults: List<Destination> = emptyList()
    private var searching = false
    private var searchError: Int? = null // message to show instead of results
    private var searchJob: Job? = null

    override fun onGetTemplate(): Template {
        val builder = SearchTemplate.Builder(searchCallback)
            .setHeaderAction(Action.BACK)
            .setSearchHint(carContext.getString(R.string.search_hint))
            // The host ignores new initial text while the field is showing (and newer hosts
            // clear it when the template refreshes), so this mostly matters after Back.
            .setInitialSearchText(submitted ?: Trip.destination?.name.orEmpty())
            .setShowKeyboardByDefault(false) // the keyboard would cover the last destination

        if (submitted != null && searching) return builder.setLoading(true).build()
        return builder.setItemList(if (submitted == null) startItems() else searchItems()).build()
    }

    private fun startItems(): ItemList = ItemList.Builder().apply {
        // With nothing to list the host shows this message under the field.
        setNoItemsMessage(carContext.getString(R.string.destination_empty))
        Trip.destination?.let { dest ->
            addItem(
                Row.Builder()
                    .setTitle(dest.name)
                    .addText(carContext.getString(R.string.destination_go))
                    .setImage(icon(R.drawable.ic_toward_destination), Row.IMAGE_TYPE_LARGE)
                    .setOnClickListener { showResults(dest) }
                    .build(),
            )
        }
    }.build()

    private fun showResults(destination: Destination) {
        Trip.destination = destination
        screenManager.push(ResultsScreen(carContext, category, SearchMode.ToDestination(destination)))
    }

    private fun searchItems(): ItemList {
        val items = ItemList.Builder().setNoItemsMessage(
            carContext.getString(searchError ?: R.string.no_destinations),
        )
        for (result in searchResults) {
            items.addItem(
                Row.Builder()
                    .setTitle(result.name)
                    .apply { result.description?.let { addText(it) } }
                    .setImage(icon(R.drawable.ic_destination))
                    .setOnClickListener {
                        // Back from the results shows the start list with this destination.
                        submitted = null
                        searchResults = emptyList()
                        showResults(result)
                    }
                    .build(),
            )
        }
        return items.build()
    }

    /**
     * Searching starts only on submit (Return / the search key, or voice input), so the driver
     * can type the whole destination first. Typing makes no network calls and no template
     * refresh, which on newer hosts would clear the field mid-word.
     */
    private val searchCallback = object : SearchTemplate.SearchCallback {
        override fun onSearchTextChanged(searchText: String) {
            // Clearing the field (e.g. with its ✕) goes back from results to the start list.
            if (searchText.isBlank() && submitted != null) {
                searchJob?.cancel()
                submitted = null
                searching = false
                searchResults = emptyList()
                invalidate()
            }
        }

        override fun onSearchSubmitted(searchText: String) {
            // Hosts also send a submit for an unchanged field; don't repeat a running search.
            if (searchText.isBlank() || (searchText == submitted && searching)) return
            search(searchText.trim())
        }
    }

    private fun search(text: String) {
        searchJob?.cancel()
        submitted = text
        searchJob = lifecycleScope.launch {
            searching = true
            invalidate()
            try {
                searchResults = destinationSearch.search(text)
                searchError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Destination search failed", e)
                searchResults = emptyList()
                searchError = R.string.search_failed
            }
            searching = false
            invalidate()
        }
    }

    private fun icon(@DrawableRes res: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, res))
            .setTint(CarColor.DEFAULT)
            .build()

    private companion object {
        const val TAG = "NearbyStations"
    }
}

/** What the driver chose during this run of the app. */
object Trip {
    /** The last destination searched for, offered again on [DestinationScreen]. */
    var destination: Destination? = null
}
