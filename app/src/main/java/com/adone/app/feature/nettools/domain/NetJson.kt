package com.adone.app.feature.nettools.domain

import com.adone.app.core.util.JsonGuard
import org.json.JSONArray
import org.json.JSONObject

/** Result of reading something a server (or a file) sent. [Failed.reason] is fit to show. */
sealed interface NetParsed<out T> {
    data class Ok<T>(val value: T) : NetParsed<T>
    data class Failed(val reason: String) : NetParsed<Nothing>
}

/** Text of a field, "" when missing or null. Android's optString would turn a JSON null into the word "null". */
internal fun JSONObject.str(key: String, max: Int = 300): String =
    if (!has(key) || isNull(key)) "" else optString(key, "").take(max)

internal fun JSONObject.arr(key: String): JSONArray? = if (!has(key) || isNull(key)) null else optJSONArray(key)

internal fun JSONArray.objects(max: Int = 200): List<JSONObject> {
    val out = ArrayList<JSONObject>()
    for (i in 0 until minOf(length(), max)) optJSONObject(i)?.let { out.add(it) }
    return out
}

internal fun JSONArray.strings(max: Int = 200, maxLength: Int = 300): List<String> {
    val out = ArrayList<String>()
    for (i in 0 until minOf(length(), max)) {
        if (isNull(i)) continue
        val v = opt(i)
        if (v is String) out.add(v.take(maxLength))
    }
    return out
}

internal object NetJson {
    const val MAX_CHARS = 1_000_000

    /**
     * Parses a JSON object from outside. Null when it is too large, nested deeply enough to overflow the
     * parser's stack, or simply not JSON. Never throws.
     */
    fun obj(text: String): JSONObject? {
        if (text.length > MAX_CHARS || JsonGuard.tooDeep(text, 64)) return null
        return try { JSONObject(text) } catch (e: Throwable) { null }
    }
}

/** The small lists AD ONE keeps for the network tools: favourite hosts and hosts the user confirmed as their own. */
object HostList {
    const val MAX_FAVOURITES = 50
    const val MAX_AUTHORISED = 200

    fun encode(hosts: List<String>): String = JSONObject().put("v", 1).put("hosts", JSONArray(hosts)).toString()

    /** Only entries that are still valid hosts come back, so a tampered file cannot smuggle anything into a tool. */
    fun decode(text: String, max: Int): List<String> {
        val root = NetJson.obj(text) ?: return emptyList()
        val arr = root.arr("hosts") ?: return emptyList()
        return arr.strings(max * 2, HostRules.MAX_LENGTH).map { HostRules.normalise(it) }.filter { HostRules.kind(it) != null }.distinct().take(max)
    }

    /** Adds [host] when absent, removes it when present. Newest first. */
    fun toggle(list: List<String>, host: String, max: Int = MAX_FAVOURITES): List<String> =
        if (host in list) list - host else (listOf(host) + list).take(max)
}
