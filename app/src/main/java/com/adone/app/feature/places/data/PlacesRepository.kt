package com.adone.app.feature.places.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.adone.app.core.database.dao.SavedPlaceDao
import com.adone.app.core.database.entity.SavedPlace
import com.adone.app.core.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class PlacesRepository(
    private val dao: SavedPlaceDao,
    private val context: Context,
) {
    constructor(c: AppContainer) : this(c.db.savedPlaceDao(), c.appContext)

    fun observePlaces(): Flow<List<SavedPlace>> = dao.observeAll()
    suspend fun save(place: SavedPlace) = dao.save(place)
    suspend fun delete(id: String) = dao.softDelete(id)

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasLocationPermission(): Boolean =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    /** True when only approximate location was granted, so a saved spot may be a few hundred metres off. */
    fun approximateOnly(): Boolean = hasLocationPermission() && !granted(Manifest.permission.ACCESS_FINE_LOCATION)

    /**
     * One-shot fix with the platform LocationManager (no Google Play Services): a fresh fix when one arrives
     * within [timeoutMs], otherwise the most recent known location, otherwise null. Never throws.
     */
    @SuppressLint("MissingPermission")
    suspend fun currentLocation(timeoutMs: Long = 10_000): Location? = withContext(Dispatchers.Main) {
        if (!hasLocationPermission()) return@withContext null
        val lm = context.getSystemService(LocationManager::class.java) ?: return@withContext null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            (it != LocationManager.GPS_PROVIDER || granted(Manifest.permission.ACCESS_FINE_LOCATION)) &&
                runCatching { lm.allProviders.contains(it) && lm.isProviderEnabled(it) }.getOrDefault(false)
        }
        val fresh = if (providers.isEmpty()) null else withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Location?> { cont ->
                val signal = CancellationSignal()
                var pending = providers.size
                cont.invokeOnCancellation { signal.cancel() }
                // Callbacks arrive on the main executor, so `pending` needs no synchronisation.
                fun done(location: Location?) {
                    pending--
                    if (!cont.isActive) return
                    if (location != null) { cont.resume(location); signal.cancel() } else if (pending == 0) cont.resume(null)
                }
                for (p in providers) {
                    try { lm.getCurrentLocation(p, signal, context.mainExecutor) { done(it) } } catch (e: Exception) { done(null) }
                }
            }
        }
        fresh ?: (providers + LocationManager.PASSIVE_PROVIDER).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }
}
