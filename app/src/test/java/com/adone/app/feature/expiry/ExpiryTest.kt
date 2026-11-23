package com.adone.app.feature.expiry

import com.adone.app.core.hub.HubItem
import com.adone.app.feature.expiry.domain.ExpiryData
import com.adone.app.feature.expiry.domain.ExpiryForm
import com.adone.app.feature.expiry.domain.ExpiryGroup
import com.adone.app.feature.expiry.domain.ExpiryInput
import com.adone.app.feature.expiry.domain.ExpiryItem
import com.adone.app.feature.expiry.domain.ExpiryJson
import com.adone.app.feature.expiry.domain.ExpiryKind
import com.adone.app.feature.expiry.domain.ExpiryRow
import com.adone.app.feature.expiry.domain.ExpiryRules
import com.adone.app.feature.expiry.domain.VehicleDocRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExpiryTest {
    private val today = LocalDate.of(2026, 11, 23).toEpochDay()
    private val dayMs = 86_400_000L
    private val dayOf: (Long) -> Long = { Math.floorDiv(it, dayMs) }

    private fun item(id: String, title: String = "Passport", date: Long = today + 10, remind: Int = 30, kind: String = "Passport") =
        ExpiryItem(id = id, title = title, kind = kind, date = date, remindDays = remind)

    private fun row(key: String, date: Long, title: String = key) = ExpiryRow(key = key, title = title, detail = "", date = date, from = "")

    private fun hub(source: String, id: String, kind: String = HubItem.EXPIRY, day: Long = today + 5, route: String = source) =
        HubItem(source = source, id = id, title = "$source $id", detail = "detail", dueAt = day * dayMs, route = route, kind = kind)

    // ── Grouping ──

    @Test fun groupBoundaries() {
        assertEquals(ExpiryGroup.EXPIRED, ExpiryRules.group(today - 1, today))
        assertEquals(ExpiryGroup.EXPIRED, ExpiryRules.group(today - 4000, today))
        assertEquals(ExpiryGroup.WITHIN_30, ExpiryRules.group(today, today))
        assertEquals(ExpiryGroup.WITHIN_30, ExpiryRules.group(today + 30, today))
        assertEquals(ExpiryGroup.WITHIN_90, ExpiryRules.group(today + 31, today))
        assertEquals(ExpiryGroup.WITHIN_90, ExpiryRules.group(today + 90, today))
        assertEquals(ExpiryGroup.LATER, ExpiryRules.group(today + 91, today))
    }

    @Test fun groupedKeepsTheOrderOfGroupsAndSortsByDate() {
        val grouped = ExpiryRules.grouped(
            listOf(row("later", today + 400), row("b", today + 20, "Beta"), row("gone", today - 3), row("a", today + 20, "alpha"), row("first", today + 1)),
            today,
        )
        assertEquals(listOf(ExpiryGroup.EXPIRED, ExpiryGroup.WITHIN_30, ExpiryGroup.LATER), grouped.map { it.first })
        assertEquals(listOf("first", "a", "b"), grouped[1].second.map { it.key })
        assertTrue(ExpiryRules.grouped(emptyList(), today).isEmpty())
    }

    @Test fun daysTextSaysHowFarTheDateIs() {
        assertEquals("Expires today", ExpiryRules.daysText(today, today))
        assertEquals("Expires tomorrow", ExpiryRules.daysText(today + 1, today))
        assertEquals("Expires in 45 days", ExpiryRules.daysText(today + 45, today))
        assertEquals("Expired yesterday", ExpiryRules.daysText(today - 1, today))
        assertEquals("Expired 12 days ago", ExpiryRules.daysText(today - 12, today))
    }

    // ── The combined list ──

    @Test fun mergeShowsOwnEntriesVehicleDocumentsAndOtherFeaturesOnce() {
        val rows = ExpiryRules.merge(
            own = listOf(item("o1").copy(reference = "Z123")),
            vehicleDocs = listOf(VehicleDocRef("d1", "Swift", "Insurance", "POL-9", today + 40), VehicleDocRef("d2", "", "", "", today + 2)),
            vehicleRoute = "vehicle",
            hub = listOf(
                hub("expiry", "o1"),                        // this feature's own entry coming back through the hub
                hub("vehicle", "d1"),                       // the same vehicle document through the hub
                hub("webadmin", "s1:ssl", route = "webadmin/site/s1"),
                hub("bills", "b1", kind = HubItem.BILL),    // not an expiry
                hub("wallet", "w1", route = ""),
            ),
            dayOf = dayOf,
        )
        assertEquals(listOf("own:o1", "vehicle:d2", "hub:webadmin:s1:ssl", "hub:wallet:w1", "vehicle:d1"), rows.map { it.key })
        val own = rows[0]
        assertEquals("o1", own.ownId)
        assertNull(own.route)
        assertEquals("Passport · No. Z123", own.detail)
        val doc = rows.last()
        assertEquals("Swift: Insurance", doc.title)
        assertEquals("No. POL-9", doc.detail)
        assertEquals("Vehicles", doc.from)
        assertEquals("vehicle", doc.route)
        assertNull(doc.ownId)
        assertEquals("Vehicle: Document", rows[1].title)
        val site = rows[2]
        assertEquals("Websites", site.from)
        assertEquals("webadmin/site/s1", site.route)
        assertEquals(today + 5, site.date)
        // A hub item without a route is shown but opens nothing.
        assertNull(rows[3].route)
    }

    @Test fun mergeLeavesOutDatesOutsideTheCalendarAndRepeatedKeys() {
        val rows = ExpiryRules.merge(
            own = emptyList(), vehicleDocs = listOf(VehicleDocRef("d1", "Swift", "PUC", "", Long.MAX_VALUE), VehicleDocRef("d2", "Swift", "PUC", "", -5)),
            vehicleRoute = "vehicle",
            hub = listOf(hub("webadmin", "x").copy(dueAt = -9 * dayMs), hub("webadmin", "y"), hub("webadmin", "y"), hub("webadmin", "z").copy(dueAt = Long.MAX_VALUE)),
            dayOf = dayOf,
        )
        assertEquals(listOf("hub:webadmin:y"), rows.map { it.key })
    }

    @Test fun rowsFromTheRestOfTheAppAreBounded() {
        val many = List(ExpiryRules.MAX_OUTSIDE_ROWS + 200) { hub("webadmin", "s$it", day = today + it) }
        val rows = ExpiryRules.merge(listOf(item("o1")), emptyList(), "vehicle", many, dayOf)
        assertEquals(ExpiryRules.MAX_OUTSIDE_ROWS + 1, rows.size)
        // The soonest ones are the ones kept.
        assertTrue(rows.any { it.key == "hub:webadmin:s0" })
        assertFalse(rows.any { it.key == "hub:webadmin:s${ExpiryRules.MAX_OUTSIDE_ROWS + 100}" })
    }

    // ── Renewing and reminders ──

    @Test fun renewedMovesOnByAYear() {
        val leap = LocalDate.of(2028, 2, 29).toEpochDay()
        assertEquals(LocalDate.of(2029, 2, 28).toEpochDay(), ExpiryRules.renewed(item("a", date = leap), today, 5).date)
        assertEquals(LocalDate.of(2027, 12, 3).toEpochDay(), ExpiryRules.renewed(item("a", date = today + 10), today, 5).date)
        // Something that lapsed long ago is renewed from today.
        val old = ExpiryRules.renewed(item("a", date = today - 900), today, 5)
        assertEquals(LocalDate.of(2027, 11, 23).toEpochDay(), old.date)
        assertEquals(5L, old.updatedAt)
    }

    @Test fun reminderDayIsBeforeTheDate() {
        assertEquals(today - 20, ExpiryRules.reminderDay(item("a", date = today + 10, remind = 30)))
        assertEquals(today + 10, ExpiryRules.reminderDay(item("a", date = today + 10, remind = 0)))
        assertNull(ExpiryRules.reminderDay(item("a", remind = -1)))
    }

    // ── List operations ──

    @Test fun theListIsBounded() {
        var data = ExpiryData()
        repeat(ExpiryRules.MAX_ITEMS) { data = ExpiryRules.upsert(data, item("i$it")) }
        assertSame(data, ExpiryRules.upsert(data, item("extra")))
        assertEquals("Renamed", ExpiryRules.upsert(data, item("i3", title = "Renamed")).items[3].title)
        assertEquals(ExpiryRules.MAX_ITEMS - 1, ExpiryRules.delete(data, "i0").items.size)
        assertSame(data, ExpiryRules.delete(data, "missing"))
    }

    @Test fun searchLooksAtTitlesKindsAndNotesButNotReferenceNumbers() {
        val items = listOf(
            item("a", title = "Car policy", kind = "Insurance").copy(reference = "SECRET42"),
            item("b", title = "Gym").copy(notes = "renew at the front desk"),
        )
        assertEquals(listOf("a"), ExpiryRules.search(items, "insur", 5).map { it.id })
        assertEquals(listOf("b"), ExpiryRules.search(items, "FRONT", 5).map { it.id })
        assertTrue(ExpiryRules.search(items, "secret42", 5).isEmpty())
        assertTrue(ExpiryRules.search(items, " ", 5).isEmpty())
    }

    // ── Form ──

    @Test fun formRejectsBadInput() {
        val e = ExpiryForm.validate(ExpiryInput(title = " ", date = null, remind = true, remindDays = "400"))
        assertNotNull(e.title); assertNotNull(e.date); assertNotNull(e.remindDays)
        assertFalse(e.ok)
        assertNotNull(ExpiryForm.validate(ExpiryInput(title = "x".repeat(81), date = 1)).title)
        assertNotNull(ExpiryForm.validate(ExpiryInput(title = "Passport", date = -1)).date)
        assertNotNull(ExpiryForm.validate(ExpiryInput(title = "Passport", date = Long.MAX_VALUE)).date)
        // With the reminder switched off the days field is not looked at.
        assertTrue(ExpiryForm.validate(ExpiryInput(title = "Passport", date = 1, remind = false, remindDays = "junk")).ok)
        assertNull(ExpiryForm.build(ExpiryInput(title = "", date = 1), null, "id", 0))
    }

    @Test fun formBuildsAnEntry() {
        val made = ExpiryForm.build(
            ExpiryInput(title = "  Health cover ", kind = "Insurance", date = today + 200, reference = " P-77 ", notes = " n ", remind = true, remindDays = "45"), null, "new", 8,
        )!!
        assertEquals(ExpiryItem("new", "Health cover", "Insurance", today + 200, "P-77", "n", 45, 8, 8), made)
        val edited = ExpiryForm.build(ExpiryForm.inputOf(made).copy(kind = "Not a kind", remind = false), made.copy(createdAt = 2), "ignored", 9)!!
        assertEquals("new", edited.id)
        assertEquals(ExpiryKind.OTHER, edited.kind)
        assertEquals(-1, edited.remindDays)
        assertEquals(2L, edited.createdAt)
        assertEquals(9L, edited.updatedAt)
        // An empty days field with the reminder on means "on the day".
        assertEquals(0, ExpiryForm.build(ExpiryInput(title = "A", date = 1, remind = true, remindDays = ""), null, "x", 0)!!.remindDays)
    }

    // ── File format ──

    @Test fun encodeThenDecodeGivesTheSameData() {
        val data = ExpiryData(
            listOf(
                ExpiryItem("a-1", "Passport", "Passport", today + 900, "Z1234567", "line 1\nline 2", 90, 1, 2),
                ExpiryItem("a-2", "Domain adone.example", "Domain", 0, "", "", -1, 0, 0),
            )
        )
        assertEquals(data, ExpiryJson.decode(ExpiryJson.encode(data)))
        assertEquals(ExpiryData(), ExpiryJson.decode(ExpiryJson.encode(ExpiryData())))
    }

    @Test fun decodeRejectsWhatIsNotAnExpiryFile() {
        assertNull(ExpiryJson.decode(""))
        assertNull(ExpiryJson.decode("\u0000\u0001\u0002"))
        assertNull(ExpiryJson.decode("[]"))
        assertNull(ExpiryJson.decode("{\"items\":[]}"))
        assertNull(ExpiryJson.decode("{\"v\":0,\"items\":[]}"))
        assertNull(ExpiryJson.decode("{\"v\":7,\"items\":[]}"))
        assertNull(ExpiryJson.decode("{\"v\":1,\"items\":" + "{\"a\":".repeat(5000)))
    }

    @Test fun decodeDropsBrokenRowsAndClampsValues() {
        val text = """
            {"v":1,"items":[
              {"id":"ok","title":"Licence","kind":"Spaceship permit","date":21000,"remindDays":5000,"reference":"${"r".repeat(300)}"},
              {"id":"quiet","title":"No reminder","date":21000,"remindDays":-40},
              {"id":"ok","title":"Duplicate","date":21000},
              {"id":"bad/id","title":"Bad id","date":21000},
              {"id":"notitle","date":21000},
              {"id":"nodate","title":"No date"},
              {"id":"far","title":"Too far","date":123456789},
              {"id":"text","title":"Date as text","date":"tomorrow"},
              [], 3.5, "x", null
            ]}
        """.trimIndent()
        val data = ExpiryJson.decode(text)!!
        assertEquals(listOf("ok", "quiet"), data.items.map { it.id })
        assertEquals(ExpiryKind.OTHER, data.items[0].kind)
        assertEquals(ExpiryRules.MAX_REMIND_DAYS, data.items[0].remindDays)
        assertEquals(ExpiryRules.MAX_REFERENCE, data.items[0].reference.length)
        assertEquals(-1, data.items[1].remindDays)
        assertEquals(ExpiryData(), ExpiryJson.decode("{\"v\":1,\"items\":{\"not\":\"a list\"}}"))
    }

    @Test fun decodeKeepsAtMostTheLimitOfItems() {
        val rows = (0 until ExpiryRules.MAX_ITEMS + 80).joinToString(",") { "{\"id\":\"i$it\",\"title\":\"T\",\"date\":1}" }
        assertEquals(ExpiryRules.MAX_ITEMS, ExpiryJson.decode("{\"v\":1,\"items\":[$rows]}")!!.items.size)
    }
}
