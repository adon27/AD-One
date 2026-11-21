package com.adone.app.feature.places.domain

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLng(val latitude: Double, val longitude: Double)

object PlaceKind {
    const val HOME = "Home"
    const val WORK = "Work"
    const val FAVOURITE = "Favourite"
    const val OTHER = "Other"
    val all = listOf(HOME, WORK, FAVOURITE, OTHER)
}

/** Coordinate parsing, validation, formatting and distance (unit tested). */
object Geo {
    fun validLatitude(v: Double): Boolean = !v.isNaN() && v in -90.0..90.0
    fun validLongitude(v: Double): Boolean = !v.isNaN() && v in -180.0..180.0
    fun valid(lat: Double, lng: Double): Boolean = validLatitude(lat) && validLongitude(lng)

    /** One decimal number from a form field; accepts a decimal comma. Null when it is not a plain number. */
    fun parseNumber(raw: String): Double? {
        val t = raw.trim().replace(',', '.')
        if (!Regex("""[+-]?\d{1,3}(\.\d{1,12})?""").matches(t)) return null
        return t.toDoubleOrNull()
    }

    fun latitudeError(raw: String): String? = when (val v = parseNumber(raw)) {
        null -> "Latitude must be a number, e.g. 12.9716"
        else -> if (validLatitude(v)) null else "Latitude must be between -90 and 90"
    }

    fun longitudeError(raw: String): String? = when (val v = parseNumber(raw)) {
        null -> "Longitude must be a number, e.g. 77.5946"
        else -> if (validLongitude(v)) null else "Longitude must be between -180 and 180"
    }

    /** Six decimals (about 10 cm), always with a dot, trailing zeros trimmed to at least one decimal. */
    fun number(v: Double): String {
        val s = String.format(Locale.US, "%.6f", v).trimEnd('0')
        return if (s.endsWith('.')) s + "0" else s
    }

    /** "12.9716,77.5946" for URIs. */
    fun pair(lat: Double, lng: Double): String = number(lat) + "," + number(lng)

    /** "12.97160, 77.59460" for people. */
    fun format(lat: Double, lng: Double): String = String.format(Locale.US, "%.5f, %.5f", lat, lng)

    private const val EARTH_KM = 6371.0088

    /** Great-circle distance in kilometres. */
    fun haversineKm(a: LatLng, b: LatLng): Double {
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLng = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.latitude)) * cos(Math.toRadians(b.latitude)) * sin(dLng / 2).pow(2)
        return 2 * EARTH_KM * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** "850 m", "3.2 km", "128 km". */
    fun formatDistance(km: Double): String = when {
        km < 1 -> "${(km * 1000).roundToInt()} m"
        km < 100 -> String.format(Locale.US, "%.1f km", km)
        else -> "${km.roundToInt()} km"
    }
}

/**
 * Finds coordinates in pasted text (unit tested): `geo:` URIs, map links with `?q=lat,lng`, `query=`, `ll=`,
 * `destination=`, `@lat,lng,zoom`, `!3dlat!4dlng`, and plain "lat, lng" pairs. Out-of-range values are rejected.
 * Short links (maps.app.goo.gl/…) carry no coordinates and cannot be read without the internet.
 */
object PlaceLinkParser {
    private const val NUM = """([+-]?\d{1,3}(?:\.\d+)?)"""
    private val GEO = Regex("""^geo:$NUM,$NUM""", RegexOption.IGNORE_CASE)
    private val PARAM = Regex("""[?&](?:q|query|ll|sll|daddr|saddr|destination|center|loc)=(?:loc:)?$NUM(?:,|%2C)\s*$NUM""", RegexOption.IGNORE_CASE)
    private val AT = Regex("""@$NUM,$NUM(?:,|$|/|\?)""")
    private val BANG = Regex("""!3d$NUM!4d$NUM""")
    private val PLAIN = Regex("""^\(?\s*$NUM\s*[,; ]\s*$NUM\s*\)?$""")

    private fun of(m: MatchResult?): LatLng? {
        m ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lng = m.groupValues[2].toDoubleOrNull() ?: return null
        return if (Geo.valid(lat, lng)) LatLng(lat, lng) else null
    }

    fun parse(text: String): LatLng? {
        val t = text.trim()
        if (t.isEmpty() || t.length > 2000) return null
        if (t.startsWith("geo:", ignoreCase = true)) {
            // "geo:0,0?q=lat,lng(label)" means "search for", so the query wins over the 0,0 placeholder.
            val q = of(PARAM.find(t))
            val head = of(GEO.find(t))
            return if (head != null && (head.latitude != 0.0 || head.longitude != 0.0)) head else q ?: head?.takeIf { !t.contains("?q=", ignoreCase = true) }
        }
        of(PLAIN.find(t))?.let { return it }
        if (!t.contains("://") && !t.startsWith("www.", ignoreCase = true)) return null
        // The pin (!3d…!4d…) is the place itself; "@" is only where the camera was.
        return of(BANG.find(t)) ?: of(PARAM.find(t)) ?: of(AT.find(t))
    }

    /** The label of a `geo:` URI ("…?q=lat,lng(Label)") or the text query of a link, when there is one. */
    fun label(text: String): String? {
        val t = text.trim()
        Regex("""\(([^()]{1,80})\)\s*$""").find(t)?.let { return MapUris.decode(it.groupValues[1]).trim().ifBlank { null } }
        Regex("""/place/([^/@?]{1,120})""").find(t)?.let { return MapUris.decode(it.groupValues[1]).replace('+', ' ').trim().ifBlank { null } }
        return null
    }
}

/** Builders for the URIs handed to a maps app (unit tested). Nothing here touches Android. */
object MapUris {
    const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"

    /** RFC 3986 percent-encoding (UTF-8); only unreserved characters stay as they are. Spaces become %20. */
    fun encode(text: String): String {
        val out = StringBuilder()
        for (b in text.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~') out.append(ch)
            else out.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
        }
        return out.toString()
    }

    fun decode(text: String): String = try {
        java.net.URLDecoder.decode(text.replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        text
    }

    private fun cleanLabel(label: String) = label.replace('(', '[').replace(')', ']').trim().take(80)

    /** What a place can be found by: coordinates when it has them, otherwise its address, otherwise nothing. */
    fun target(lat: Double?, lng: Double?, address: String): String? = when {
        lat != null && lng != null && Geo.valid(lat, lng) -> Geo.pair(lat, lng)
        address.isNotBlank() -> address.trim()
        else -> null
    }

    /** Turn-by-turn in Google Maps: "google.navigation:q=12.9716,77.5946" or "q=<encoded address>". */
    fun navigation(lat: Double?, lng: Double?, address: String): String? = when {
        lat != null && lng != null && Geo.valid(lat, lng) -> "google.navigation:q=" + Geo.pair(lat, lng)
        address.isNotBlank() -> "google.navigation:q=" + encode(address.trim())
        else -> null
    }

    /** Any maps app: "geo:lat,lng?q=lat,lng(Label)" for coordinates, "geo:0,0?q=<address>" for an address. */
    fun geo(lat: Double?, lng: Double?, address: String, label: String): String? = when {
        lat != null && lng != null && Geo.valid(lat, lng) -> {
            val pair = Geo.pair(lat, lng)
            val name = cleanLabel(label)
            "geo:$pair?q=$pair" + if (name.isEmpty()) "" else "(" + encode(name) + ")"
        }
        address.isNotBlank() -> geoSearch(address)
        else -> null
    }

    /** "geo:0,0?q=<query>": lets the maps app search for free text. */
    fun geoSearch(query: String): String = "geo:0,0?q=" + encode(query.trim())

    /** Link that opens in a browser or any maps app. */
    fun shareLink(lat: Double?, lng: Double?, address: String): String? =
        target(lat, lng, address)?.let { "https://www.google.com/maps/search/?api=1&query=" + encode(it) }

    /** Text for the share sheet: name, address, coordinates and the link. */
    fun shareText(name: String, lat: Double?, lng: Double?, address: String): String? {
        val link = shareLink(lat, lng, address) ?: return null
        return buildList {
            add(name.trim())
            if (address.isNotBlank()) add(address.trim())
            if (lat != null && lng != null && Geo.valid(lat, lng)) add(Geo.format(lat, lng))
            add(link)
        }.filter { it.isNotBlank() }.joinToString("\n")
    }
}

/** Recent free-text searches, newest first, no duplicates (case-insensitive), capped. Kept in memory only. */
object RecentSearches {
    const val MAX = 8
    fun add(current: List<String>, query: String): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return current
        return (listOf(q) + current.filterNot { it.equals(q, ignoreCase = true) }).take(MAX)
    }
}
