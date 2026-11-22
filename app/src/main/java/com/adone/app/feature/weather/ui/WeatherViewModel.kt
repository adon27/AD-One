package com.adone.app.feature.weather.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.WeatherLocation
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Validate
import com.adone.app.core.util.safely
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.weather.data.WeatherError
import com.adone.app.feature.weather.data.WeatherRepository
import com.adone.app.feature.weather.data.WeatherResult
import com.adone.app.feature.weather.domain.Forecast
import com.adone.app.feature.weather.domain.GeoPlace
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The place whose forecast is on screen. [savedId] is null for a search result or the current location. */
data class ShownPlace(val name: String, val region: String, val latitude: Double, val longitude: Double, val savedId: String? = null)

data class WeatherUiState(
    val loading: Boolean = true,
    val locations: List<WeatherLocation> = emptyList(),
    val shown: ShownPlace? = null,
    val forecast: Forecast? = null,
    val refreshing: Boolean = false,
    /** Why the last refresh failed; the forecast (if any) is then the cached one. */
    val error: WeatherError? = null,
    val errorDetail: String? = null,
    val searching: Boolean = false,
    /** null = no search shown; otherwise the places found. */
    val results: List<GeoPlace>? = null,
    val searchError: String? = null,
    val locating: Boolean = false,
    val locationNote: String? = null,
    val fahrenheit: Boolean = false,
)

class WeatherViewModel(private val repo: WeatherRepository) : ViewModel() {
    private val local = MutableStateFlow(WeatherUiState(fahrenheit = repo.fahrenheit))
    private var loadJob: Job? = null

    val state: StateFlow<WeatherUiState> =
        combine(repo.observeLocations(), local) { locations, s ->
            // Keep the shown place linked to its saved row (renamed, deleted or saved meanwhile).
            val shown = s.shown?.let { p ->
                val match = locations.firstOrNull { it.id == p.savedId } ?: locations.firstOrNull { sameSpot(it, p) }
                if (match != null) p.copy(name = match.name, region = match.region, savedId = match.id) else p.copy(savedId = null)
            }
            s.copy(loading = false, locations = locations, shown = shown)
        }.stateInVm(viewModelScope, WeatherUiState())

    init {
        viewModelScope.launch {
            val saved = repo.observeLocations().first()
            val start = saved.firstOrNull { it.isDefault } ?: saved.firstOrNull()
            if (start != null && local.value.shown == null) show(start)
        }
    }

    private fun sameSpot(l: WeatherLocation, p: ShownPlace) =
        kotlin.math.abs(l.latitude - p.latitude) < 0.005 && kotlin.math.abs(l.longitude - p.longitude) < 0.005

    fun show(location: WeatherLocation) =
        show(ShownPlace(location.name, location.region, location.latitude, location.longitude, location.id))

    /** Shows the cached forecast at once (if any), then refreshes from the network. */
    fun show(place: ShownPlace) {
        loadJob?.cancel()
        local.update { it.copy(shown = place, forecast = null, error = null, errorDetail = null, results = null, searchError = null, refreshing = true) }
        loadJob = viewModelScope.launch {
            safelyOrNull { repo.cached(place.latitude, place.longitude) }?.let { cached -> local.update { it.copy(forecast = cached) } }
            load(place)
        }
    }

    fun refresh() {
        val place = local.value.shown ?: return
        if (local.value.refreshing) return
        loadJob?.cancel()
        local.update { it.copy(refreshing = true) }
        loadJob = viewModelScope.launch { load(place) }
    }

    private suspend fun load(place: ShownPlace) {
        // Whatever the network or the answer does, "refreshing" ends: an unexpected failure is shown as a service problem.
        when (val result = safely { repo.fetch(place.latitude, place.longitude) }.valueOrNull() ?: WeatherResult.Failed(WeatherError.SERVICE)) {
            is WeatherResult.Ok -> local.update { it.copy(forecast = result.value, refreshing = false, error = null, errorDetail = null) }
            is WeatherResult.Failed -> local.update { it.copy(refreshing = false, error = result.error, errorDetail = result.detail) }
        }
    }

    fun search(query: String) {
        val q = query.trim()
        if (q.length < 2) {
            local.update { it.copy(searchError = "Type at least two letters of a place name", results = null) }
            return
        }
        if (local.value.searching) return
        local.update { it.copy(searching = true, searchError = null, results = null) }
        viewModelScope.launch {
            when (val result = safely { repo.search(q) }.valueOrNull() ?: WeatherResult.Failed(WeatherError.SERVICE)) {
                is WeatherResult.Ok -> local.update { it.copy(searching = false, results = result.value) }
                is WeatherResult.Failed -> local.update { it.copy(searching = false, searchError = result.detail ?: result.error.message) }
            }
        }
    }

    fun closeResults() = local.update { it.copy(results = null, searchError = null) }

    fun pick(place: GeoPlace) = show(ShownPlace(place.name, place.region, place.latitude, place.longitude))

    /** Call after location permission was granted. */
    fun useCurrentLocation() {
        if (local.value.locating) return
        local.update { it.copy(locating = true, locationNote = null) }
        viewModelScope.launch {
            val fix = safelyOrNull { repo.currentLocation() }
            if (fix == null) {
                local.update { it.copy(locating = false, locationNote = "Your location could not be found. Turn on location, or search for a place by name.") }
            } else {
                local.update { it.copy(locating = false) }
                show(ShownPlace("Current location", "", fix.latitude, fix.longitude))
            }
        }
    }

    fun locationDenied() = local.update {
        it.copy(locationNote = "Location was not allowed. That is fine: search for a place by name instead.")
    }

    fun hasLocationPermission() = repo.hasLocationPermission()

    fun setFahrenheit(value: Boolean) {
        repo.fahrenheit = value
        local.update { it.copy(fahrenheit = value) }
    }

    /** Saves the shown place. Returns an error for the name field, or null when saved. */
    fun saveShown(name: String, makeDefault: Boolean): String? {
        val place = local.value.shown ?: return "Nothing to save"
        Validate.name(name, "Name", max = 60)?.let { return it }
        val first = state.value.locations.isEmpty()
        viewModelScope.launch {
            repo.saveLocation(
                WeatherLocation(name = name.trim(), region = place.region, latitude = place.latitude, longitude = place.longitude, isDefault = makeDefault || first)
            )
        }
        return null
    }

    fun rename(location: WeatherLocation, name: String): String? {
        Validate.name(name, "Name", max = 60)?.let { return it }
        viewModelScope.launch { repo.saveLocation(location.copy(name = name.trim())) }
        return null
    }

    fun setDefault(location: WeatherLocation) = viewModelScope.launch { repo.setDefault(location.id) }
    fun delete(location: WeatherLocation) = viewModelScope.launch { repo.deleteLocation(location) }
}
