package com.adone.app.feature.weather.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import com.adone.app.core.database.dao.WeatherLocationDao
import com.adone.app.core.database.entity.WeatherLocation
import com.adone.app.core.di.AppContainer
import com.adone.app.feature.weather.domain.Forecast
import com.adone.app.feature.weather.domain.ForecastCache
import com.adone.app.feature.weather.domain.GeoPlace
import com.adone.app.feature.weather.domain.Parsed
import com.adone.app.feature.weather.domain.WeatherParser
import com.adone.app.feature.weather.domain.WeatherUrls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume

/** Why a request failed, in terms the screen can explain. */
enum class WeatherError(val message: String) {
    OFFLINE("You are offline. Weather needs an internet connection."),
    TIMEOUT("The weather service took too long to answer. Try again."),
    NOT_FOUND("No place with that name was found. Check the spelling or try a nearby city."),
    RATE_LIMITED("Too many requests right now. Wait a minute and try again."),
    SERVICE("The weather service is not available right now. Try again later."),
}

sealed interface WeatherResult<out T> {
    data class Ok<T>(val value: T) : WeatherResult<T>
    data class Failed(val error: WeatherError, val detail: String? = null) : WeatherResult<Nothing>
}

/**
 * Minimal HTTPS GET for the two Open-Meteo hosts. HTTPS only, no redirects are followed, short timeouts,
 * a response size cap, and no identifying headers: the default Android User-Agent (which names the device
 * model and build) is replaced with a fixed string.
 */
internal object WeatherHttp {
    private const val MAX_BYTES = 512 * 1024
    private val HOSTS = setOf(WeatherUrls.GEOCODING_HOST, WeatherUrls.FORECAST_HOST)

    suspend fun get(url: String): WeatherResult<String> = withContext(Dispatchers.IO) {
        val parsed = try { URL(url) } catch (e: Exception) { return@withContext WeatherResult.Failed(WeatherError.SERVICE) }
        if (parsed.protocol != "https" || parsed.host !in HOSTS) return@withContext WeatherResult.Failed(WeatherError.SERVICE)
        var connection: HttpsURLConnection? = null
        try {
            connection = (parsed.openConnection() as HttpsURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 15_000
                useCaches = false
                setRequestProperty("User-Agent", "ADONE")
                setRequestProperty("Accept", "application/json")
            }
            val code = connection.responseCode
            when {
                code == 429 -> WeatherResult.Failed(WeatherError.RATE_LIMITED)
                code == 404 -> WeatherResult.Failed(WeatherError.NOT_FOUND)
                // A redirect is never followed: it could point at plain http or at another host.
                code in 300..399 -> WeatherResult.Failed(WeatherError.SERVICE)
                code == 400 -> {
                    // Open-Meteo explains bad requests in a small JSON body.
                    val body = connection.errorStream?.let { readCapped(it) }
                    val reason = body?.let { (WeatherParser.parseForecast(it, 0) as? Parsed.Failed)?.reason }
                    WeatherResult.Failed(WeatherError.SERVICE, reason)
                }
                code !in 200..299 -> WeatherResult.Failed(WeatherError.SERVICE)
                else -> {
                    val body = readCapped(connection.inputStream)
                    if (body == null) WeatherResult.Failed(WeatherError.SERVICE, "The answer was larger than expected.") else WeatherResult.Ok(body)
                }
            }
        } catch (e: SocketTimeoutException) {
            WeatherResult.Failed(WeatherError.TIMEOUT)
        } catch (e: javax.net.ssl.SSLException) {
            WeatherResult.Failed(WeatherError.SERVICE, "A secure connection could not be made.")
        } catch (e: IOException) {
            // UnknownHostException, ConnectException, "network unreachable": no usable connection.
            WeatherResult.Failed(WeatherError.OFFLINE)
        } catch (e: SecurityException) {
            WeatherResult.Failed(WeatherError.OFFLINE)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // What the network stack or an answer nobody expected can still raise (a malformed header, no memory
            // for the body): a failed request, shown like any other service problem.
            WeatherResult.Failed(WeatherError.SERVICE)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    /** Reads at most [MAX_BYTES]; null when the body is larger. */
    private fun readCapped(stream: java.io.InputStream): String? = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
        out.toString(Charsets.UTF_8.name())
    }
}

class WeatherRepository(
    private val dao: WeatherLocationDao,
    private val context: Context,
) {
    constructor(c: AppContainer) : this(c.db.weatherLocationDao(), c.appContext)

    private val prefs = context.getSharedPreferences("weather_prefs", Context.MODE_PRIVATE)
    private val cacheDir get() = File(context.filesDir, "weather_cache").apply { mkdirs() }

    // ── Saved locations ──

    fun observeLocations(): Flow<List<WeatherLocation>> = dao.observeAll()

    suspend fun saveLocation(location: WeatherLocation) {
        if (location.isDefault) dao.clearDefault(System.currentTimeMillis())
        dao.save(location)
    }

    suspend fun setDefault(id: String) {
        val location = dao.get(id) ?: return
        dao.clearDefault(System.currentTimeMillis())
        dao.save(location.copy(isDefault = true))
    }

    suspend fun deleteLocation(location: WeatherLocation) {
        dao.softDelete(location.id)
        withContext(Dispatchers.IO) { cacheFile(location.latitude, location.longitude).delete() }
        memory.remove(ForecastCache.key(location.latitude, location.longitude))
    }

    // ── Units ──

    var fahrenheit: Boolean
        get() = prefs.getBoolean("fahrenheit", false)
        set(value) { prefs.edit().putBoolean("fahrenheit", value).apply() }

    // ── Network ──

    suspend fun search(name: String): WeatherResult<List<GeoPlace>> =
        when (val response = WeatherHttp.get(WeatherUrls.geocoding(name))) {
            is WeatherResult.Failed -> response
            is WeatherResult.Ok -> when (val parsed = WeatherParser.parseGeocoding(response.value)) {
                is Parsed.Failed -> WeatherResult.Failed(WeatherError.SERVICE, parsed.reason)
                is Parsed.Ok -> if (parsed.value.isEmpty()) WeatherResult.Failed(WeatherError.NOT_FOUND) else WeatherResult.Ok(parsed.value)
            }
        }

    /** Fetches a fresh forecast and stores it in both caches. */
    suspend fun fetch(latitude: Double, longitude: Double): WeatherResult<Forecast> {
        if (!WeatherUrls.validCoordinates(latitude, longitude)) return WeatherResult.Failed(WeatherError.NOT_FOUND)
        return when (val response = WeatherHttp.get(WeatherUrls.forecast(latitude, longitude))) {
            is WeatherResult.Failed -> response
            is WeatherResult.Ok -> {
                val now = System.currentTimeMillis()
                when (val parsed = WeatherParser.parseForecast(response.value, now)) {
                    is Parsed.Failed -> WeatherResult.Failed(WeatherError.SERVICE, parsed.reason)
                    is Parsed.Ok -> {
                        memory[ForecastCache.key(latitude, longitude)] = parsed.value
                        withContext(Dispatchers.IO) {
                            runCatching { cacheFile(latitude, longitude).writeText(ForecastCache.wrap(response.value, now)) }
                            runCatching { trimCache() } // the cache is a convenience: failing to tidy it must not fail the forecast
                        }
                        WeatherResult.Ok(parsed.value)
                    }
                }
            }
        }
    }

    /** The last successful forecast for these coordinates: memory first, then the private cache file. */
    suspend fun cached(latitude: Double, longitude: Double): Forecast? {
        val key = ForecastCache.key(latitude, longitude)
        memory[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = cacheFile(latitude, longitude)
            if (!file.isFile || file.length() > 1024 * 1024) null
            else runCatching { ForecastCache.unwrap(file.readText()) }.getOrNull()
        }?.also { memory[key] = it }
    }

    private fun cacheFile(latitude: Double, longitude: Double) = File(cacheDir, ForecastCache.key(latitude, longitude) + ".json")

    /** Keeps only the 20 most recent cache files. */
    private fun trimCache() {
        cacheDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { it.delete() }
    }

    // ── Current location (optional) ──

    private fun granted(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun hasLocationPermission(): Boolean =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    /** A coarse fix is all a forecast needs. Null when permission is missing, location is off, or nothing is known. */
    @SuppressLint("MissingPermission")
    suspend fun currentLocation(timeoutMs: Long = 8_000): Location? = withContext(Dispatchers.Main) {
        if (!hasLocationPermission()) return@withContext null
        val lm = context.getSystemService(LocationManager::class.java) ?: return@withContext null
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter {
            (it != LocationManager.GPS_PROVIDER || granted(Manifest.permission.ACCESS_FINE_LOCATION)) &&
                runCatching { lm.allProviders.contains(it) && lm.isProviderEnabled(it) }.getOrDefault(false)
        }
        val fresh = if (providers.isEmpty()) null else withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Location?> { cont ->
                val signal = CancellationSignal()
                var pending = providers.size
                cont.invokeOnCancellation { signal.cancel() }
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

    private companion object {
        /** Process-wide, so reopening the screen shows the last data instantly. */
        val memory = ConcurrentHashMap<String, Forecast>()
    }
}
