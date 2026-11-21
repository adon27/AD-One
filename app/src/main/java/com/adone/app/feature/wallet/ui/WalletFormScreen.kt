package com.adone.app.feature.wallet.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.adone.app.core.camera.CameraCaptureView
import com.adone.app.core.camera.CameraPermissionGate
import com.adone.app.core.camera.QrScannerView
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.DateInput
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.feature.wallet.domain.CardImage
import com.adone.app.feature.wallet.domain.CardKind
import com.adone.app.feature.wallet.domain.CardNumbers
import com.adone.app.feature.wallet.domain.CodeFormat
import com.adone.app.feature.wallet.domain.Codes
import com.adone.app.feature.wallet.domain.Expiry
import com.adone.app.feature.wallet.domain.WalletValidation

/** Create / edit a card. A full screen (not a dialog) because it also hosts the camera and the code scanner. */
@Composable
internal fun WalletFormScreen(vm: WalletViewModel, snackbar: SnackbarHostState) {
    val draft = vm.draft ?: return
    val p = draft.payload
    val kind = p.cardKind
    val e = vm.errors

    // Flags only: which side is being photographed / picked, and whether the code scanner is open.
    var captureFront by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var pickFront by rememberSaveable { mutableStateOf(true) }
    var scanning by rememberSaveable { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.attachPicked(pickFront, uri)
    }
    val pick: (Boolean) -> Unit = { front ->
        pickFront = front
        try {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (ex: ActivityNotFoundException) {
            vm.showNotice("No photo picker is available on this phone")
        }
    }

    val front = captureFront
    if (front != null) {
        BackHandler { captureFront = null }
        ScreenScaffold(title = if (front) "Photograph the front" else "Photograph the back", onBack = { captureFront = null }, snackbar = snackbar) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                CameraPermissionGate("The camera is used only to photograph this card. The picture is encrypted and stays on this phone. You can also pick an existing picture instead.") {
                    CameraCaptureView(
                        outputDir = vm.captureDir,
                        modifier = Modifier.fillMaxSize(),
                        onCaptured = { file -> vm.attachCapture(front, file); captureFront = null },
                        onError = vm::showNotice,
                    )
                }
            }
        }
        return
    }
    if (scanning) {
        BackHandler { scanning = false }
        ScreenScaffold(title = "Scan the card's code", onBack = { scanning = false }, snackbar = snackbar) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                CameraPermissionGate("The camera reads the barcode or QR code printed on your card so it can be shown again later. You can also type the value.") {
                    QrScannerView(modifier = Modifier.fillMaxSize(), qrOnly = false) { text ->
                        vm.updateDraft { it.copy(codeValue = text.take(WalletValidation.MAX_CODE)) }
                        scanning = false
                        true
                    }
                }
            }
        }
        return
    }

    BackHandler { vm.cancelDraft() }
    ScreenScaffold(
        title = if (draft.editingId == null) "New card" else "Edit card",
        onBack = { vm.cancelDraft() },
        snackbar = snackbar,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (draft.editingId == null) {
                DropdownInput("Type", CardKind.entries, kind, { k -> vm.updateDraft { it.copy(kind = k.key) } }, optionLabel = { it.label })
            } else {
                Text(kind.label, style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
            }
            TextInput(p.title, { v -> vm.updateDraft { it.copy(title = v) } }, "Title", error = e.title, placeholder = "e.g. My ${kind.label}", maxLength = WalletValidation.MAX_TITLE)
            TextInput(p.holder, { v -> vm.updateDraft { it.copy(holder = v) } }, "Name on card", error = e.holder, maxLength = WalletValidation.MAX_FIELD)
            NumberField(p.number, { v -> vm.updateDraft { it.copy(number = v) } }, kind.numberLabel, error = e.number)
            if (e.number == null) {
                CardNumbers.warning(kind, p.number)?.let { warning ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Warn, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(warning, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
                    }
                }
            }
            TextInput(p.issuer, { v -> vm.updateDraft { it.copy(issuer = v) } }, kind.issuerLabel, error = e.issuer, maxLength = WalletValidation.MAX_FIELD)
            DateInput("Issue date", p.issueDate, { d -> vm.updateDraft { it.copy(issueDate = d) } }, error = e.dates, allowClear = true)
            if (kind.hasExpiry) {
                DateInput("Expiry date", p.expiryDate, { d -> vm.updateDraft { it.copy(expiryDate = d, reminderDays = if (d == null) null else it.reminderDays) } }, allowClear = true)
                if (p.expiryDate != null) {
                    val choices: List<Int?> = listOf<Int?>(null) + Expiry.REMINDER_CHOICES
                    DropdownInput(
                        "Expiry reminder", choices, p.reminderDays, { d -> vm.updateDraft { it.copy(reminderDays = d) } },
                        error = e.reminder, optionLabel = { if (it == null) "No reminder" else "$it days before" },
                    )
                    // DropdownInput shows nothing for a null selection; say what "empty" means.
                    Text(
                        if (p.reminderDays == null) "No reminder is set." else "The notification shows only \"${kind.label} expires soon\" and the date, never the number or your name.",
                        style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                    )
                }
            }
            kind.extras.forEach { f ->
                TextInput(
                    p.extras[f.key].orEmpty(), { v -> vm.updateDraft { it.copy(extras = it.extras + (f.key to v)) } }, f.label,
                    error = e.extras[f.key], maxLength = WalletValidation.MAX_FIELD,
                )
            }

            if (kind.hasCode) {
                SectionHeader("Barcode or QR code")
                DropdownInput("Code type", CodeFormat.entries, CodeFormat.of(p.codeFormat), { f -> vm.updateDraft { it.copy(codeFormat = f.key) } }, optionLabel = { it.label })
                TextInput(p.codeValue, { v -> vm.updateDraft { it.copy(codeValue = v) } }, "Code value", error = e.code, maxLength = WalletValidation.MAX_CODE)
                OutlinedButton(onClick = { scanning = true }, modifier = Modifier.testTag("wallet_scan_code")) { Text("Scan the code on the card") }
                if (p.codeValue.isNotEmpty() && Codes.error(CodeFormat.of(p.codeFormat), p.codeValue) == null) {
                    CodeImage(CodeFormat.of(p.codeFormat), p.codeValue, Modifier.fillMaxWidth())
                    Text("Scanning tells AD ONE the value but not the code type: choose the type that looks like the one printed on your card.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                }
            }

            SectionHeader("Pictures")
            Text("Pictures are encrypted on this phone, each with its own key. They are not part of backup or sync.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            ImageSlot(vm, "Front", p.front, busy = vm.imageBusy, onCamera = { captureFront = true }, onPick = { pick(true) }, onRemove = { vm.removeImage(true) })
            ImageSlot(vm, "Back", p.back, busy = vm.imageBusy, onCamera = { captureFront = false }, onPick = { pick(false) }, onRemove = { vm.removeImage(false) })

            TextInput(p.notes, { v -> vm.updateDraft { it.copy(notes = v) } }, "Notes", error = e.notes, singleLine = false, minLines = 2, maxLength = WalletValidation.MAX_NOTES)
            Text(WALLET_DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { vm.cancelDraft() }, modifier = Modifier.testTag("form_cancel")) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { vm.saveDraft() }, enabled = !vm.saving && !vm.imageBusy, modifier = Modifier.testTag("form_save")) {
                    Text(if (vm.saving) "Saving…" else "Save")
                }
            }
        }
    }
}

@Composable
private fun ImageSlot(vm: WalletViewModel, label: String, image: CardImage?, busy: Boolean, onCamera: () -> Unit, onPick: () -> Unit, onRemove: () -> Unit) {
    val (bitmap, loading) = rememberCardImage(vm, image, maxSide = 600)
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        Spacer(Modifier.height(4.dp))
        if (image != null) {
            Box(Modifier.fillMaxWidth(0.6f).aspectRatio(1.586f).clip(RoundedCornerShape(12.dp)).background(AdColors.Surface2), contentAlignment = Alignment.Center) {
                when {
                    bitmap != null -> Image(remember(bitmap) { bitmap.asImageBitmap() }, contentDescription = "$label picture", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    loading -> CircularProgressIndicator(color = AdColors.Blue)
                    else -> Text("Cannot be opened", color = AdColors.TextDim)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onCamera, enabled = !busy, modifier = Modifier.testTag("wallet_camera_${label.lowercase()}")) { Text("Camera") }
            OutlinedButton(onClick = onPick, enabled = !busy, modifier = Modifier.testTag("wallet_pick_${label.lowercase()}")) { Text("Pick") }
            if (image != null) TextButton(onClick = onRemove, enabled = !busy) { Text("Remove", color = AdColors.Bad) }
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = AdColors.Blue)
        }
    }
}

/** Masked number field with a show / hide toggle. The toggle state is deliberately not saved. */
@Composable
private fun NumberField(value: String, onValueChange: (String) -> Unit, label: String, error: String?) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= WalletValidation.MAX_NUMBER) onValueChange(it) },
        label = { Text(label) },
        isError = error != null,
        supportingText = error?.let { { Text(it, color = AdColors.Bad) } },
        singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) {
                Icon(if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = if (shown) "Hide number" else "Show number")
            }
        },
        modifier = Modifier.fillMaxWidth().testTag("field_number").semantics { if (error != null) error(error) },
    )
}
