package com.adone.app.feature.weather.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

/** Icon families the UI knows how to draw. */
enum class WeatherIcon { CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, SHOWERS, THUNDER, UNKNOWN }

data class WeatherKind(val text: String, val icon: WeatherIcon)

/** WMO weather interpretation codes as used by Open-Meteo (unit tested). */
object WeatherCodes {
    fun describe(code: Int?): WeatherKind = when (code) {
        0 -> WeatherKind("Clear sky", WeatherIcon.CLEAR)
        1 -> WeatherKind("Mainly clear", WeatherIcon.CLEAR)
        2 -> WeatherKind("Partly cloudy", WeatherIcon.PARTLY_CLOUDY)
        3 -> WeatherKind("Overcast", WeatherIcon.CLOUDY)
        45 -> WeatherKind("Fog", WeatherIcon.FOG)
        48 -> WeatherKind("Freezing fog", WeatherIcon.FOG)
        51 -> WeatherKind("Light drizzle", WeatherIcon.DRIZZLE)
        53 -> WeatherKind("Drizzle", WeatherIcon.DRIZZLE)
        55 -> WeatherKind("Heavy drizzle", WeatherIcon.DRIZZLE)
        56, 57 -> WeatherKind("Freezing drizzle", WeatherIcon.DRIZZLE)
        61 -> WeatherKind("Light rain", WeatherIcon.RAIN)
        63 -> WeatherKind("Rain", WeatherIcon.RAIN)
        65 -> WeatherKind("Heavy rain", WeatherIcon.RAIN)
        66, 67 -> WeatherKind("Freezing rain", WeatherIcon.RAIN)
        71 -> WeatherKind("Light snow", WeatherIcon.SNOW)
        73 -> WeatherKind("Snow", WeatherIcon.SNOW)
        75 -> WeatherKind("Heavy snow", WeatherIcon.SNOW)
        77 -> WeatherKind("Snow grains", WeatherIcon.SNOW)
        80 -> WeatherKind("Light showers", WeatherIcon.SHOWERS)
        81 -> WeatherKind("Showers", WeatherIcon.SHOWERS)
        82 -> WeatherKind("Violent showers", WeatherIcon.SHOWERS)
        85, 86 -> WeatherKind("Snow showers", WeatherIcon.SNOW)
        95 -> WeatherKind("Thunderstorm", WeatherIcon.THUNDER)
        96, 99 -> WeatherKind("Thunderstorm with hail", WeatherIcon.THUNDER)
        else -> WeatherKind("Unknown conditions", WeatherIcon.UNKNOWN)
    }

    fun isWet(code: Int?): Boolean = when (describe(code).icon) {
        WeatherIcon.DRIZZLE, WeatherIcon.RAIN, WeatherIcon.SHOWERS, WeatherIcon.THUNDER, WeatherIcon.SNOW -> true
        else -> false
    }
}

data class GeoPlace(val name: String, val region: String, val latitude: Double, val longitude: Double)

/** Every measurement is nullable: the API may omit a field, and the UI shows a dash for it. */
data class CurrentWeather(
    /** Local time at the place, ISO "yyyy-MM-ddTHH:mm"; "" when missing. */
    val time: String,
    val temperatureC: Double?,
    val feelsLikeC: Double?,
    val humidityPercent: Int?,
    val windKmh: Double?,
    val precipitationMm: Double?,
    val code: Int?,
    val isDay: Boolean,
)

data class HourWeather(val time: String, val temperatureC: Double?, val rainChance: Int?, val code: Int?)

data class DayWeather(
    /** ISO date "yyyy-MM-dd" */
    val date: String,
    val minC: Double?,
    val maxC: Double?,
    val rainChance: Int?,
    val code: Int?,
    /** Local "HH:mm", or "" when missing */
    val sunrise: String,
    val sunset: String,
    val uvMax: Double?,
)

data class Forecast(
    val fetchedAt: Long,
    val timezone: String,
    val current: CurrentWeather,
    val hourly: List<HourWeather>,
    val daily: List<DayWeather>,
) {
    /** The next 24 hourly entries starting at the current local hour. */
    fun next24Hours(): List<HourWeather> {
        val from = current.time.take(13)   // "yyyy-MM-ddTHH"
        val start = if (from.length < 13) 0 else hourly.indexOfFirst { it.time.take(13) >= from }.let { if (it < 0) hourly.size else it }
        return hourly.drop(start).take(24)
    }
}

sealed interface Parsed<out T> {
    data class Ok<T>(val value: T) : Parsed<T>
    /** The response was an API error or could not be understood. [reason] is safe to show. */
    data class Failed(val reason: String) : Parsed<Nothing>
}

/** Open-Meteo request URLs. Only the search text or the coordinates leave the device. */
object WeatherUrls {
    const val GEOCODING_HOST = "geocoding-api.open-meteo.com"
    const val FORECAST_HOST = "api.open-meteo.com"

    fun geocoding(name: String): String =
        "https://$GEOCODING_HOST/v1/search?name=" + URLEncoder.encode(name.trim().take(80), "UTF-8") + "&count=8&language=en&format=json"

    /** Coordinates are rounded to two decimals (about 1 km): enough for a forecast, less precise than a street address. */
    fun forecast(latitude: Double, longitude: Double): String =
        "https://$FORECAST_HOST/v1/forecast?latitude=${coord(latitude)}&longitude=${coord(longitude)}" +
            "&current=temperature_2m,relative_humidity_2m,apparent_temperature,precipitation,weather_code,wind_speed_10m,is_day" +
            "&hourly=temperature_2m,precipitation_probability,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,uv_index_max" +
            "&timezone=auto&forecast_days=7"

    fun coord(value: Double): String = String.format(Locale.US, "%.2f", value)

    fun validCoordinates(latitude: Double, longitude: Double): Boolean =
        !latitude.isNaN() && !longitude.isNaN() && latitude in -90.0..90.0 && longitude in -180.0..180.0
}

/** Pure JSON parsing of Open-Meteo responses (unit tested with fixtures). */
object WeatherParser {
    private fun JSONObject.num(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key).takeIf { !it.isNaN() && !it.isInfinite() }

    private fun JSONObject.int(key: String): Int? = num(key)?.roundToInt()

    private fun JSONObject.text(key: String): String = if (!has(key) || isNull(key)) "" else optString(key, "")

    private fun JSONArray?.numAt(i: Int): Double? =
        if (this == null || i >= length() || isNull(i)) null else optDouble(i).takeIf { !it.isNaN() && !it.isInfinite() }

    private fun JSONArray?.textAt(i: Int): String = if (this == null || i >= length() || isNull(i)) "" else optString(i, "")

    private fun apiError(root: JSONObject): Parsed.Failed? =
        if (root.optBoolean("error", false)) Parsed.Failed(root.text("reason").take(200).ifBlank { "The weather service reported an error." }) else null

    // The answer comes from the network: nesting is checked before the recursive parser sees it, and any
    // failure (including StackOverflowError and OutOfMemoryError) reads as "unreadable answer".
    private fun root(json: String): JSONObject? = try {
        if (JsonGuard.tooDeep(json)) null else JSONObject(json)
    } catch (e: Throwable) {
        null
    }

    private const val UNREADABLE = "The weather service sent an unreadable answer."

    fun parseGeocoding(json: String): Parsed<List<GeoPlace>> = try {
        geocoding(json)
    } catch (e: Throwable) {
        Parsed.Failed(UNREADABLE)
    }

    fun parseForecast(json: String, fetchedAt: Long): Parsed<Forecast> = try {
        forecast(json, fetchedAt)
    } catch (e: Throwable) {
        Parsed.Failed(UNREADABLE)
    }

    private fun geocoding(json: String): Parsed<List<GeoPlace>> {
        val root = root(json) ?: return Parsed.Failed("The weather service sent an unreadable answer.")
        apiError(root)?.let { return it }
        val results = root.optJSONArray("results") ?: return Parsed.Ok(emptyList())
        val places = ArrayList<GeoPlace>()
        for (i in 0 until results.length()) {
            val o = results.optJSONObject(i) ?: continue
            val name = o.text("name").trim()
            val lat = o.num("latitude")
            val lon = o.num("longitude")
            if (name.isEmpty() || lat == null || lon == null || !WeatherUrls.validCoordinates(lat, lon)) continue
            val region = listOf(o.text("admin1").trim(), o.text("country").trim()).filter { it.isNotEmpty() && it != name }.distinct().joinToString(", ")
            places += GeoPlace(name.take(80), region.take(120), lat, lon)
        }
        return Parsed.Ok(places)
    }

    /** "2026-11-21T06:42" → "06:42". */
    private fun clock(iso: String): String = iso.substringAfter('T', "").take(5)

    private fun forecast(json: String, fetchedAt: Long): Parsed<Forecast> {
        val root = root(json) ?: return Parsed.Failed("The weather service sent an unreadable answer.")
        apiError(root)?.let { return it }
        val cur = root.optJSONObject("current") ?: return Parsed.Failed("The weather service sent no current conditions.")
        val current = CurrentWeather(
            time = cur.text("time"),
            temperatureC = cur.num("temperature_2m"),
            feelsLikeC = cur.num("apparent_temperature"),
            humidityPercent = cur.int("relative_humidity_2m")?.coerceIn(0, 100),
            windKmh = cur.num("wind_speed_10m"),
            precipitationMm = cur.num("precipitation"),
            code = cur.int("weather_code"),
            isDay = cur.int("is_day") != 0,
        )
        val hourly = ArrayList<HourWeather>()
        root.optJSONObject("hourly")?.let { h ->
            val times = h.optJSONArray("time")
            val temps = h.optJSONArray("temperature_2m")
            val rain = h.optJSONArray("precipitation_probability")
            val codes = h.optJSONArray("weather_code")
            for (i in 0 until (times?.length() ?: 0)) {
                val t = times.textAt(i)
                if (t.isEmpty()) continue
                hourly += HourWeather(t, temps.numAt(i), rain.numAt(i)?.roundToInt()?.coerceIn(0, 100), codes.numAt(i)?.roundToInt())
            }
        }
        val daily = ArrayList<DayWeather>()
        root.optJSONObject("daily")?.let { d ->
            val times = d.optJSONArray("time")
            val min = d.optJSONArray("temperature_2m_min")
            val max = d.optJSONArray("temperature_2m_max")
            val rain = d.optJSONArray("precipitation_probability_max")
            val codes = d.optJSONArray("weather_code")
            val rise = d.optJSONArray("sunrise")
            val set = d.optJSONArray("sunset")
            val uv = d.optJSONArray("uv_index_max")
            for (i in 0 until (times?.length() ?: 0)) {
                val t = times.textAt(i)
                if (t.isEmpty()) continue
                daily += DayWeather(
                    t, min.numAt(i), max.numAt(i), rain.numAt(i)?.roundToInt()?.coerceIn(0, 100), codes.numAt(i)?.roundToInt(),
                    clock(rise.textAt(i)), clock(set.textAt(i)), uv.numAt(i),
                )
            }
        }
        return Parsed.Ok(Forecast(fetchedAt, root.text("timezone"), current, hourly, daily))
    }
}

/** On-disk cache format: the raw API answer plus when it was fetched, so the same parser reads it back. */
object ForecastCache {
    fun wrap(body: String, fetchedAt: Long): String = JSONObject().put("fetchedAt", fetchedAt).put("body", body).toString()

    fun unwrap(text: String): Forecast? = try {
        val o = if (JsonGuard.tooDeep(text)) null else JSONObject(text)
        if (o == null) null else (WeatherParser.parseForecast(o.getString("body"), o.getLong("fetchedAt")) as? Parsed.Ok)?.value
    } catch (e: Throwable) { // a cache file that was cut off or tampered with is simply not used
        null
    }

    /** Cache key for a location: coordinates rounded like the request, so nearby lookups share an entry. */
    fun key(latitude: Double, longitude: Double): String =
        (WeatherUrls.coord(latitude) + "_" + WeatherUrls.coord(longitude)).replace('-', 'm').replace('.', 'p')
}

/** Units and display text (unit tested). */
object WeatherText {
    fun toFahrenheit(celsius: Double): Double = celsius * 9 / 5 + 32

    /** "23°" in the chosen unit; "–" when unknown. */
    fun temp(celsius: Double?, fahrenheit: Boolean): String =
        if (celsius == null) "–" else "${(if (fahrenheit) toFahrenheit(celsius) else celsius).roundToInt()}°"

    fun unitLabel(fahrenheit: Boolean): String = if (fahrenheit) "°F" else "°C"

    fun wind(kmh: Double?): String = if (kmh == null) "–" else "${kmh.roundToInt()} km/h"
    fun percent(value: Int?): String = if (value == null) "–" else "$value%"
    fun precipitation(mm: Double?): String = if (mm == null) "–" else String.format(Locale.US, "%.1f mm", mm)

    fun uvLabel(uv: Double?): String = when {
        uv == null -> "–"
        uv < 3 -> "${uv.roundToInt()} · Low"
        uv < 6 -> "${uv.roundToInt()} · Moderate"
        uv < 8 -> "${uv.roundToInt()} · High"
        uv < 11 -> "${uv.roundToInt()} · Very high"
        else -> "${uv.roundToInt()} · Extreme"
    }

    /** "06:00" → "6 AM" style hour label from an ISO local time. */
    fun hourLabel(isoTime: String): String {
        val hour = isoTime.substringAfter('T', "").take(2).toIntOrNull() ?: return ""
        return when {
            hour == 0 -> "12 AM"
            hour < 12 -> "$hour AM"
            hour == 12 -> "12 PM"
            else -> "${hour - 12} PM"
        }
    }

    /**
     * One plain sentence built by fixed rules from the forecast: what it is like now, whether rain is
     * likely in the next 12 hours, and one piece of advice (umbrella, sun protection, wind, heat, cold).
     */
    fun summary(f: Forecast, fahrenheit: Boolean): String {
        val parts = ArrayList<String>()
        val now = WeatherCodes.describe(f.current.code).text
        parts += if (f.current.temperatureC != null) "$now, ${temp(f.current.temperatureC, fahrenheit)}${unitLabel(fahrenheit).drop(1)} now" else now
        val today = f.daily.firstOrNull()
        if (today?.maxC != null && today.minC != null) {
            parts += "high ${temp(today.maxC, fahrenheit)}, low ${temp(today.minC, fahrenheit)}"
        }
        val soon = f.next24Hours().take(12)
        val wetHour = soon.firstOrNull { (it.rainChance ?: 0) >= 50 || WeatherCodes.isWet(it.code) }
        val maxChance = soon.maxOfOrNull { it.rainChance ?: 0 } ?: 0
        val advice = when {
            WeatherCodes.describe(f.current.code).icon == WeatherIcon.THUNDER -> "Thunderstorms around: stay indoors if you can."
            WeatherCodes.isWet(f.current.code) -> "It is wet out: take an umbrella."
            wetHour != null -> "Rain is likely around ${hourLabel(wetHour.time)}: take an umbrella."
            maxChance >= 30 -> "A small chance of rain later ($maxChance%)."
            (f.current.windKmh ?: 0.0) >= 40 -> "Strong wind: secure loose things."
            (today?.uvMax ?: 0.0) >= 8 && f.current.isDay -> "UV is very high: use sun protection."
            (f.current.feelsLikeC ?: f.current.temperatureC ?: 20.0) >= 35 -> "Very hot: drink water and avoid the midday sun."
            (f.current.feelsLikeC ?: f.current.temperatureC ?: 20.0) <= 5 -> "Cold: dress warmly."
            else -> "No rain expected in the next 12 hours."
        }
        return parts.joinToString(", ").replaceFirstChar { it.uppercase() } + ". " + advice
    }

    /** "Sat 21 Nov" from "2026-11-21"; the raw text when it cannot be read. */
    fun dayLabel(isoDate: String, todayIso: String): String = try {
        if (isoDate == todayIso) "Today"
        else java.time.LocalDate.parse(isoDate).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH))
    } catch (e: java.time.format.DateTimeParseException) {
        isoDate
    }

    /** "5 min ago", "3 h ago", "2 days ago". */
    fun age(fetchedAt: Long, now: Long): String {
        val minutes = ((now - fetchedAt).coerceAtLeast(0)) / 60_000
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 48 * 60 -> "${minutes / 60} h ago"
            else -> "${minutes / (24 * 60)} days ago"
        }
    }
}
