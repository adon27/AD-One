package com.adone.app.feature.safety.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** One-shot location lookup with the platform LocationManager (no Google Play Services). */
class SafetyLocator(private val context: Context) {
    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasPermission(): Boolean =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    /**
     * A fresh fix if one arrives within [timeoutMs], otherwise the most recent last-known location,
     * otherwise null (no permission, location off, or nothing known). Never throws.
     */
    @SuppressLint("MissingPermission")
    suspend fun locate(timeoutMs: Long = 8_000): Location? = withContext(Dispatchers.Main) {
        if (!hasPermission()) return@withContext null
        val lm = context.getSystemService(LocationManager::class.java) ?: return@withContext null
        val candidates = buildList {
            if (granted(Manifest.permission.ACCESS_FINE_LOCATION)) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        val enabled = candidates.filter {
            try {
                lm.allProviders.contains(it) && lm.isProviderEnabled(it)
            } catch (e: Exception) {
                false
            }
        }
        val fresh = if (enabled.isEmpty()) null else withTimeoutOrNull(timeoutMs) { current(lm, enabled) }
        fresh ?: (candidates + LocationManager.PASSIVE_PROVIDER).mapNotNull {
            try {
                lm.getLastKnownLocation(it)
            } catch (e: Exception) {
                null
            }
        }.maxByOrNull { it.time }
    }

    /** Asks every provider at once and returns the first fix; null when all of them come back empty. */
    @SuppressLint("MissingPermission")
    private suspend fun current(lm: LocationManager, providers: List<String>): Location? =
        suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            var pending = providers.size
            cont.invokeOnCancellation { signal.cancel() }
            // All callbacks run on the main executor, so `pending` needs no synchronisation.
            fun done(location: Location?) {
                pending--
                if (!cont.isActive) return
                if (location != null) {
                    cont.resume(location)
                    signal.cancel()
                } else if (pending == 0) {
                    cont.resume(null)
                }
            }
            for (provider in providers) {
                try {
                    lm.getCurrentLocation(provider, signal, context.mainExecutor) { done(it) }
                } catch (e: Exception) {
                    done(null)
                }
            }
        }
}
