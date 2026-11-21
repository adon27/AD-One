package com.adone.app.feature.safety.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.CheckinStatus
import com.adone.app.core.database.entity.EmergencyContact
import com.adone.app.core.database.entity.SafetyCheckin
import com.adone.app.core.database.entity.SafetyProfile
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Validate
import com.adone.app.feature.safety.data.SafetyRepository
import com.adone.app.feature.safety.domain.CheckinLogic
import com.adone.app.feature.safety.domain.PhoneList
import com.adone.app.feature.safety.domain.SosMessage
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class SafetyUiState(
    val loading: Boolean = true,
    val contacts: List<EmergencyContact> = emptyList(),
    val profile: SafetyProfile = SafetyProfile(),
    /** Normally zero or one; more only if another device started one before a sync. */
    val active: List<SafetyCheckin> = emptyList(),
    /** MISSED check-ins the user has not acknowledged yet. */
    val missed: List<SafetyCheckin> = emptyList(),
    val history: List<SafetyCheckin> = emptyList(),
)

data class ContactFormErrors(val name: String? = null, val phone: String? = null, val relation: String? = null, val priority: String? = null) {
    val ok get() = name == null && phone == null && relation == null && priority == null
}

data class MedicalFormErrors(
    val allergies: String? = null, val medications: String? = null, val conditions: String? = null,
    val notes: String? = null, val sosMessage: String? = null,
) {
    val ok get() = allergies == null && medications == null && conditions == null && notes == null && sosMessage == null
}

data class CheckinFormErrors(val label: String? = null, val minutes: String? = null) {
    val ok get() = label == null && minutes == null
}

/** Everything the screen needs to open the SMS composer. */
data class SosRequest(val recipients: String, val body: String, val hasLocation: Boolean)

class SafetyViewModel(private val repo: SafetyRepository) : ViewModel() {
    companion object {
        const val MAX_MEDICAL = 500
        const val MAX_NOTES = 1000
        val BLOOD_GROUPS = listOf("", "A+", "A-", "B+", "B-", "AB+", "AB-", "O+", "O-")
    }

    /** One stable instance, so the medical form is not re-seeded every time another table changes. */
    private val emptyProfile = SafetyProfile()

    val state: StateFlow<SafetyUiState> =
        combine(repo.observeContacts(), repo.observeProfile(), repo.observeCheckins(), repo.acknowledged) { contacts, profile, checkins, acked ->
            SafetyUiState(
                loading = false,
                contacts = contacts,
                profile = profile ?: emptyProfile,
                active = checkins.filter { it.status == CheckinStatus.ACTIVE }.sortedBy { it.deadlineAt },
                missed = checkins.filter { it.status == CheckinStatus.MISSED && it.id !in acked },
                history = checkins.filter { it.status != CheckinStatus.ACTIVE },
            )
        }.stateInVm(viewModelScope, SafetyUiState())

    /** One-shot user message for the snackbar. */
    var notice by mutableStateOf<String?>(null)
        private set
    fun showNotice(message: String) { notice = message }
    fun noticeShown() { notice = null }

    // ── SOS ──

    var locating by mutableStateOf(false)
        private set
    var sosRequest by mutableStateOf<SosRequest?>(null)
        private set

    fun hasLocationPermission(): Boolean = repo.hasLocationPermission()

    /** Looks up the location (if permitted) and prepares the message; the screen then opens the SMS composer. */
    fun prepareSos() {
        if (locating) return
        val s = state.value
        val recipients = PhoneList.smsRecipients(s.contacts.map { it.phone })
        if (recipients.isEmpty()) {
            notice = "Add an emergency contact first"
            return
        }
        locating = true
        viewModelScope.launch {
            try {
                val location = repo.locate()
                sosRequest = SosRequest(
                    recipients = recipients,
                    body = SosMessage.build(s.profile.sosMessage, location?.first, location?.second),
                    hasLocation = location != null,
                )
            } finally {
                locating = false
            }
        }
    }

    fun sosHandled() { sosRequest = null }

    // ── contacts ──

    fun saveContact(existing: EmergencyContact?, name: String, phone: String, relation: String, priority: String): ContactFormErrors {
        val errors = ContactFormErrors(
            name = Validate.name(name, "Name", max = 60),
            phone = Validate.phone(phone),
            relation = Validate.maxLength(relation.trim(), 40, "Relation"),
            priority = Validate.positiveInt(priority, "Priority", max = 9),
        )
        if (!errors.ok) return errors
        val contact = (existing ?: EmergencyContact(name = name.trim(), phone = phone.trim())).copy(
            name = name.trim(), phone = phone.trim(), relation = relation.trim(), priority = priority.trim().toInt(),
        )
        viewModelScope.launch { repo.saveContact(contact) }
        return errors
    }

    fun deleteContact(id: String) = viewModelScope.launch { repo.deleteContact(id) }

    // ── medical profile ──

    fun saveProfile(bloodGroup: String, allergies: String, medications: String, conditions: String, notes: String, sosMessage: String): MedicalFormErrors {
        val errors = MedicalFormErrors(
            allergies = Validate.maxLength(allergies.trim(), MAX_MEDICAL, "Allergies"),
            medications = Validate.maxLength(medications.trim(), MAX_MEDICAL, "Medications"),
            conditions = Validate.maxLength(conditions.trim(), MAX_MEDICAL, "Conditions"),
            notes = Validate.maxLength(notes.trim(), MAX_NOTES, "Notes"),
            sosMessage = SosMessage.textError(sosMessage),
        )
        if (!errors.ok) return errors
        val profile = state.value.profile.copy(
            bloodGroup = bloodGroup.takeIf { it in BLOOD_GROUPS } ?: "",
            allergies = allergies.trim(), medications = medications.trim(), conditions = conditions.trim(),
            notes = notes.trim(), sosMessage = sosMessage.trim(),
        )
        viewModelScope.launch {
            repo.saveProfile(profile)
            notice = "Medical profile saved"
        }
        return errors
    }

    // ── check-ins ──

    fun startCheckin(label: String, minutes: String): CheckinFormErrors {
        val errors = CheckinFormErrors(label = CheckinLogic.labelError(label), minutes = CheckinLogic.durationError(minutes))
        if (!errors.ok) return errors
        viewModelScope.launch {
            if (!repo.startCheckin(label.trim(), minutes.trim().toInt())) notice = "A check-in is already running"
        }
        return errors
    }

    fun confirmSafe(id: String) = viewModelScope.launch {
        repo.confirmSafe(id)
        notice = "Marked as safe"
    }

    fun acknowledgeMissed(id: String) = viewModelScope.launch { repo.acknowledgeMissed(id) }
    fun deleteCheckin(id: String) = viewModelScope.launch { repo.deleteCheckin(id) }
}
