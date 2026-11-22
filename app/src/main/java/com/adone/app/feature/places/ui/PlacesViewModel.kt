package com.adone.app.feature.places.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.SavedPlace
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Validate
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.places.data.PlacesRepository
import com.adone.app.feature.places.domain.Geo
import com.adone.app.feature.places.domain.LatLng
import com.adone.app.feature.places.domain.PlaceKind
import com.adone.app.feature.places.domain.RecentSearches
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaceRow(val place: SavedPlace, /** "3.2 km from Home", or null */ val distance: String?)

/** A location found by GPS, waiting for the user to name and save it. */
data class FoundSpot(val latitude: Double, val longitude: Double, val approximate: Boolean, val accuracyMeters: Int?)

data class PlacesUiState(
    val loading: Boolean = true,
    val rows: List<PlaceRow> = emptyList(),
    /** Free-text searches opened in the maps app during this session; never stored. */
    val recent: List<String> = emptyList(),
    val locating: Boolean = false,
    val found: FoundSpot? = null,
    val locationNote: String? = null,
)

data class PlaceFormErrors(val name: String? = null, val address: String? = null, val latitude: String? = null, val longitude: String? = null, val note: String? = null) {
    val ok get() = name == null && address == null && latitude == null && longitude == null && note == null
}

class PlacesViewModel(private val repo: PlacesRepository) : ViewModel() {
    private val local = MutableStateFlow(PlacesUiState())

    val state: StateFlow<PlacesUiState> =
        combine(repo.observePlaces(), local) { places, s ->
            val home = places.firstOrNull { it.kind == PlaceKind.HOME && it.latitude != null && it.longitude != null }
            val order = PlaceKind.all
            s.copy(
                loading = false,
                rows = places.sortedWith(compareBy<SavedPlace> { order.indexOf(it.kind).let { i -> if (i < 0) order.size else i } }.thenBy { it.name.lowercase() })
                    .map { p ->
                        val lat = p.latitude
                        val lng = p.longitude
                        val distance = if (home != null && p.id != home.id && lat != null && lng != null) {
                            Geo.formatDistance(Geo.haversineKm(LatLng(home.latitude!!, home.longitude!!), LatLng(lat, lng))) + " from ${home.name}"
                        } else null
                        PlaceRow(p, distance)
                    },
            )
        }.stateInVm(viewModelScope, PlacesUiState())

    fun validate(name: String, address: String, latitude: String, longitude: String, note: String): PlaceFormErrors {
        val hasLat = latitude.isNotBlank()
        val hasLng = longitude.isNotBlank()
        return PlaceFormErrors(
            name = Validate.name(name, "Name", max = 80),
            address = Validate.maxLength(address.trim(), 300, "Address")
                ?: if (address.isBlank() && !hasLat && !hasLng) "Enter an address or coordinates, so the place can be opened in a maps app" else null,
            latitude = when {
                hasLat -> Geo.latitudeError(latitude)
                hasLng -> "Enter the latitude too, or clear the longitude"
                else -> null
            },
            longitude = when {
                hasLng -> Geo.longitudeError(longitude)
                hasLat -> "Enter the longitude too, or clear the latitude"
                else -> null
            },
            note = Validate.maxLength(note.trim(), 1000, "Note"),
        )
    }

    /** Returns the validation result; saves only when valid. */
    fun save(existing: SavedPlace?, name: String, address: String, latitude: String, longitude: String, kind: String, note: String): PlaceFormErrors {
        val errors = validate(name, address, latitude, longitude, note)
        if (!errors.ok) return errors
        val place = (existing ?: SavedPlace(name = name.trim())).copy(
            name = name.trim(), address = address.trim(),
            latitude = Geo.parseNumber(latitude).takeIf { latitude.isNotBlank() },
            longitude = Geo.parseNumber(longitude).takeIf { longitude.isNotBlank() },
            kind = if (kind in PlaceKind.all) kind else PlaceKind.OTHER, note = note.trim(),
        )
        viewModelScope.launch { repo.save(place) }
        return errors
    }

    fun delete(id: String) = viewModelScope.launch { repo.delete(id) }

    fun rememberSearch(query: String) = local.update { it.copy(recent = RecentSearches.add(it.recent, query)) }
    fun clearRecent() = local.update { it.copy(recent = emptyList()) }

    fun hasLocationPermission() = repo.hasLocationPermission()

    /** Call after location permission was granted. The fix is offered in a form; nothing is saved yet. */
    fun locate() {
        if (local.value.locating) return
        local.update { it.copy(locating = true, locationNote = null, found = null) }
        viewModelScope.launch {
            // A location service that misbehaves counts as "not found"; "locating" must always end.
            val fix = safelyOrNull { repo.currentLocation() }
            local.update {
                if (fix == null) it.copy(locating = false, locationNote = "Your location could not be found. Turn on location and try again, or enter the place by hand.")
                else it.copy(
                    locating = false,
                    found = FoundSpot(fix.latitude, fix.longitude, repo.approximateOnly(), if (fix.hasAccuracy()) fix.accuracy.toInt() else null),
                )
            }
        }
    }

    fun locationDenied() = local.update {
        it.copy(locationNote = "Location was not allowed, so the current position cannot be saved. You can still add places by address or coordinates.")
    }

    fun foundHandled() = local.update { it.copy(found = null) }
    fun noteShown() = local.update { it.copy(locationNote = null) }
}
