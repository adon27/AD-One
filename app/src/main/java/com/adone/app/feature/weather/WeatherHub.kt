package com.adone.app.feature.weather

import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.HubLine
import com.adone.app.core.hub.HubSource
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.weather.data.WeatherRepository
import com.adone.app.feature.weather.domain.Forecast
import com.adone.app.feature.weather.domain.WeatherText

/**
 * Weather for the morning briefing: one line for the default saved place (or the first saved one), built
 * from the forecast the Weather tool last downloaded. Nothing is fetched here; with no saved place or no
 * recent download there is simply no line.
 */
object WeatherHub : HubSource {
    override val name: String = Routes.WEATHER

    /** A forecast older than this says nothing reliable about today. */
    const val MAX_AGE_MS = 36L * 60 * 60 * 1000
    /** Older than this, the line says how old it is. */
    const val FRESH_MS = 3L * 60 * 60 * 1000
    private const val PRIORITY = 20

    override suspend fun today(c: AppContainer, now: Long): List<HubLine> {
        val place = safelyOrNull { c.db.weatherLocationDao().getAll().firstOrNull() } ?: return emptyList()
        val repo = safelyOrNull { WeatherRepository(c) } ?: return emptyList()
        val forecast = safelyOrNull { repo.cached(place.latitude, place.longitude) } ?: return emptyList()
        val fahrenheit = safelyOrNull { repo.fahrenheit } ?: false
        val text = safelyOrNull { line(place.name, forecast, fahrenheit, now) } ?: return emptyList()
        return listOf(HubLine(name, text, Routes.WEATHER, PRIORITY))
    }

    /** "Kochi: Light rain, 29°C now, high 31°, low 24°. Take an umbrella." Null when the forecast is too old to use. */
    fun line(place: String, forecast: Forecast, fahrenheit: Boolean, now: Long): String? {
        val age = now - forecast.fetchedAt
        if (age > MAX_AGE_MS || age < -FRESH_MS) return null
        val summary = WeatherText.summary(forecast, fahrenheit)
        val label = place.trim().take(40)
        val stale = if (age > FRESH_MS) " (updated ${WeatherText.age(forecast.fetchedAt, now)})" else ""
        return (if (label.isEmpty()) summary else "$label: $summary") + stale
    }
}
