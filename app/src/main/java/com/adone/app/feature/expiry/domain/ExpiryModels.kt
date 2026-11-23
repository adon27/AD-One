package com.adone.app.feature.expiry.domain

import com.adone.app.core.hub.HubItem
import com.adone.app.core.util.JsonSafe
import com.adone.app.core.util.Validate
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

object ExpiryKind {
    const val OTHER = "Other"
    val all = listOf("Insurance", "Driving licence", "Passport", "PUC certificate", "Warranty", "Membership", "Domain", OTHER)
}

/** Something of the user's own with an expiry or renewal date. Dates are epoch days. */
data class ExpiryItem(
    val id: String,
    val title: String,
    val kind: String = ExpiryKind.OTHER,
    val date: Long,
    val reference: String = "",
    val notes: String = "",
    /** Days before the date to remind; -1 = no reminder. */
    val remindDays: Int = 30,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class ExpiryData(val items: List<ExpiryItem> = emptyList())

enum class ExpiryGroup(val label: String) {
    EXPIRED("Expired"), WITHIN_30("Within 30 days"), WITHIN_90("Within 90 days"), LATER("Later")
}

/** A vehicle document as this feature needs it (read from the `vehicle_docs` table). */
data class VehicleDocRef(val id: String, val vehicleName: String, val kind: String, val number: String, val expiryDate: Long)

/**
 * One line of the combined list. [ownId] is set for the feature's own entries (which can be edited);
 * the others are read-only and open [route] when tapped.
 */
data class ExpiryRow(
    val key: String,
    val title: String,
    val detail: String,
    val date: Long,
    val from: String,
    val route: String? = null,
    val ownId: String? = null,
)

object ExpiryRules {
    const val MAX_ITEMS = 500
    const val MAX_TITLE = 80
    const val MAX_REFERENCE = 60
    const val MAX_NOTES = 500
    const val MAX_REMIND_DAYS = 365
    /** Rows taken from the rest of the app, at most. */
    const val MAX_OUTSIDE_ROWS = 500

    /** The name this feature registers with the hub; its own hub items are left out of the combined list. */
    const val OWN_SOURCE = "expiry"
    /** Vehicle documents are read from their table, so the same documents arriving through the hub are left out. */
    const val VEHICLE_SOURCE = "vehicle"

    /** A date before today has expired; today itself still counts as "within 30 days". */
    fun group(date: Long, today: Long): ExpiryGroup = when {
        date < today -> ExpiryGroup.EXPIRED
        date <= today + 30 -> ExpiryGroup.WITHIN_30
        date <= today + 90 -> ExpiryGroup.WITHIN_90
        else -> ExpiryGroup.LATER
    }

    /** Every group that has rows, in the order of [ExpiryGroup], each sorted by date (soonest first). */
    fun grouped(rows: List<ExpiryRow>, today: Long): List<Pair<ExpiryGroup, List<ExpiryRow>>> {
        val by = rows.groupBy { group(it.date, today) }
        return ExpiryGroup.entries.mapNotNull { g ->
            by[g]?.sortedWith(compareBy<ExpiryRow> { it.date }.thenBy { it.title.lowercase() })?.let { g to it }
        }
    }

    fun daysText(date: Long, today: Long): String = when (val d = date - today) {
        0L -> "Expires today"
        1L -> "Expires tomorrow"
        -1L -> "Expired yesterday"
        else -> if (d > 0) "Expires in $d days" else "Expired ${-d} days ago"
    }

    fun sourceLabel(source: String): String = when (source) {
        VEHICLE_SOURCE -> "Vehicles"
        "webadmin" -> "Websites"
        "bills" -> "Bills"
        "wallet" -> "ID Wallet"
        else -> source.replaceFirstChar { it.uppercase() }.take(30)
    }

    fun ownRows(items: List<ExpiryItem>): List<ExpiryRow> = items.map { i ->
        ExpiryRow(
            key = "own:${i.id}", title = i.title,
            detail = listOf(i.kind, if (i.reference.isBlank()) "" else "No. ${i.reference}").filter { it.isNotEmpty() }.joinToString(" · "),
            date = i.date, from = "", ownId = i.id,
        )
    }

    fun vehicleRows(docs: List<VehicleDocRef>, route: String): List<ExpiryRow> = docs.map { d ->
        ExpiryRow(
            key = "vehicle:${d.id}", title = "${d.vehicleName.ifBlank { "Vehicle" }}: ${d.kind.ifBlank { "Document" }}".take(MAX_TITLE + 40),
            detail = if (d.number.isBlank()) "Vehicle document" else "No. ${d.number.take(MAX_REFERENCE)}",
            date = d.expiryDate, from = sourceLabel(VEHICLE_SOURCE), route = route,
        )
    }

    /** Expiry items other features published to the hub, without this feature's own and without vehicle documents. */
    fun hubRows(items: List<HubItem>, dayOf: (Long) -> Long): List<ExpiryRow> =
        items.filter { it.kind == HubItem.EXPIRY && it.source != OWN_SOURCE && it.source != VEHICLE_SOURCE }.map { h ->
            ExpiryRow(
                key = "hub:${h.source}:${h.id}", title = h.title.take(MAX_TITLE + 40), detail = h.detail.take(120),
                date = dayOf(h.dueAt), from = sourceLabel(h.source), route = h.route.ifBlank { null },
            )
        }

    /** The one list: own entries first, then the rest of the app's (bounded), without repeated keys. */
    fun merge(own: List<ExpiryItem>, vehicleDocs: List<VehicleDocRef>, vehicleRoute: String, hub: List<HubItem>, dayOf: (Long) -> Long): List<ExpiryRow> {
        val outside = (vehicleRows(vehicleDocs, vehicleRoute) + hubRows(hub, dayOf))
            .filter { JsonSafe.validDay(it.date) }.sortedBy { it.date }.take(MAX_OUTSIDE_ROWS)
        return (ownRows(own) + outside).distinctBy { it.key }
    }

    /** The same entry a year later (29 February becomes 28 February), for "renewed for a year". */
    fun renewed(item: ExpiryItem, today: Long, now: Long): ExpiryItem {
        // An entry that lapsed long ago is renewed from today, not from its old date.
        val from = LocalDate.ofEpochDay(maxOf(item.date, today))
        return item.copy(date = from.plusYears(1).toEpochDay().coerceAtMost(JsonSafe.MAX_DAY), updatedAt = now)
    }

    /** The day the reminder is due, or null when the entry has none. */
    fun reminderDay(item: ExpiryItem): Long? = if (item.remindDays < 0) null else item.date - item.remindDays

    fun upsert(data: ExpiryData, item: ExpiryItem): ExpiryData {
        val exists = data.items.any { it.id == item.id }
        if (!exists && data.items.size >= MAX_ITEMS) return data
        return ExpiryData(if (exists) data.items.map { if (it.id == item.id) item else it } else data.items + item)
    }

    fun delete(data: ExpiryData, id: String): ExpiryData =
        if (data.items.none { it.id == id }) data else ExpiryData(data.items.filter { it.id != id })

    /** Case-insensitive search over titles, kinds and notes. Reference numbers are not searched. */
    fun search(items: List<ExpiryItem>, query: String, limit: Int): List<ExpiryItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty() || limit <= 0) return emptyList()
        return items.filter { i -> listOf(i.title, i.kind, i.notes).any { it.lowercase().contains(q) } }.take(limit)
    }
}

/** The expiry file as JSON text. Decoding never throws and brings every value back into its allowed range. */
object ExpiryJson {
    const val VERSION = 1

    fun encode(data: ExpiryData): String {
        val items = JSONArray()
        data.items.take(ExpiryRules.MAX_ITEMS).forEach { i ->
            items.put(
                JSONObject().put("id", i.id).put("title", i.title).put("kind", i.kind).put("date", i.date)
                    .put("reference", i.reference).put("notes", i.notes).put("remindDays", i.remindDays)
                    .put("createdAt", i.createdAt).put("updatedAt", i.updatedAt)
            )
        }
        return JSONObject().put("v", VERSION).put("items", items).toString()
    }

    /** Null when the text is not an expiry file (or was written by a newer version of the app). */
    fun decode(text: String): ExpiryData? {
        val o = JsonSafe.obj(text) ?: return null
        if (o.optInt("v", 0) !in 1..VERSION) return null
        val out = ArrayList<ExpiryItem>()
        val seen = HashSet<String>()
        val a = o.optJSONArray("items")
        if (a != null) for (i in 0 until a.length()) {
            if (out.size >= ExpiryRules.MAX_ITEMS) break
            val item = a.optJSONObject(i)?.let { itemFrom(it) } ?: continue
            if (seen.add(item.id)) out.add(item)
        }
        return ExpiryData(out)
    }

    private fun itemFrom(o: JSONObject): ExpiryItem? {
        val id = JsonSafe.id(o.optString("id", "")) ?: return null
        val title = JsonSafe.line(o, "title", ExpiryRules.MAX_TITLE).ifEmpty { return null }
        return ExpiryItem(
            id = id, title = title,
            kind = o.optString("kind", ExpiryKind.OTHER).takeIf { it in ExpiryKind.all } ?: ExpiryKind.OTHER,
            date = JsonSafe.day(o, "date") ?: return null,
            reference = JsonSafe.line(o, "reference", ExpiryRules.MAX_REFERENCE),
            notes = JsonSafe.text(o, "notes", ExpiryRules.MAX_NOTES),
            remindDays = o.optInt("remindDays", 30).coerceIn(-1, ExpiryRules.MAX_REMIND_DAYS),
            createdAt = o.optLong("createdAt", 0).coerceAtLeast(0), updatedAt = o.optLong("updatedAt", 0).coerceAtLeast(0),
        )
    }
}

/** What the form holds, as typed. */
data class ExpiryInput(
    val title: String = "",
    val kind: String = ExpiryKind.all.first(),
    val date: Long? = null,
    val reference: String = "",
    val notes: String = "",
    val remind: Boolean = true,
    val remindDays: String = "30",
)

data class ExpiryFormErrors(val title: String? = null, val date: String? = null, val remindDays: String? = null, val general: String? = null) {
    val ok get() = title == null && date == null && remindDays == null && general == null
}

object ExpiryForm {
    fun validate(input: ExpiryInput): ExpiryFormErrors = ExpiryFormErrors(
        title = Validate.name(input.title, "Name", max = ExpiryRules.MAX_TITLE),
        date = when {
            input.date == null -> "Pick the expiry date"
            !JsonSafe.validDay(input.date) -> "Pick a date between 1970 and 2200"
            else -> null
        },
        remindDays = if (input.remind) Validate.optionalInt(input.remindDays, "Days", min = 0, max = ExpiryRules.MAX_REMIND_DAYS) else null,
    )

    /** The entry the form describes, or null when the input is not valid. */
    fun build(input: ExpiryInput, existing: ExpiryItem?, newId: String, now: Long): ExpiryItem? {
        if (!validate(input).ok) return null
        return ExpiryItem(
            id = existing?.id ?: newId,
            title = input.title.trim().replace('\n', ' ').take(ExpiryRules.MAX_TITLE),
            kind = input.kind.takeIf { it in ExpiryKind.all } ?: ExpiryKind.OTHER,
            date = input.date ?: return null,
            reference = input.reference.trim().take(ExpiryRules.MAX_REFERENCE),
            notes = input.notes.trim().take(ExpiryRules.MAX_NOTES),
            remindDays = if (!input.remind) -1 else input.remindDays.trim().toIntOrNull()?.coerceIn(0, ExpiryRules.MAX_REMIND_DAYS) ?: 0,
            createdAt = existing?.createdAt ?: now, updatedAt = now,
        )
    }

    fun inputOf(item: ExpiryItem): ExpiryInput = ExpiryInput(
        title = item.title, kind = item.kind, date = item.date, reference = item.reference, notes = item.notes,
        remind = item.remindDays >= 0, remindDays = item.remindDays.coerceAtLeast(0).toString(),
    )
}
