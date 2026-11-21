package com.adone.app.feature.weather

import com.adone.app.feature.weather.domain.Forecast
import com.adone.app.feature.weather.domain.ForecastCache
import com.adone.app.feature.weather.domain.Parsed
import com.adone.app.feature.weather.domain.WeatherCodes
import com.adone.app.feature.weather.domain.WeatherIcon
import com.adone.app.feature.weather.domain.WeatherParser
import com.adone.app.feature.weather.domain.WeatherText
import com.adone.app.feature.weather.domain.WeatherUrls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherDomainTest {

    private val geocodingJson = """
        {"results":[
          {"id":1277333,"name":"Bengaluru","latitude":12.97194,"longitude":77.59369,"country":"India","admin1":"Karnataka"},
          {"id":2,"name":"Springfield","latitude":39.80,"longitude":-89.64,"country":"United States"},
          {"id":3,"name":"","latitude":1.0,"longitude":1.0},
          {"id":4,"name":"Nowhere","latitude":123.0,"longitude":1.0},
          {"id":5,"name":"NoCoords"},
          {"id":6,"name":"Singapore","latitude":1.29,"longitude":103.85,"country":"Singapore","admin1":null}
        ],"generationtime_ms":0.6}
    """.trimIndent()

    private fun hours(): String {
        val times = (0 until 48).joinToString(",") { h -> "\"2026-11-${21 + h / 24}T${(h % 24).toString().padStart(2, '0')}:00\"" }
        val temps = (0 until 48).joinToString(",") { h -> (20 + h % 10).toString() }
        val rain = (0 until 48).joinToString(",") { h -> if (h == 18) "80" else if (h == 3) "null" else "10" }
        val codes = (0 until 48).joinToString(",") { h -> if (h == 18) "63" else "2" }
        return """{"time":[$times],"temperature_2m":[$temps],"precipitation_probability":[$rain],"weather_code":[$codes]}"""
    }

    private val forecastJson = """
        {"latitude":12.97,"longitude":77.59,"timezone":"Asia/Kolkata",
         "current":{"time":"2026-11-21T14:15","temperature_2m":26.4,"relative_humidity_2m":58,"apparent_temperature":27.9,
                    "precipitation":0.0,"weather_code":2,"wind_speed_10m":11.2,"is_day":1},
         "hourly":${hours()},
         "daily":{"time":["2026-11-21","2026-11-22"],"weather_code":[2,61],"temperature_2m_max":[28.1,25.0],
                  "temperature_2m_min":[18.6,null],"precipitation_probability_max":[80,45],
                  "sunrise":["2026-11-21T06:21","2026-11-22T06:22"],"sunset":["2026-11-21T17:50"],"uv_index_max":[8.4,3.2]}}
    """.trimIndent()

    private fun forecast(): Forecast = (WeatherParser.parseForecast(forecastJson, 1_000L) as Parsed.Ok).value

    // ── Codes ──

    @Test fun wmoCodesMapToTextAndIcon() {
        assertEquals("Clear sky", WeatherCodes.describe(0).text)
        assertEquals(WeatherIcon.CLEAR, WeatherCodes.describe(1).icon)
        assertEquals(WeatherIcon.PARTLY_CLOUDY, WeatherCodes.describe(2).icon)
        assertEquals(WeatherIcon.CLOUDY, WeatherCodes.describe(3).icon)
        assertEquals(WeatherIcon.FOG, WeatherCodes.describe(48).icon)
        assertEquals(WeatherIcon.DRIZZLE, WeatherCodes.describe(55).icon)
        assertEquals("Heavy rain", WeatherCodes.describe(65).text)
        assertEquals(WeatherIcon.SNOW, WeatherCodes.describe(75).icon)
        assertEquals(WeatherIcon.SNOW, WeatherCodes.describe(86).icon)
        assertEquals(WeatherIcon.SHOWERS, WeatherCodes.describe(81).icon)
        assertEquals(WeatherIcon.THUNDER, WeatherCodes.describe(99).icon)
    }

    @Test fun unknownAndMissingCodes() {
        assertEquals(WeatherIcon.UNKNOWN, WeatherCodes.describe(null).icon)
        assertEquals(WeatherIcon.UNKNOWN, WeatherCodes.describe(42).icon)
        assertEquals(WeatherIcon.UNKNOWN, WeatherCodes.describe(-1).icon)
        assertFalse(WeatherCodes.isWet(null))
        assertFalse(WeatherCodes.isWet(3))
        assertTrue(WeatherCodes.isWet(61))
        assertTrue(WeatherCodes.isWet(95))
    }

    // ── URLs ──

    @Test fun geocodingUrlEncodesTheNameAndNothingElse() {
        assertEquals(
            "https://geocoding-api.open-meteo.com/v1/search?name=New+Delhi+%26+x%3D1&count=8&language=en&format=json",
            WeatherUrls.geocoding("  New Delhi & x=1 "),
        )
        assertTrue(WeatherUrls.geocoding("München").contains("name=M%C3%BCnchen&"))
    }

    @Test fun forecastUrlRoundsCoordinates() {
        val url = WeatherUrls.forecast(12.971599, -77.594563)
        assertTrue(url.startsWith("https://api.open-meteo.com/v1/forecast?latitude=12.97&longitude=-77.59&current="))
        assertTrue(url.contains("&timezone=auto"))
        assertTrue(url.contains("&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,uv_index_max"))
        assertFalse(url.contains(" "))
    }

    @Test fun coordinateValidation() {
        assertTrue(WeatherUrls.validCoordinates(90.0, -180.0))
        assertFalse(WeatherUrls.validCoordinates(90.1, 0.0))
        assertFalse(WeatherUrls.validCoordinates(0.0, 180.5))
        assertFalse(WeatherUrls.validCoordinates(Double.NaN, 0.0))
    }

    // ── Geocoding parser ──

    @Test fun geocodingKeepsOnlyUsableResults() {
        val places = (WeatherParser.parseGeocoding(geocodingJson) as Parsed.Ok).value
        assertEquals(listOf("Bengaluru", "Springfield", "Singapore"), places.map { it.name })
        assertEquals("Karnataka, India", places[0].region)
        assertEquals("United States", places[1].region)
        assertEquals("", places[2].region)      // country equal to the name is not repeated, null admin1 is skipped
        assertEquals(12.97194, places[0].latitude, 1e-9)
    }

    @Test fun geocodingWithoutResultsIsEmpty() {
        assertEquals(emptyList<Any>(), (WeatherParser.parseGeocoding("""{"generationtime_ms":0.3}""") as Parsed.Ok).value)
        assertEquals(emptyList<Any>(), (WeatherParser.parseGeocoding("""{"results":[]}""") as Parsed.Ok).value)
    }

    @Test fun apiErrorsAndGarbageAreReported() {
        val error = WeatherParser.parseGeocoding("""{"error":true,"reason":"Parameter count must be between 1 and 100."}""")
        assertEquals("Parameter count must be between 1 and 100.", (error as Parsed.Failed).reason)
        assertTrue(WeatherParser.parseGeocoding("<html>busy</html>") is Parsed.Failed)
        assertTrue(WeatherParser.parseGeocoding("") is Parsed.Failed)
        assertTrue(WeatherParser.parseForecast("not json", 0) is Parsed.Failed)
        assertTrue(WeatherParser.parseForecast("""{"error":true}""", 0) is Parsed.Failed)
        assertTrue(WeatherParser.parseForecast("""{"latitude":1}""", 0) is Parsed.Failed)   // no current block
    }

    // ── Forecast parser ──

    @Test fun forecastCurrentConditions() {
        val f = forecast()
        assertEquals(1_000L, f.fetchedAt)
        assertEquals("Asia/Kolkata", f.timezone)
        assertEquals(26.4, f.current.temperatureC!!, 1e-9)
        assertEquals(27.9, f.current.feelsLikeC!!, 1e-9)
        assertEquals(58, f.current.humidityPercent)
        assertEquals(11.2, f.current.windKmh!!, 1e-9)
        assertEquals(0.0, f.current.precipitationMm!!, 1e-9)
        assertEquals(2, f.current.code)
        assertTrue(f.current.isDay)
    }

    @Test fun forecastHourlyAndDaily() {
        val f = forecast()
        assertEquals(48, f.hourly.size)
        assertNull(f.hourly[3].rainChance)
        assertEquals(80, f.hourly[18].rainChance)
        assertEquals(2, f.daily.size)
        assertEquals("06:21", f.daily[0].sunrise)
        assertEquals("17:50", f.daily[0].sunset)
        assertEquals("", f.daily[1].sunset)          // shorter array than the dates
        assertNull(f.daily[1].minC)                  // explicit null
        assertEquals(8.4, f.daily[0].uvMax!!, 1e-9)
    }

    @Test fun next24HoursStartAtTheCurrentHour() {
        val next = forecast().next24Hours()
        assertEquals(24, next.size)
        assertEquals("2026-11-21T14:00", next.first().time)
        assertEquals("2026-11-22T13:00", next.last().time)
    }

    @Test fun missingFieldsBecomeNulls() {
        val f = (WeatherParser.parseForecast("""{"current":{"temperature_2m":null,"weather_code":"x"}}""", 5) as Parsed.Ok).value
        assertNull(f.current.temperatureC)
        assertNull(f.current.humidityPercent)
        assertNull(f.current.code)
        assertEquals("", f.current.time)
        assertTrue(f.hourly.isEmpty())
        assertTrue(f.daily.isEmpty())
        assertTrue(f.next24Hours().isEmpty())
        assertEquals("–", WeatherText.temp(f.current.temperatureC, false))
        // The summary still reads sensibly with nothing known.
        assertTrue(WeatherText.summary(f, false).startsWith("Unknown conditions."))
    }

    // ── Cache ──

    @Test fun cacheRoundTrip() {
        val restored = ForecastCache.unwrap(ForecastCache.wrap(forecastJson, 77L))
        assertNotNull(restored)
        assertEquals(forecast().copy(fetchedAt = 77L), restored)
        assertNull(ForecastCache.unwrap("garbage"))
        assertNull(ForecastCache.unwrap("""{"fetchedAt":1}"""))
    }

    @Test fun cacheKeysAreFileSafeAndShared() {
        assertEquals("12p97_m77p59", ForecastCache.key(12.971, -77.594))
        assertEquals(ForecastCache.key(12.971, 77.594), ForecastCache.key(12.9712, 77.5941))
    }

    // ── Text ──

    @Test fun temperaturesAndUnits() {
        assertEquals("26°", WeatherText.temp(26.4, false))
        assertEquals("80°", WeatherText.temp(26.4, true))
        assertEquals("-4°", WeatherText.temp(-20.0, true))
        assertEquals(32.0, WeatherText.toFahrenheit(0.0), 1e-9)
        assertEquals("°F", WeatherText.unitLabel(true))
        assertEquals("11 km/h", WeatherText.wind(11.2))
        assertEquals("–", WeatherText.wind(null))
        assertEquals("58%", WeatherText.percent(58))
        assertEquals("0.4 mm", WeatherText.precipitation(0.42))
    }

    @Test fun uvLabels() {
        assertEquals("–", WeatherText.uvLabel(null))
        assertEquals("2 · Low", WeatherText.uvLabel(2.4))
        assertEquals("5 · Moderate", WeatherText.uvLabel(5.0))
        assertEquals("7 · High", WeatherText.uvLabel(7.0))
        assertEquals("8 · Very high", WeatherText.uvLabel(8.4))
        assertEquals("12 · Extreme", WeatherText.uvLabel(12.0))
    }

    @Test fun hourAndDayLabels() {
        assertEquals("12 AM", WeatherText.hourLabel("2026-11-21T00:00"))
        assertEquals("9 AM", WeatherText.hourLabel("2026-11-21T09:00"))
        assertEquals("12 PM", WeatherText.hourLabel("2026-11-21T12:00"))
        assertEquals("6 PM", WeatherText.hourLabel("2026-11-21T18:00"))
        assertEquals("", WeatherText.hourLabel("bad"))
        assertEquals("Today", WeatherText.dayLabel("2026-11-21", "2026-11-21"))
        assertEquals("Sun 22 Nov", WeatherText.dayLabel("2026-11-22", "2026-11-21"))
        assertEquals("soon", WeatherText.dayLabel("soon", "2026-11-21"))
    }

    @Test fun summaryMentionsRainLaterToday() {
        // Rain (80 %, code 63) is forecast for 18:00, four hours after "now".
        assertEquals("Partly cloudy, 26°C now, high 28°, low 19°. Rain is likely around 6 PM: take an umbrella.", WeatherText.summary(forecast(), false))
        assertTrue(WeatherText.summary(forecast(), true).startsWith("Partly cloudy, 80°F now"))
    }

    @Test fun summaryRules() {
        val base = forecast()
        val dry = base.copy(hourly = base.hourly.map { it.copy(rainChance = 0, code = 0) })
        assertTrue(WeatherText.summary(dry, false).endsWith("UV is very high: use sun protection."))
        val mild = dry.copy(daily = dry.daily.map { it.copy(uvMax = 2.0) })
        assertTrue(WeatherText.summary(mild, false).endsWith("No rain expected in the next 12 hours."))
        assertTrue(WeatherText.summary(mild.copy(current = mild.current.copy(windKmh = 55.0)), false).endsWith("Strong wind: secure loose things."))
        assertTrue(WeatherText.summary(mild.copy(current = mild.current.copy(feelsLikeC = 2.0)), false).endsWith("Cold: dress warmly."))
        assertTrue(WeatherText.summary(mild.copy(current = mild.current.copy(feelsLikeC = 39.0)), false).contains("Very hot"))
        assertTrue(WeatherText.summary(mild.copy(current = mild.current.copy(code = 95)), false).contains("Thunderstorms"))
        assertTrue(WeatherText.summary(mild.copy(current = mild.current.copy(code = 61)), false).endsWith("It is wet out: take an umbrella."))
        val maybe = mild.copy(hourly = mild.hourly.map { it.copy(rainChance = 35) })
        assertTrue(WeatherText.summary(maybe, false).endsWith("A small chance of rain later (35%)."))
    }

    @Test fun ageOfCachedData() {
        assertEquals("just now", WeatherText.age(1_000, 30_000))
        assertEquals("just now", WeatherText.age(50_000, 1_000))      // clock moved backwards
        assertEquals("5 min ago", WeatherText.age(0, 5 * 60_000L))
        assertEquals("3 h ago", WeatherText.age(0, 3 * 3_600_000L + 5))
        assertEquals("2 days ago", WeatherText.age(0, 2 * 86_400_000L))
    }
}
