package com.adone.app.feature.safety.data

import android.content.Context
import com.adone.app.core.database.dao.EmergencyContactDao
import com.adone.app.core.database.dao.SafetyCheckinDao
import com.adone.app.core.database.dao.SafetyProfileDao
import com.adone.app.core.database.entity.CheckinStatus
import com.adone.app.core.database.entity.EmergencyContact
import com.adone.app.core.database.entity.SafetyCheckin
import com.adone.app.core.database.entity.SafetyProfile
import com.adone.app.core.di.AppContainer
import com.adone.app.core.reminders.ReminderCenter
import com.adone.app.core.ui.Routes
import com.adone.app.feature.safety.domain.CheckinLogic
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Remembers which MISSED check-ins the user has acknowledged. The frozen schema has no column or status
 * for this, so it is device-local UI state in a private preferences file (ids only, no user content).
 */
class CheckinAckStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("safety_checkin_ack", Context.MODE_PRIVATE)
    private val _acknowledged = MutableStateFlow(prefs.getStringSet(KEY, emptySet())?.toSet() ?: emptySet())
    val acknowledged: StateFlow<Set<String>> = _acknowledged

    fun acknowledge(id: String) = update(_acknowledged.value + id)
    fun forget(id: String) { if (id in _acknowledged.value) update(_acknowledged.value - id) }

    private fun update(ids: Set<String>) {
        _acknowledged.value = ids
        prefs.edit().putStringSet(KEY, ids).apply()
    }

    private companion object { const val KEY = "ids" }
}

class SafetyRepository(
    private val contacts: EmergencyContactDao,
    private val profiles: SafetyProfileDao,
    private val checkins: SafetyCheckinDao,
    private val reminders: ReminderCenter,
    private val locator: SafetyLocator,
    private val acks: CheckinAckStore,
) {
    constructor(c: AppContainer) : this(
        c.db.emergencyContactDao(), c.db.safetyProfileDao(), c.db.safetyCheckinDao(), c.reminderCenter,
        SafetyLocator(c.appContext), CheckinAckStore(c.appContext),
    )

    // ── contacts ──
    fun observeContacts(): Flow<List<EmergencyContact>> = contacts.observeAll()
    suspend fun saveContact(contact: EmergencyContact) = contacts.save(contact)
    suspend fun deleteContact(id: String) = contacts.softDelete(id)

    // ── medical profile (single row) ──
    fun observeProfile(): Flow<SafetyProfile?> = profiles.observeProfile()
    suspend fun saveProfile(profile: SafetyProfile) = profiles.save(profile.copy(id = SafetyProfile.ID, deleted = false))

    // ── check-ins ──
    fun observeCheckins(): Flow<List<SafetyCheckin>> = checkins.observeAll()
    val acknowledged: StateFlow<Set<String>> get() = acks.acknowledged

    /** Starts a timer unless one is already running. Returns false when a check-in is already active. */
    suspend fun startCheckin(label: String, minutes: Int): Boolean {
        if (checkins.getActive().isNotEmpty()) return false
        val now = System.currentTimeMillis()
        val checkin = SafetyCheckin(label = label, startedAt = now, deadlineAt = CheckinLogic.deadline(now, minutes))
        checkins.save(checkin)
        reminders.setFor(
            Routes.SAFETY, checkin.id,
            title = "Missed check-in: $label",
            note = "You did not check in on time. Open AD ONE to alert your emergency contacts.",
            triggerAt = checkin.deadlineAt,
        )
        return true
    }

    /** "I'm safe": only meaningful while the check-in is still ACTIVE. */
    suspend fun confirmSafe(id: String) {
        val current = checkins.get(id) ?: return
        if (current.status == CheckinStatus.ACTIVE) checkins.save(current.copy(status = CheckinStatus.CONFIRMED))
        reminders.clearFor(Routes.SAFETY, id)
    }

    fun acknowledgeMissed(id: String) = acks.acknowledge(id)

    suspend fun deleteCheckin(id: String) {
        checkins.softDelete(id)
        reminders.clearFor(Routes.SAFETY, id)
        acks.forget(id)
    }

    // ── location ──
    fun hasLocationPermission(): Boolean = locator.hasPermission()

    /** Latitude / longitude, or null when no location can be obtained. */
    suspend fun locate(): Pair<Double, Double>? = try {
        locator.locate()?.let { it.latitude to it.longitude }
    } catch (e: SecurityException) {
        null
    }
}
