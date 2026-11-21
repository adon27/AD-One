package com.adone.app.feature.safety.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.CheckinStatus
import com.adone.app.core.database.entity.EmergencyContact
import com.adone.app.core.database.entity.SafetyCheckin
import com.adone.app.core.database.entity.SafetyProfile
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.AddFab
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.LabeledProgress
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.NumberInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.feature.safety.data.SafetyRepository
import com.adone.app.feature.safety.domain.CheckinLogic
import com.adone.app.feature.safety.domain.PhoneList
import com.adone.app.feature.safety.domain.SosMessage
import kotlinx.coroutines.delay

private const val TAB_SOS = 0
private const val TAB_CONTACTS = 1
private const val TAB_MEDICAL = 2
private const val TAB_CHECKIN = 3
private val TAB_TITLES = listOf("SOS", "Contacts", "Medical", "Check-in")
private const val EMERGENCY_NUMBER = "112"

/** Opens the dialer with [number] filled in; the user presses call. Returns false when no dialer exists. */
private fun openDialer(context: Context, number: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

/** Opens the SMS composer with recipients and text filled in; the user presses send. */
private fun openSmsComposer(context: Context, request: SosRequest): Boolean = try {
    context.startActivity(
        // Recipients are already reduced to digits, '+' and ';', so the URI needs no escaping.
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + request.recipients)).putExtra("sms_body", request.body)
    )
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: SecurityException) {
    false
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SafetyScreen(onBack: () -> Unit) {
    val vm = adViewModel { SafetyViewModel(SafetyRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    var tab by rememberSaveable { mutableIntStateOf(TAB_SOS) }
    var confirmSos by rememberSaveable { mutableStateOf(false) }
    var showContactCreate by rememberSaveable { mutableStateOf(false) }
    var editingContactId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingContactId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCheckinForm by rememberSaveable { mutableStateOf(false) }
    var deletingCheckinId by rememberSaveable { mutableStateOf<String?>(null) }

    val notice = vm.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            snackbar.showSnackbar(notice)
            vm.noticeShown()
        }
    }

    // Whatever the user answers to the permission request, the SOS continues (without a location if denied).
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.prepareSos() }

    // Set when an SOS message had to be prepared without a location; shown on return from the SMS app.
    var noLocationNoticePending by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(noLocationNoticePending) {
        if (noLocationNoticePending) {
            vm.showNotice("Your SOS message has NO location in it: location was unavailable or not permitted.")
            noLocationNoticePending = false
        }
        onPauseOrDispose { }
    }

    val sosRequest = vm.sosRequest
    LaunchedEffect(sosRequest) {
        if (sosRequest != null) {
            if (openSmsComposer(context, sosRequest)) {
                // The SMS app now covers AD ONE: remember the warning and show it when the user comes back.
                if (!sosRequest.hasLocation) noLocationNoticePending = true
            } else {
                vm.showNotice("No SMS app found on this device. Call your contacts instead.")
            }
            vm.sosHandled()
        }
    }

    val call: (String) -> Unit = { number ->
        if (!openDialer(context, number)) vm.showNotice("No phone app found on this device")
    }

    ScreenScaffold(
        title = "Safety",
        onBack = onBack,
        snackbar = snackbar,
        fab = if (tab == TAB_CONTACTS && !state.loading) ({ AddFab("New contact") { showContactCreate = true } }) else null,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            state.missed.forEach { missed ->
                MissedCard(
                    missed,
                    onSos = { tab = TAB_SOS; confirmSos = true },
                    onAcknowledge = { vm.acknowledgeMissed(missed.id) },
                )
            }
            PrimaryTabRow(selectedTabIndex = tab, containerColor = AdColors.Black, contentColor = AdColors.Blue) {
                TAB_TITLES.forEachIndexed { index, title ->
                    Tab(
                        selected = tab == index, onClick = { tab = index },
                        text = { Text(title, maxLines = 1) },
                        selectedContentColor = AdColors.Blue, unselectedContentColor = AdColors.TextDim,
                        modifier = Modifier.testTag("tab_$title"),
                    )
                }
            }
            when {
                state.loading -> CenterMessage("Loading…")
                tab == TAB_SOS -> SosTab(
                    state, locating = vm.locating,
                    onSos = { confirmSos = true },
                    onCallEmergency = { call(EMERGENCY_NUMBER) },
                    onAddContact = { tab = TAB_CONTACTS; showContactCreate = true },
                )
                tab == TAB_CONTACTS -> ContactsTab(
                    state.contacts, onCall = { call(PhoneList.normalize(it.phone)) },
                    onEdit = { editingContactId = it.id }, onDelete = { deletingContactId = it.id },
                )
                tab == TAB_MEDICAL -> MedicalTab(state.profile, vm)
                else -> CheckinTab(
                    state, onStart = { showCheckinForm = true }, onSafe = { vm.confirmSafe(it.id) },
                    onSos = { tab = TAB_SOS; confirmSos = true }, onDelete = { deletingCheckinId = it.id },
                )
            }
        }
    }

    if (confirmSos) {
        if (state.contacts.isEmpty()) {
            ConfirmDialog(
                title = "No emergency contacts",
                text = "Add at least one emergency contact so AD ONE knows who to address the SOS message to.",
                confirmLabel = "Add contact", destructive = false,
                onConfirm = { confirmSos = false; tab = TAB_CONTACTS; showContactCreate = true },
                onDismiss = { confirmSos = false },
            )
        } else {
            ConfirmDialog(
                title = "Prepare SOS message?",
                text = "AD ONE will look up your location and open your SMS app with a message to ${state.contacts.size} contact(s). " +
                    "Nothing is sent until you press send in the SMS app.",
                confirmLabel = "Prepare SOS",
                onConfirm = {
                    confirmSos = false
                    if (vm.hasLocationPermission()) vm.prepareSos()
                    else permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                },
                onDismiss = { confirmSos = false },
            )
        }
    }

    if (showContactCreate) ContactForm(null, state.contacts.size, vm, onClose = { showContactCreate = false })
    state.contacts.firstOrNull { it.id == editingContactId }?.let { ContactForm(it, state.contacts.size, vm, onClose = { editingContactId = null }) }
    state.contacts.firstOrNull { it.id == deletingContactId }?.let { contact ->
        ConfirmDialog(
            title = "Delete contact?",
            text = "\"${contact.name}\" will no longer receive your SOS message.",
            onConfirm = { vm.deleteContact(contact.id); deletingContactId = null },
            onDismiss = { deletingContactId = null },
        )
    }
    if (showCheckinForm) CheckinForm(vm, onClose = { showCheckinForm = false })
    state.history.firstOrNull { it.id == deletingCheckinId }?.let { checkin ->
        ConfirmDialog(
            title = "Delete check-in?",
            text = "\"${checkin.label}\" will be removed from the history.",
            onConfirm = { vm.deleteCheckin(checkin.id); deletingCheckinId = null },
            onDismiss = { deletingCheckinId = null },
        )
    }
}

@Composable
private fun MissedCard(checkin: SafetyCheckin, onSos: () -> Unit, onAcknowledge: () -> Unit) {
    AdCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).testTag("missed_checkin")) {
        Text("MISSED CHECK-IN", style = MaterialTheme.typography.labelLarge, color = AdColors.Bad, fontWeight = FontWeight.Bold)
        Text(checkin.label, style = MaterialTheme.typography.titleMedium)
        Text(
            "You did not confirm you were safe by ${Dates.formatDateTime(checkin.deadlineAt)}.",
            style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onSos,
                colors = ButtonDefaults.buttonColors(containerColor = AdColors.Bad, contentColor = AdColors.Black),
            ) { Text("Send SOS") }
            OutlinedButton(onClick = onAcknowledge) { Text("I'm OK — dismiss") }
        }
    }
}

// ───────────────────────── SOS ─────────────────────────

@Composable
private fun SosTab(state: SafetyUiState, locating: Boolean, onSos: () -> Unit, onCallEmergency: () -> Unit, onAddContact: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(
            onClick = onSos,
            enabled = !locating,
            colors = ButtonDefaults.buttonColors(containerColor = AdColors.Bad, contentColor = AdColors.Black),
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp).testTag("sos_button"),
        ) {
            Text(
                if (locating) "Getting your location…" else "SOS — message my emergency contacts",
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            )
        }
        Text(
            "AD ONE prepares the message and opens your SMS app. You must press send yourself. " +
                "AD ONE does not contact emergency services by itself.",
            style = MaterialTheme.typography.bodyMedium, color = AdColors.Text,
        )
        OutlinedButton(onClick = onCallEmergency, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("call_emergency")) {
            Icon(Icons.Filled.Call, contentDescription = null)
            Text("  Call emergency number ($EMERGENCY_NUMBER)")
        }
        Text(
            "Opens the phone app with $EMERGENCY_NUMBER entered — press call there.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )

        if (state.contacts.isEmpty()) {
            AdCard {
                Text("No emergency contacts yet", style = MaterialTheme.typography.titleSmall)
                Text(
                    "The SOS message needs someone to go to. Add a person you trust.",
                    style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
                )
                TextButton(onClick = onAddContact) { Text("Add emergency contact") }
            }
        } else {
            AdCard {
                Text("Message preview", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                Text(SosMessage.build(state.profile.sosMessage, null, null) + " [map link when location is available]")
                Spacer(Modifier.height(8.dp))
                Text("To", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                Text(state.contacts.joinToString { it.name })
                Spacer(Modifier.height(4.dp))
                Text("Change the text on the Medical tab.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
        }
    }
}

// ───────────────────────── contacts ─────────────────────────

@Composable
private fun ContactsTab(
    contacts: List<EmergencyContact>,
    onCall: (EmergencyContact) -> Unit,
    onEdit: (EmergencyContact) -> Unit,
    onDelete: (EmergencyContact) -> Unit,
) {
    if (contacts.isEmpty()) {
        EmptyState(Icons.Filled.Contacts, "No emergency contacts", "Add the people who should receive your SOS message.")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp)) {
        items(contacts, key = { it.id }) { c ->
            ListRow(
                title = c.name,
                subtitle = listOf("Priority ${c.priority}", c.relation, c.phone).filter { it.isNotBlank() }.joinToString(" · "),
                onClick = { onEdit(c) }, onEdit = { onEdit(c) }, onDelete = { onDelete(c) },
                trailing = {
                    IconButton(onClick = { onCall(c) }) {
                        Icon(Icons.Filled.Call, contentDescription = "Call ${c.name}", tint = AdColors.Blue)
                    }
                },
            )
        }
    }
}

@Composable
private fun ContactForm(existing: EmergencyContact?, contactCount: Int, vm: SafetyViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "") }
    var phone by rememberSaveable { mutableStateOf(existing?.phone ?: "") }
    var relation by rememberSaveable { mutableStateOf(existing?.relation ?: "") }
    var priority by rememberSaveable { mutableStateOf((existing?.priority ?: (contactCount + 1).coerceIn(1, 9)).toString()) }
    var errors by remember { mutableStateOf(ContactFormErrors()) }

    FormDialog(
        title = if (existing == null) "New emergency contact" else "Edit emergency contact",
        onDismiss = onClose,
        onSave = {
            errors = vm.saveContact(existing, name, phone, relation, priority)
            if (errors.ok) onClose()
        },
    ) {
        TextInput(name, { name = it }, "Name", error = errors.name, maxLength = 60)
        TextInput(
            phone, { v -> if (v.all { it.isDigit() || it in "+ -()" }) phone = v }, "Phone number",
            error = errors.phone, keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone, maxLength = 20,
        )
        TextInput(relation, { relation = it }, "Relation", error = errors.relation, placeholder = "e.g. Sister", maxLength = 40)
        NumberInput(priority, { if (it.length <= 1) priority = it }, "Priority (1 = first, up to 9)", error = errors.priority)
    }
}

// ───────────────────────── medical ─────────────────────────

@Composable
private fun MedicalTab(profile: SafetyProfile, vm: SafetyViewModel) {
    // Re-seeded from the database whenever the saved profile changes.
    val key = profile.updatedAt
    var bloodGroup by rememberSaveable(key) { mutableStateOf(profile.bloodGroup.takeIf { it in SafetyViewModel.BLOOD_GROUPS } ?: "") }
    var allergies by rememberSaveable(key) { mutableStateOf(profile.allergies) }
    var medications by rememberSaveable(key) { mutableStateOf(profile.medications) }
    var conditions by rememberSaveable(key) { mutableStateOf(profile.conditions) }
    var notes by rememberSaveable(key) { mutableStateOf(profile.notes) }
    var sosMessage by rememberSaveable(key) { mutableStateOf(profile.sosMessage) }
    var errors by remember { mutableStateOf(MedicalFormErrors()) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Information a helper may need in an emergency. It stays on this device.",
            style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
        )
        DropdownInput(
            "Blood group", SafetyViewModel.BLOOD_GROUPS, bloodGroup, { bloodGroup = it },
            optionLabel = { it.ifEmpty { "Unknown" } },
        )
        TextInput(allergies, { allergies = it }, "Allergies", error = errors.allergies, singleLine = false, maxLength = SafetyViewModel.MAX_MEDICAL)
        TextInput(medications, { medications = it }, "Medications", error = errors.medications, singleLine = false, maxLength = SafetyViewModel.MAX_MEDICAL)
        TextInput(conditions, { conditions = it }, "Conditions", error = errors.conditions, singleLine = false, maxLength = SafetyViewModel.MAX_MEDICAL)
        TextInput(notes, { notes = it }, "Notes", error = errors.notes, singleLine = false, maxLength = SafetyViewModel.MAX_NOTES)
        SectionHeader("SOS message")
        TextInput(
            sosMessage, { sosMessage = it }, "SOS message text", error = errors.sosMessage,
            singleLine = false, minLines = 2, maxLength = SosMessage.MAX_LENGTH,
        )
        Text(
            "${sosMessage.trim().length}/${SosMessage.MAX_LENGTH} characters. A map link to your location is added automatically when available.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        Button(
            onClick = { errors = vm.saveProfile(bloodGroup, allergies, medications, conditions, notes, sosMessage) },
            modifier = Modifier.fillMaxWidth().testTag("medical_save"),
        ) { Text("Save") }
        Spacer(Modifier.height(24.dp))
    }
}

// ───────────────────────── check-in ─────────────────────────

@Composable
private fun CheckinTab(
    state: SafetyUiState,
    onStart: () -> Unit,
    onSafe: (SafetyCheckin) -> Unit,
    onSos: () -> Unit,
    onDelete: (SafetyCheckin) -> Unit,
) {
    // The countdown is always derived from deadlineAt, so it is correct after rotation or process death.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.active.isNotEmpty()) {
        while (state.active.isNotEmpty()) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp)) {
        if (state.active.isEmpty()) {
            item(key = "start") {
                AdCard {
                    Text("Safety check-in", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Start a timer before a walk home, a date or a trip. If you do not tap \"I'm safe\" before it ends, " +
                            "AD ONE alerts you and offers to message your emergency contacts.",
                        style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onStart, modifier = Modifier.testTag("checkin_start")) {
                        Icon(Icons.Filled.Timer, contentDescription = null)
                        Text("  Start check-in")
                    }
                }
            }
        }
        items(state.active, key = { "active_" + it.id }) { checkin ->
            val overdue = CheckinLogic.phase(checkin.status, checkin.deadlineAt, now) == CheckinLogic.Phase.OVERDUE
            AdCard(Modifier.padding(bottom = 8.dp)) {
                Text(if (overdue) "DEADLINE PASSED" else "CHECK-IN RUNNING", style = MaterialTheme.typography.labelLarge,
                    color = if (overdue) AdColors.Bad else AdColors.BlueSoft, fontWeight = FontWeight.Bold)
                Text(checkin.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    CheckinLogic.formatCountdown(CheckinLogic.remainingMillis(checkin.deadlineAt, now)),
                    style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold,
                    color = if (overdue) AdColors.Bad else AdColors.Text,
                    modifier = Modifier.testTag("checkin_countdown"),
                )
                LabeledProgress(
                    "Time used", CheckinLogic.progress(checkin.startedAt, checkin.deadlineAt, now),
                    "Ends ${Dates.formatDateTime(checkin.deadlineAt)}", over = overdue,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onSafe(checkin) },
                        colors = ButtonDefaults.buttonColors(containerColor = AdColors.Good, contentColor = AdColors.Black),
                        modifier = Modifier.testTag("checkin_safe"),
                    ) { Text("I'm safe") }
                    if (overdue) OutlinedButton(onClick = onSos) { Text("Send SOS") }
                }
            }
        }
        if (state.history.isNotEmpty()) item(key = "history_header") { SectionHeader("History") }
        items(state.history, key = { it.id }) { checkin ->
            val missed = checkin.status == CheckinStatus.MISSED
            ListRow(
                title = checkin.label,
                subtitle = (if (missed) "Missed" else "Confirmed safe") + " · due ${Dates.formatDateTime(checkin.deadlineAt)}",
                trailing = {
                    Text(if (missed) "MISSED" else "SAFE", style = MaterialTheme.typography.labelMedium,
                        color = if (missed) AdColors.Bad else AdColors.Good)
                },
                onDelete = { onDelete(checkin) },
            )
        }
    }
}

@Composable
private fun CheckinForm(vm: SafetyViewModel, onClose: () -> Unit) {
    var label by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableStateOf("30") }
    var errors by remember { mutableStateOf(CheckinFormErrors()) }
    val quick = listOf(15, 30, 60, 120)

    FormDialog(
        title = "Start check-in",
        onDismiss = onClose,
        onSave = {
            errors = vm.startCheckin(label, minutes)
            if (errors.ok) onClose()
        },
        saveLabel = "Start",
    ) {
        TextInput(label, { label = it }, "Label", error = errors.label, placeholder = "e.g. Walking home", maxLength = CheckinLogic.MAX_LABEL)
        NumberInput(minutes, { if (it.length <= 4) minutes = it }, "Duration (minutes)", error = errors.minutes)
        ChipRow(quick, minutes.toIntOrNull(), { minutes = it.toString() }, label = { Dates.formatDuration(it) })
        Text(
            "Between ${CheckinLogic.MIN_MINUTES} minutes and 24 hours. You get a notification when the time is up.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
    }
}
