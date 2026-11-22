package com.adone.app.feature.upi.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.camera.CameraPermissionGate
import com.adone.app.core.camera.Images
import com.adone.app.core.camera.QrDecoder
import com.adone.app.core.camera.QrScannerView
import com.adone.app.core.database.entity.UpiPayment
import com.adone.app.core.database.entity.UpiStatus
import com.adone.app.core.files.FileStore
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.EmptyState
import com.adone.app.core.ui.FormDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.LocalAppContainer
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.ui.money
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.core.util.safely
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.upi.data.UpiRepository
import com.adone.app.feature.upi.domain.UpiFormErrors
import com.adone.app.feature.upi.domain.UpiParseResult
import com.adone.app.feature.upi.domain.UpiQr
import com.adone.app.feature.upi.domain.UpiResponse
import com.adone.app.feature.upi.domain.UpiRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MODE_HOME = "home"
private const val MODE_SCAN = "scan"
private const val MODE_CONFIRM = "confirm"
private const val FILTER_ALL = "All"

const val UPI_PROMISE = "AD ONE opens your UPI app. You approve the payment there with your UPI PIN. AD ONE never sees your PIN or bank details."

private fun upiIntent(uri: String) = Intent(Intent.ACTION_VIEW, Uri.parse(uri))

private fun hasUpiApp(context: Context): Boolean = try {
    context.packageManager.queryIntentActivities(
        upiIntent("upi://pay?pa=test@upi"), PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
    ).isNotEmpty()
} catch (e: Exception) {
    false
}

@Composable
fun UpiScreen(onBack: () -> Unit) {
    val vm = adViewModel { UpiViewModel(UpiRepository(it)) }
    val state by vm.state.collectState()
    val context = LocalContext.current
    val fileStore = LocalAppContainer.current.fileStore
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var mode by rememberSaveable { mutableStateOf(MODE_HOME) }
    var filter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var showManual by rememberSaveable { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var noApp by rememberSaveable { mutableStateOf(false) }
    var decoding by rememberSaveable { mutableStateOf(false) }
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    var resultId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var scanSession by rememberSaveable { mutableIntStateOf(0) }
    var paying by remember { mutableStateOf(false) }

    // The payment being prepared (plain text only, so it survives rotation).
    var dVpa by rememberSaveable { mutableStateOf("") }
    var dName by rememberSaveable { mutableStateOf("") }
    var dAmount by rememberSaveable { mutableStateOf("") }
    var dNote by rememberSaveable { mutableStateOf("") }
    var dMc by rememberSaveable { mutableStateOf("") }
    var dFixedAmount by rememberSaveable { mutableStateOf("") }
    var dAmountUnreadable by rememberSaveable { mutableStateOf(false) }
    var dFromQr by rememberSaveable { mutableStateOf(false) }
    var dAccountId by rememberSaveable { mutableStateOf("") }
    var dCategoryId by rememberSaveable { mutableStateOf("") }
    var errors by remember { mutableStateOf(UpiFormErrors()) }

    fun openConfirm(vpa: String, name: String, amountMinor: Long?, note: String, mc: String, fromQr: Boolean, unreadable: Boolean, accountId: String = "", categoryId: String = "") {
        dVpa = vpa; dName = name; dAmount = amountMinor?.let { Money.editable(it) } ?: ""; dNote = note; dMc = mc
        dFixedAmount = if (fromQr && amountMinor != null) Money.plain(amountMinor) else ""
        dAmountUnreadable = unreadable; dFromQr = fromQr; dAccountId = accountId; dCategoryId = categoryId
        errors = UpiFormErrors()
        mode = MODE_CONFIRM
    }

    /** Returns true when the text was a payable UPI QR. */
    fun handleScanned(text: String?): Boolean = when (val r = UpiQr.parse(text)) {
        is UpiParseResult.Ok -> {
            openConfirm(r.request.payeeVpa, r.request.payeeName, r.request.amountMinor, r.request.note, r.request.merchantCode, fromQr = true, unreadable = r.amountUnreadable)
            true
        }
        is UpiParseResult.Error -> { message = r.message; false }
    }

    val payLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = pendingId
        pendingId = null
        paying = false
        if (id != null) {
            val data = result.data
            // The reply comes from whichever app handled the payment: reading its extras can throw (a bundle that
            // does not unparcel), and that must count as "no answer", not crash the screen.
            val response = runCatching { data?.getStringExtra("response") }.getOrNull() ?: UpiResponse.fromExtras(
                listOf("Status", "txnId", "responseCode", "txnRef", "ApprovalRefNo").associateWith { k -> runCatching { data?.getStringExtra(k) }.getOrNull() }
            )
            vm.onResult(id, response)
            resultId = id
            mode = MODE_HOME
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            decoding = true
            scope.launch {
                // Throwable (a crafted picture fails the decode with OutOfMemoryError, P2SEC-05), and "decoding" is
                // cleared in a finally so the screen cannot stay stuck on the progress state.
                val text = try {
                    withContext(Dispatchers.IO) {
                        safelyOrNull {
                            val temp = fileStore.newFile(FileStore.Area.TEMP, "img")
                            try {
                                if (!Images.copyUriTo(context, uri, temp)) return@safelyOrNull null
                                val bitmap = Images.loadUpright(temp, 1600) ?: return@safelyOrNull null
                                try { QrDecoder.decodeBitmap(bitmap) ?: "" } finally { bitmap.recycle() }
                            } finally {
                                temp.delete()
                            }
                        }
                    }
                } finally {
                    decoding = false
                }
                when {
                    text == null -> message = "That picture could not be opened."
                    text.isEmpty() -> message = "No QR code was found in that picture."
                    else -> handleScanned(text)
                }
            }
        }
    }

    fun pay() {
        errors = vm.validate(dVpa, dName, dAmount, dNote)
        if (!errors.ok || paying) return
        if (!hasUpiApp(context)) { noApp = true; return }
        paying = true
        scope.launch {
            // If the payment cannot even be prepared, "paying" must not stay set: the Pay button would be dead.
            val prepared = safely("The payment could not be prepared. Please try again.") {
                vm.prepare(dVpa, dName, dAmount, dNote, dMc, dAccountId.ifEmpty { null }, dCategoryId.ifEmpty { null })
            }.let { r -> r.messageOrNull()?.let { message = it }; r.valueOrNull() }
            if (prepared == null) { paying = false; return@launch }
            pendingId = prepared.payment.id
            try {
                payLauncher.launch(Intent.createChooser(upiIntent(prepared.uri), "Pay with"))
            } catch (e: ActivityNotFoundException) {
                pendingId = null
                paying = false
                vm.markNotPaid(prepared.payment.id)
                noApp = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // SecurityException, or anything else the launch throws: nothing was handed to a UPI app, so it is not paid.
                pendingId = null
                paying = false
                vm.markNotPaid(prepared.payment.id)
                message = "The UPI app could not be opened."
            }
        }
    }

    BackHandler(enabled = mode != MODE_HOME) { mode = MODE_HOME }

    when (mode) {
        MODE_SCAN -> ScreenScaffold(title = "Scan UPI QR", onBack = { mode = MODE_HOME }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    CameraPermissionGate("The camera is used only to read the QR code. Nothing is recorded or sent anywhere.") {
                        if (message == null) key(scanSession) {
                            QrScannerView(Modifier.fillMaxSize()) { text -> handleScanned(text); true }
                        }
                    }
                }
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Point the camera at a UPI QR code.", color = AdColors.TextDim)
                    OutlinedButton(onClick = { mode = MODE_HOME; showManual = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("Enter UPI ID manually")
                    }
                }
            }
        }

        MODE_CONFIRM -> ScreenScaffold(title = "Confirm payment", onBack = { mode = MODE_HOME }, snackbar = snackbar) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AdCard {
                    Text("Paying", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                    Text(
                        dName.ifBlank { "Name not given" }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                        color = if (dName.isBlank()) AdColors.Warn else AdColors.Text, modifier = Modifier.testTag("upi_payee_name"),
                    )
                    Text("UPI ID", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim, modifier = Modifier.padding(top = 8.dp))
                    Text(dVpa, style = MaterialTheme.typography.titleLarge, color = AdColors.BlueSoft, modifier = Modifier.testTag("upi_payee_vpa"))
                    if (errors.vpa != null) Text(errors.vpa!!, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall)
                    if (errors.name != null) Text(errors.name!!, color = AdColors.Bad, style = MaterialTheme.typography.bodySmall)
                    if (dName.isBlank()) {
                        Notice(
                            if (dFromQr) "Warning: this QR has no payee name. Check the UPI ID carefully. Your UPI app will show the registered name before you pay."
                            else "No payee name was entered. Check the UPI ID carefully. Your UPI app will show the registered name before you pay."
                        )
                    } else {
                        Text(
                            "The name comes from the ${if (dFromQr) "QR" else "text you typed"}, not from the bank. Your UPI app shows the registered name before you pay.",
                            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
                if (dFixedAmount.isNotEmpty()) Notice("This QR sets the amount to ${money(Money.parse(dFixedAmount) ?: 0)}. It is filled in below. Check it before you pay.")
                if (dAmountUnreadable) Notice("The amount in this QR could not be read. Enter the amount yourself.")
                MoneyInput(dAmount, { dAmount = it }, error = errors.amount)
                Text(
                    "At most ${money(UpiRules.MAX_MINOR)} per payment here. Your UPI app and bank apply their own limits.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
                )
                TextInput(dNote, { dNote = it }, "Note", error = errors.note, maxLength = UpiRules.NOTE_MAX)
                SectionHeader("Log in Finance (optional)")
                if (state.accounts.isEmpty()) {
                    Text("There are no Finance accounts yet. Add one in Finance if you want UPI payments logged as expenses.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                } else {
                    DropdownInput(
                        "Account", listOf("") + state.accounts.map { it.id }, dAccountId, { dAccountId = it },
                        optionLabel = { id -> state.accounts.firstOrNull { it.id == id }?.name ?: "Do not log" },
                    )
                    if (dAccountId.isNotEmpty() && state.categories.isNotEmpty()) {
                        DropdownInput(
                            "Expense category", listOf("") + state.categories.map { it.id }, dCategoryId, { dCategoryId = it },
                            optionLabel = { id -> state.categories.firstOrNull { it.id == id }?.name ?: "No category" },
                        )
                    }
                    Text("An expense is logged only after the payment is reported or marked as paid.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = { pay() }, enabled = !paying, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("upi_pay")) {
                    Text(if (paying) "Opening your UPI app…" else "Pay in your UPI app")
                }
                Text(UPI_PROMISE, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
                Spacer(Modifier.height(24.dp))
            }
        }

        else -> ScreenScaffold(title = "Scan & Pay (UPI)", onBack = onBack, snackbar = snackbar) { padding ->
            if (state.loading) { CenterMessage("Loading…"); return@ScreenScaffold }
            val shown = if (filter == FILTER_ALL) state.payments else state.payments.filter { UpiRules.statusLabel(it.status) == filter }
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = 32.dp),
            ) {
                item {
                    AdCard { Text(UPI_PROMISE, modifier = Modifier.testTag("upi_promise")) }
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { mode = MODE_SCAN; scanSession++ }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("upi_scan")) {
                        Icon(Icons.Filled.QrCodeScanner, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Scan QR")
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { pickLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            enabled = !decoding, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("upi_pick"),
                        ) { Text("Pick QR from gallery") }
                        OutlinedButton(onClick = { showManual = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("upi_manual")) {
                            Text("Enter UPI ID manually")
                        }
                    }
                    if (decoding) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("Reading the picture…", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    SectionHeader("History")
                    if (state.payments.isNotEmpty()) {
                        ChipRow(listOf(FILTER_ALL) + UpiStatus.all.map { UpiRules.statusLabel(it) }.distinct(), filter, { filter = it })
                    }
                }
                if (state.payments.isEmpty()) {
                    item { EmptyState(Icons.Filled.QrCodeScanner, "No payments yet", "Payments you start here are listed with what your UPI app reported.") }
                } else if (shown.isEmpty()) {
                    item { Text("No payments with this status.", color = AdColors.TextDim, modifier = Modifier.padding(vertical = 24.dp)) }
                }
                items(shown, key = { it.id }) { p ->
                    val menu = ArrayList<Pair<String, () -> Unit>>()
                    menu.add("Pay again" to { openConfirm(p.payeeVpa, p.payeeName, p.amountMinor, p.note, "", fromQr = false, unreadable = false, accountId = p.accountId.orEmpty(), categoryId = p.categoryId.orEmpty()) })
                    if (p.status != UpiStatus.SUCCESS) menu.add("Mark as paid" to { vm.markPaid(p.id); Unit })
                    if (p.status != UpiStatus.FAILED) menu.add("Mark as not paid" to { vm.markNotPaid(p.id); Unit })
                    ListRow(
                        title = p.payeeName.ifBlank { p.payeeVpa },
                        subtitle = "${money(p.amountMinor)} · ${Dates.formatDate(p.date)} · ${UpiRules.statusLabel(p.status)}",
                        onClick = { detailId = p.id }, onDelete = { deletingId = p.id }, extraMenu = menu,
                    )
                }
            }
        }
    }

    // ── dialogs ──

    if (showManual) ManualEntryDialog(
        onDismiss = { showManual = false },
        onContinue = { vpa, name -> showManual = false; openConfirm(vpa, name, null, "", "", fromQr = false, unreadable = false) },
    )

    message?.let { text ->
        AlertDialog(
            onDismissRequest = { message = null; scanSession++ }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds(),
            title = { Text("Cannot use this") }, text = { Text(text) },
            confirmButton = { TextButton(onClick = { message = null; scanSession++ }, modifier = Modifier.testTag("dialog_confirm")) { Text("OK") } },
        )
    }

    if (noApp) AlertDialog(
        onDismissRequest = { noApp = false }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds(),
        title = { Text("No UPI app found") },
        text = { Text("AD ONE does not make payments itself. Install a UPI app (for example your bank's app or BHIM), set it up, and try again. Nothing was paid or logged.") },
        confirmButton = { TextButton(onClick = { noApp = false }, modifier = Modifier.testTag("dialog_confirm")) { Text("OK") } },
    )

    state.payments.firstOrNull { it.id == resultId }?.let { p -> ResultDialog(p, logged = p.id in state.loggedIds, vm = vm, onClose = { said ->
        resultId = null
        if (said != null) scope.launch { snackbar.showSnackbar(said) }
    }) }

    state.payments.firstOrNull { it.id == detailId }?.let { p ->
        PaymentDetail(
            p, logged = p.id in state.loggedIds,
            accountName = state.accounts.firstOrNull { it.id == p.accountId }?.name,
            onClose = { detailId = null },
            onPaid = { vm.markPaid(p.id) }, onNotPaid = { vm.markNotPaid(p.id) },
            onPayAgain = {
                detailId = null
                openConfirm(p.payeeVpa, p.payeeName, p.amountMinor, p.note, "", fromQr = false, unreadable = false, accountId = p.accountId.orEmpty(), categoryId = p.categoryId.orEmpty())
            },
            onDelete = { detailId = null; deletingId = p.id },
        )
    }

    state.payments.firstOrNull { it.id == deletingId }?.let { p ->
        val logged = p.id in state.loggedIds
        ConfirmDialog(
            title = "Delete payment record?",
            text = "The record of ${Money.plain(p.amountMinor)} to ${p.payeeName.ifBlank { p.payeeVpa }} will be deleted." +
                (if (logged) " The expense logged for it in Finance will be deleted too." else "") +
                " This does not cancel or refund the payment itself.",
            onConfirm = { vm.delete(p.id); deletingId = null },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun Notice(text: String) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = AdColors.Warn, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = AdColors.Warn, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ManualEntryDialog(onDismiss: () -> Unit, onContinue: (String, String) -> Unit) {
    var vpa by rememberSaveable { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var vpaError by remember { mutableStateOf<String?>(null) }
    FormDialog(
        title = "Enter UPI ID", onDismiss = onDismiss, saveLabel = "Continue",
        onSave = {
            vpaError = UpiRules.validateVpa(vpa)
            if (vpaError == null) onContinue(vpa.trim(), name.trim())
        },
    ) {
        TextInput(vpa, { vpa = it.trim() }, "UPI ID", error = vpaError, keyboardType = KeyboardType.Email, placeholder = "name@bank", maxLength = 320)
        TextInput(name, { name = it }, "Payee name (optional)", maxLength = UpiRules.NAME_MAX)
        Text("AD ONE cannot check who owns a UPI ID. Your UPI app shows the registered name before you pay.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ResultDialog(p: UpiPayment, logged: Boolean, vm: UpiViewModel, onClose: (String?) -> Unit) {
    val who = p.payeeName.ifBlank { p.payeeVpa }
    val amount = money(p.amountMinor)
    when (p.status) {
        UpiStatus.SUCCESS -> AlertDialog(
            onDismissRequest = { onClose(null) }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds(),
            title = { Text("Your UPI app reported success") },
            text = {
                Text(
                    "$amount to $who. " +
                        (if (logged) "It was logged in Finance as an expense. " else if (p.accountId == null) "It was not logged in Finance because no account was chosen. " else "") +
                        "AD ONE cannot check this with your bank. If in doubt, look in your UPI app."
                )
            },
            confirmButton = { TextButton(onClick = { onClose(null) }, modifier = Modifier.testTag("dialog_confirm")) { Text("OK") } },
        )
        UpiStatus.FAILED -> AlertDialog(
            onDismissRequest = { onClose(null) }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds(),
            title = { Text("Your UPI app reported that the payment failed") },
            text = { Text("$amount to $who was not paid, according to your UPI app. Nothing was logged in Finance.") },
            confirmButton = { TextButton(onClick = { onClose(null) }, modifier = Modifier.testTag("dialog_confirm")) { Text("OK") } },
        )
        else -> AlertDialog(
            onDismissRequest = { vm.markUnconfirmed(p.id); onClose(null) }, containerColor = AdColors.Surface2, modifier = Modifier.tagsAsIds(),
            title = { Text("Did the payment go through?") },
            text = { Text("Your UPI app did not report a clear result for $amount to $who. Check your UPI app, then answer. You can also answer later from the history.") },
            confirmButton = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.markUnconfirmed(p.id); onClose("Kept as unconfirmed") }, modifier = Modifier.testTag("upi_result_unsure")) { Text("Not sure") }
                    TextButton(onClick = { vm.markNotPaid(p.id); onClose("Marked as not paid. Nothing was logged.") }, modifier = Modifier.testTag("upi_result_no")) { Text("No") }
                    TextButton(onClick = { vm.markPaid(p.id); onClose(if (p.accountId != null) "Marked as paid and logged in Finance" else "Marked as paid") }, modifier = Modifier.testTag("upi_result_yes")) { Text("Yes") }
                }
            },
        )
    }
}

@Composable
private fun PaymentDetail(
    p: UpiPayment, logged: Boolean, accountName: String?, onClose: () -> Unit,
    onPaid: () -> Unit, onNotPaid: () -> Unit, onPayAgain: () -> Unit, onDelete: () -> Unit,
) {
    FormDialog(title = p.payeeName.ifBlank { p.payeeVpa }, onDismiss = onClose, onSave = onClose, saveLabel = "Close") {
        DetailLine("UPI ID", p.payeeVpa)
        DetailLine("Amount", money(p.amountMinor))
        DetailLine("Date", Dates.formatDateTime(p.createdAt))
        DetailLine("Status", UpiRules.statusLabel(p.status))
        Text(
            when (p.status) {
                UpiStatus.SUCCESS -> "Reported by your UPI app or marked by you. AD ONE cannot check it with your bank."
                UpiStatus.FAILED -> "Reported as failed by your UPI app or marked as not paid by you."
                UpiStatus.UNCONFIRMED -> "Your UPI app gave no clear result. Check it and mark this payment below."
                else -> "AD ONE opened your UPI app but never received a result. Check your UPI app and mark this payment below."
            },
            color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
        )
        if (p.note.isNotBlank()) DetailLine("Note", p.note)
        DetailLine("AD ONE reference", p.txnRef)
        if (p.upiTxnId.isNotBlank()) DetailLine("UPI app reference", p.upiTxnId)
        DetailLine(
            "Finance",
            when {
                logged -> "Logged as an expense" + (accountName?.let { " in $it" } ?: "")
                p.accountId == null -> "Not logged (no account chosen)"
                p.status == UpiStatus.SUCCESS -> "Not logged (the expense or its account was removed in Finance)"
                else -> "Will be logged" + (accountName?.let { " in $it" } ?: "") + " when marked as paid"
            },
        )
        if (p.status != UpiStatus.SUCCESS) OutlinedButton(onClick = onPaid, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("upi_mark_paid")) { Text("Mark as paid") }
        if (p.status != UpiStatus.FAILED) OutlinedButton(onClick = onNotPaid, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("upi_mark_not_paid")) { Text("Mark as not paid") }
        OutlinedButton(onClick = onPayAgain, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Pay again") }
        TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Delete record", color = AdColors.Bad) }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
