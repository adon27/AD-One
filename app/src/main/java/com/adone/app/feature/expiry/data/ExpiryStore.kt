package com.adone.app.feature.expiry.data

import android.content.Context
import com.adone.app.core.di.AppContainer
import com.adone.app.core.hub.Hub
import com.adone.app.core.hub.HubItem
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.core.util.JsonFileStore
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.expiry.domain.ExpiryData
import com.adone.app.feature.expiry.domain.ExpiryItem
import com.adone.app.feature.expiry.domain.ExpiryJson
import com.adone.app.feature.expiry.domain.ExpiryRules
import com.adone.app.feature.expiry.domain.VehicleDocRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Storage of Expiring soon: one JSON file, `files/expiry/expiry.json` (no database table).
 * "Erase all data" calls [forget]; a backup copies the folder ([FOLDER]) and calls [reload] after a restore.
 */
object ExpiryStore {
    /** Folder under the app's files directory that holds everything this feature stores. */
    const val FOLDER = "expiry"

    val store = JsonFileStore(
        folder = FOLDER, fileName = "expiry.json", empty = ExpiryData(),
        maxBytes = 2L * 1024 * 1024, decode = ExpiryJson::decode, encode = ExpiryJson::encode,
    )

    /** Erases every entry. Never throws. */
    fun forget(context: Context) = store.forget(context)

    suspend fun reload(context: Context) { store.reload(context) }
}

/**
 * The feature's own entries (with one reminder each) plus read-only looks at the rest of the app:
 * vehicle documents from their table and every expiry other features publish to the hub.
 * Functions that write throw IOException when the file cannot be saved; the view model reports that.
 */
class ExpiryRepository(private val c: AppContainer) {
    private val context: Context get() = c.appContext
    private val store = ExpiryStore.store

    fun observe(): Flow<ExpiryData> = store.observe(context)

    /** Vehicle documents with the name of their vehicle. Documents of a deleted vehicle are left out. */
    fun observeVehicleDocs(): Flow<List<VehicleDocRef>> =
        combine(c.db.vehicleDocDao().observeAll(), c.db.vehicleDao().observeAll()) { docs, vehicles ->
            val names = vehicles.associate { it.id to it.name }
            docs.mapNotNull { d -> names[d.vehicleId]?.let { VehicleDocRef(d.id, it, d.kind, d.number, d.expiryDate) } }
                .take(ExpiryRules.MAX_OUTSIDE_ROWS)
        }

    /** Expiry items of other features, from long ago to twenty years ahead. Empty when the hub fails. */
    suspend fun hubItems(now: Long = System.currentTimeMillis()): List<HubItem> =
        safelyOrNull { Hub.due(c, 0, now + HUB_HORIZON_MS) }.orEmpty()
            .filter { it.kind == HubItem.EXPIRY && it.source != ExpiryRules.OWN_SOURCE && it.source != ExpiryRules.VEHICLE_SOURCE }
            .take(ExpiryRules.MAX_OUTSIDE_ROWS)

    /** False when the list is full and the entry could not be added. */
    suspend fun save(item: ExpiryItem): Boolean {
        val after = store.update(context) { ExpiryRules.upsert(it, item) }
        val saved = after.items.firstOrNull { it.id == item.id } ?: return false
        syncReminder(saved)
        return true
    }

    suspend fun renew(id: String) {
        val after = store.update(context) { data ->
            val item = data.items.firstOrNull { it.id == id } ?: return@update data
            ExpiryRules.upsert(data, ExpiryRules.renewed(item, Dates.today(), System.currentTimeMillis()))
        }
        after.items.firstOrNull { it.id == id }?.let { syncReminder(it) }
    }

    suspend fun delete(id: String) {
        store.update(context) { ExpiryRules.delete(it, id) }
        safelyOrNull { c.reminderCenter.clearFor(MODULE, id) }
    }

    private suspend fun syncReminder(item: ExpiryItem) {
        safelyOrNull {
            val day = ExpiryRules.reminderDay(item)
            if (day == null) {
                c.reminderCenter.clearFor(MODULE, item.id)
                return@safelyOrNull
            }
            c.reminderCenter.setFor(
                MODULE, item.id,
                title = "${item.title} expires ${Dates.formatDate(item.date)}",
                note = (if (item.reference.isBlank()) item.kind else "${item.kind} · No. ${item.reference}") + " · renew it before it expires",
                triggerAt = Dates.toMillis(day, REMINDER_MINUTE),
                // Reminder day already passed but the entry is still valid: tell the user now rather than never.
                ifPast = if (item.date >= Dates.today()) System.currentTimeMillis() + 60_000 else null,
            )
        }
    }

    companion object {
        /** Route of the feature; also the `sourceModule` of its reminders. */
        const val MODULE = "expiry"
        const val REMINDER_MINUTE = 9 * 60
        const val VEHICLE_ROUTE = Routes.VEHICLE
        private const val HUB_HORIZON_MS = 20L * 365 * 86_400_000L
    }
}
