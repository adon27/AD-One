package com.adone.app.feature.weather

import com.adone.app.feature.weather.domain.CurrentWeather
import com.adone.app.feature.weather.domain.Forecast
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherHubTest {
    private val now = 1_800_000_000_000L
    private val hour = 60L * 60 * 1000

    private fun forecast(fetchedAt: Long) = Forecast(
        fetchedAt = fetchedAt, timezone = "Asia/Kolkata",
        current = CurrentWeather(time = "", temperatureC = 29.0, feelsLikeC = 31.0, humidityPercent = 80, windKmh = 10.0, precipitationMm = 0.4, code = 61, isDay = true),
        hourly = emptyList(), daily = emptyList(),
    )

    @Test fun aRecentForecastBecomesOneLineForThePlace() {
        val line = WeatherHub.line("Kochi", forecast(now - hour), fahrenheit = false, now = now)
        assertNotNull(line)
        assertTrue(line!!.startsWith("Kochi: Light rain, 29°C now"))
        assertFalse(line.contains("updated"))
        assertFalse(line.contains("\n"))
    }

    @Test fun anOlderForecastSaysHowOldItIs() {
        val line = WeatherHub.line("Kochi", forecast(now - 5 * hour), fahrenheit = false, now = now)
        assertTrue(line!!.endsWith("(updated 5 h ago)"))
    }

    @Test fun aForecastThatIsTooOldOrFromTheFutureIsNotUsed() {
        assertNull(WeatherHub.line("Kochi", forecast(now - 40 * hour), fahrenheit = false, now = now))
        assertNull(WeatherHub.line("Kochi", forecast(now + 10 * hour), fahrenheit = false, now = now))
    }

    @Test fun aMissingPlaceNameAndMissingReadingsStillGiveALine() {
        val bare = Forecast(now, "", CurrentWeather("", null, null, null, null, null, null, true), emptyList(), emptyList())
        val line = WeatherHub.line("  ", bare, fahrenheit = true, now = now)
        assertNotNull(line)
        assertFalse(line!!.startsWith(":"))
        assertTrue(WeatherHub.line("x".repeat(500), bare, fahrenheit = false, now = now)!!.length < 300)
    }
}
