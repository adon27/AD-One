package com.adone.app.feature.places

import com.adone.app.feature.places.domain.Geo
import com.adone.app.feature.places.domain.LatLng
import com.adone.app.feature.places.domain.MapUris
import com.adone.app.feature.places.domain.PlaceLinkParser
import com.adone.app.feature.places.domain.RecentSearches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoTest {

    // ── Validation and formatting ──

    @Test fun rangeValidation() {
        assertTrue(Geo.valid(90.0, 180.0))
        assertTrue(Geo.valid(-90.0, -180.0))
        assertTrue(Geo.valid(0.0, 0.0))
        assertFalse(Geo.valid(90.0001, 0.0))
        assertFalse(Geo.valid(0.0, -180.0001))
        assertFalse(Geo.valid(Double.NaN, 0.0))
    }

    @Test fun numberParsing() {
        assertEquals(12.9716, Geo.parseNumber(" 12.9716 ")!!, 1e-12)
        assertEquals(-77.5, Geo.parseNumber("-77,5")!!, 1e-12)
        assertEquals(5.0, Geo.parseNumber("+5")!!, 1e-12)
        assertNull(Geo.parseNumber(""))
        assertNull(Geo.parseNumber("abc"))
        assertNull(Geo.parseNumber("12.3.4"))
        assertNull(Geo.parseNumber("1e3"))
        assertNull(Geo.parseNumber("1234.5"))
    }

    @Test fun fieldErrors() {
        assertNull(Geo.latitudeError("12.97"))
        assertNotNull(Geo.latitudeError("91"))
        assertNotNull(Geo.latitudeError("north"))
        assertNull(Geo.longitudeError("-180"))
        assertNotNull(Geo.longitudeError("180.5"))
        assertNotNull(Geo.longitudeError(""))
    }

    @Test fun formatting() {
        assertEquals("12.9716", Geo.number(12.9716))
        assertEquals("77.0", Geo.number(77.0))
        assertEquals("-0.123457", Geo.number(-0.1234567))
        assertEquals("12.9716,77.5946", Geo.pair(12.9716, 77.5946))
        assertEquals("12.97160, 77.59460", Geo.format(12.9716, 77.5946))
    }

    // ── Distance ──

    @Test fun haversine() {
        val bengaluru = LatLng(12.9716, 77.5946)
        val chennai = LatLng(13.0827, 80.2707)
        assertEquals(0.0, Geo.haversineKm(bengaluru, bengaluru), 1e-9)
        assertEquals(290.2, Geo.haversineKm(bengaluru, chennai), 1.0)
        assertEquals(Geo.haversineKm(bengaluru, chennai), Geo.haversineKm(chennai, bengaluru), 1e-9)
        // A quarter of the way round the planet, and the antipode.
        assertEquals(10_007.5, Geo.haversineKm(LatLng(0.0, 0.0), LatLng(0.0, 90.0)), 1.0)
        assertEquals(20_015.1, Geo.haversineKm(LatLng(0.0, 0.0), LatLng(0.0, 180.0)), 1.0)
    }

    @Test fun distanceFormatting() {
        assertEquals("0 m", Geo.formatDistance(0.0))
        assertEquals("850 m", Geo.formatDistance(0.85))
        assertEquals("3.2 km", Geo.formatDistance(3.24))
        assertEquals("128 km", Geo.formatDistance(128.4))
    }

    // ── Pasted links and coordinates ──

    private fun assertAt(lat: Double, lng: Double, text: String) {
        val p = PlaceLinkParser.parse(text)
        assertNotNull("expected coordinates in: $text", p)
        assertEquals(lat, p!!.latitude, 1e-9)
        assertEquals(lng, p.longitude, 1e-9)
    }

    @Test fun plainPairs() {
        assertAt(12.9716, 77.5946, "12.9716, 77.5946")
        assertAt(12.9716, 77.5946, "12.9716,77.5946")
        assertAt(-33.8688, 151.2093, "  -33.8688 151.2093 ")
        assertAt(12.5, -77.25, "(12.5; -77.25)")
        assertAt(0.0, 0.0, "0,0")
    }

    @Test fun geoUris() {
        assertAt(12.9716, 77.5946, "geo:12.9716,77.5946")
        assertAt(12.9716, 77.5946, "geo:12.9716,77.5946?z=15")
        assertAt(12.9716, 77.5946, "geo:0,0?q=12.9716,77.5946(Home)")
        assertAt(12.9716, 77.5946, "GEO:0,0?q=12.9716%2C77.5946")
        assertNull(PlaceLinkParser.parse("geo:0,0?q=MG+Road+Bengaluru"))
    }

    @Test fun mapLinks() {
        assertAt(12.9716, 77.5946, "https://maps.google.com/?q=12.9716,77.5946")
        assertAt(12.9716, 77.5946, "https://www.google.com/maps/search/?api=1&query=12.9716%2C77.5946")
        assertAt(12.9716, 77.5946, "https://www.google.com/maps/@12.9716,77.5946,15z")
        assertAt(48.8584, 2.2945, "https://www.google.com/maps/place/Eiffel+Tower/@48.8583701,2.2922926,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d48.8584!4d2.2945")
        assertAt(40.7128, -74.006, "https://maps.apple.com/?ll=40.7128,-74.0060&q=New%20York")
        assertAt(12.9716, 77.5946, "https://www.google.com/maps/dir/?api=1&destination=12.9716,77.5946")
        assertAt(12.9716, 77.5946, "https://maps.google.com/?q=loc:12.9716,77.5946")
    }

    @Test fun rejectsOutOfRangeAndNonsense() {
        assertNull(PlaceLinkParser.parse(""))
        assertNull(PlaceLinkParser.parse("hello world"))
        assertNull(PlaceLinkParser.parse("95.0, 10.0"))
        assertNull(PlaceLinkParser.parse("10.0, 181.0"))
        assertNull(PlaceLinkParser.parse("geo:91,10"))
        assertNull(PlaceLinkParser.parse("https://maps.google.com/?q=123.4,77.5"))
        assertNull(PlaceLinkParser.parse("https://maps.app.goo.gl/AbCdEf123"))
        assertNull(PlaceLinkParser.parse("12.9716"))
        assertNull(PlaceLinkParser.parse("call me at 12, 30 or later"))
        assertNull(PlaceLinkParser.parse("x".repeat(3000)))
    }

    @Test fun labels() {
        assertEquals("Home", PlaceLinkParser.label("geo:0,0?q=12.9716,77.5946(Home)"))
        assertEquals("My Office", PlaceLinkParser.label("geo:12.9,77.5?q=12.9,77.5(My%20Office)"))
        assertEquals("Eiffel Tower", PlaceLinkParser.label("https://www.google.com/maps/place/Eiffel+Tower/@48.85,2.29,17z"))
        assertNull(PlaceLinkParser.label("12.9716, 77.5946"))
    }

    // ── URI builders ──

    @Test fun percentEncoding() {
        assertEquals("MG%20Road%2C%20Bengaluru", MapUris.encode("MG Road, Bengaluru"))
        assertEquals("a%26b%3Dc%3Fd%23e%2Ff", MapUris.encode("a&b=c?d#e/f"))
        assertEquals("caf%C3%A9", MapUris.encode("café"))
        assertEquals("A-Z_a.z~09", MapUris.encode("A-Z_a.z~09"))
        assertEquals("100%25", MapUris.encode("100%"))
        assertEquals("MG Road, Bengaluru", MapUris.decode(MapUris.encode("MG Road, Bengaluru")))
        assertEquals("50% off", MapUris.decode("50% off"))     // malformed escape is returned as it was
    }

    @Test fun navigationUri() {
        assertEquals("google.navigation:q=12.9716,77.5946", MapUris.navigation(12.9716, 77.5946, "ignored when coordinates exist"))
        assertEquals("google.navigation:q=12%20MG%20Road%2C%20Bengaluru", MapUris.navigation(null, null, " 12 MG Road, Bengaluru "))
        assertNull(MapUris.navigation(null, null, "  "))
        // Out-of-range coordinates are never sent; the address is used instead.
        assertEquals("google.navigation:q=Somewhere", MapUris.navigation(99.0, 10.0, "Somewhere"))
    }

    @Test fun geoUri() {
        assertEquals("geo:12.9716,77.5946?q=12.9716,77.5946(Mum%20%26%20Dad)", MapUris.geo(12.9716, 77.5946, "", "Mum & Dad"))
        assertEquals("geo:12.9716,77.5946?q=12.9716,77.5946", MapUris.geo(12.9716, 77.5946, "", " "))
        assertEquals("geo:12.9716,77.5946?q=12.9716,77.5946(Cafe%20%5Bold%5D)", MapUris.geo(12.9716, 77.5946, "", "Cafe (old)"))
        assertEquals("geo:0,0?q=12%20MG%20Road", MapUris.geo(null, null, "12 MG Road", "Office"))
        assertEquals("geo:0,0?q=12%20MG%20Road", MapUris.geo(12.9, null, "12 MG Road", "Office"))
        assertNull(MapUris.geo(null, null, "", "Office"))
        assertEquals("geo:0,0?q=coffee%20near%20me", MapUris.geoSearch(" coffee near me "))
    }

    @Test fun shareLinkAndText() {
        assertEquals("https://www.google.com/maps/search/?api=1&query=12.9716%2C77.5946", MapUris.shareLink(12.9716, 77.5946, "x"))
        assertEquals("https://www.google.com/maps/search/?api=1&query=12%20MG%20Road", MapUris.shareLink(null, null, "12 MG Road"))
        assertNull(MapUris.shareLink(null, null, ""))
        assertEquals(
            "Home\n12 MG Road\n12.97160, 77.59460\nhttps://www.google.com/maps/search/?api=1&query=12.9716%2C77.5946",
            MapUris.shareText(" Home ", 12.9716, 77.5946, "12 MG Road"),
        )
        assertEquals("Office\n12 MG Road\nhttps://www.google.com/maps/search/?api=1&query=12%20MG%20Road", MapUris.shareText("Office", null, null, "12 MG Road"))
        assertNull(MapUris.shareText("Nowhere", null, null, ""))
    }

    @Test fun builtUrisParseBack() {
        val uri = MapUris.geo(-33.8688, 151.2093, "", "Sydney")!!
        val back = PlaceLinkParser.parse(uri)!!
        assertEquals(-33.8688, back.latitude, 1e-9)
        assertEquals(151.2093, back.longitude, 1e-9)
        assertEquals("Sydney", PlaceLinkParser.label(uri))
        assertNotNull(PlaceLinkParser.parse(MapUris.shareLink(-33.8688, 151.2093, "")!!))
    }

    // ── Recent searches ──

    @Test fun recentSearches() {
        var list = emptyList<String>()
        list = RecentSearches.add(list, " Airport ")
        list = RecentSearches.add(list, "Pharmacy")
        list = RecentSearches.add(list, "airport")
        assertEquals(listOf("airport", "Pharmacy"), list)
        assertEquals(list, RecentSearches.add(list, "   "))
        repeat(20) { list = RecentSearches.add(list, "q$it") }
        assertEquals(RecentSearches.MAX, list.size)
        assertEquals("q19", list.first())
    }
}
