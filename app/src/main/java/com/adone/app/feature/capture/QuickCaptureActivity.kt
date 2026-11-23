package com.adone.app.feature.capture

import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.di.AppContainer
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.DropdownInput
import com.adone.app.core.ui.MoneyInput
import com.adone.app.core.ui.Routes
import com.adone.app.core.ui.TextInput
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.util.Dates
import com.adone.app.feature.capture.data.CaptureRepository
import com.adone.app.feature.capture.domain.CaptureAmounts
import com.adone.app.feature.capture.domain.CaptureLimits
import com.adone.app.feature.capture.domain.DueChoice
import com.adone.app.feature.capture.domain.QuickKind
import com.adone.app.feature.capture.ui.CaptureDone
import com.adone.app.feature.capture.ui.CaptureError
import com.adone.app.feature.capture.ui.CaptureViewModel

/**
 * One field and a Save button, opened by a Quick Settings tile or the Quick add widget with the action
 * `com.adone.app.action.QUICK_CAPTURE` and the extra `kind` = task | expense | note | voice.
 *
 * It is never shown on top of the lock screen. Started while the phone is locked, it asks Android to unlock
 * first (the user's fingerprint, face or screen lock) and stays empty until that has happened; if the user
 * backs out, it closes. AD ONE's own app lock is asked on top of that when it is on, and "voice" only
 * forwards to the recorder through the main screen.
 */
class QuickCaptureActivity : CaptureBaseActivity() {
    private var phoneUnlocked by mutableStateOf(false)

    override fun onReady(c: AppContainer) {
        val kind = QuickKind.of(runCatching { intent?.getStringExtra(QuickKind.EXTRA_KIND) }.getOrNull())
        if (kind == null) {
            close()
            return
        }
        whenPhoneUnlocked {
            if (kind == QuickKind.VOICE) open(Routes.RECORDER) else phoneUnlocked = true
        }
        if (kind == QuickKind.VOICE) return
        val icon = when (kind) {
            QuickKind.TASK -> Icons.Filled.TaskAlt
            QuickKind.EXPENSE -> Icons.Filled.AccountBalanceWallet
            QuickKind.NOTE -> Icons.Filled.EditNote
            QuickKind.VOICE -> Icons.Filled.Mic
        }
        setContent {
            Sheet(c, kind.title, icon, ready = phoneUnlocked) { Form(kind) }
        }
    }

    /** Runs [then] at once when the phone is unlocked, otherwise after the user has unlocked it. Closes when they do not. */
    private fun whenPhoneUnlocked(then: () -> Unit) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard == null || !keyguard.isKeyguardLocked) {
            then()
            return
        }
        val callback = object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                if (isFinishing || isDestroyed) return
                try {
                    then()
                } catch (t: Throwable) {
                    CrashGuard.record(this@QuickCaptureActivity, t, "capture", "Quick capture could not continue after unlocking")
                    close()
                }
            }
            override fun onDismissCancelled() = close()
            override fun onDismissError() = close("Unlock your phone, then try again.")
        }
        // Asked once this start-up message has finished, so Android already knows the window it belongs to.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            try {
                if (!isFinishing && !isDestroyed) keyguard.requestDismissKeyguard(this, callback)
            } catch (t: Throwable) {
                CrashGuard.record(this, t, "capture", "The unlock screen could not be requested")
                close("Unlock your phone, then try again.")
            }
        }
    }

    @Composable
    private fun ColumnScope.Form(kind: QuickKind) {
        val vm = adViewModel { CaptureViewModel(CaptureRepository(it), it.appContext) }
        var fieldError by remember { mutableStateOf<String?>(null) }
        val focus = remember { FocusRequester() }

        val saved = vm.saved
        if (saved != null) {
            CaptureDone(saved, onOpen = { open(saved.route) }, onDone = { close() }, onAnother = { fieldError = null; vm.another() })
            return
        }

        var canSave = true
        when (kind) {
            QuickKind.TASK -> {
                TextInput(vm.title, { vm.title = it; fieldError = null }, "Task", error = fieldError, maxLength = CaptureLimits.TASK_TITLE, modifier = Modifier.focusRequester(focus))
                ChipRow(DueChoice.entries, vm.due, { vm.due = it }, label = { it.label })
            }
            QuickKind.NOTE -> TextInput(
                vm.text, { vm.text = it; fieldError = null }, "Note", error = fieldError, singleLine = false, minLines = 3,
                maxLength = CaptureLimits.NOTE_CONTENT, modifier = Modifier.focusRequester(focus),
            )
            QuickKind.EXPENSE -> {
                LaunchedEffect(Unit) { vm.loadFinance() }
                val accounts = vm.accounts
                when {
                    accounts == null -> { canSave = false; Text("Loading…", color = AdColors.TextDim) }
                    accounts.isEmpty() -> {
                        canSave = false
                        Text("Add an account in Finance first. After that you can record expenses from here.", color = AdColors.TextDim, modifier = Modifier.testTag("capture_no_accounts"))
                    }
                    else -> {
                        MoneyInput(vm.amount, { vm.amount = it; fieldError = null }, error = fieldError, modifier = Modifier.focusRequester(focus))
                        TextInput(vm.text, { vm.text = it }, "Note", maxLength = CaptureLimits.EXPENSE_NOTE, placeholder = "What was it for?")
                        DropdownInput<Account>("Account", accounts, accounts.firstOrNull { it.id == vm.accountId }, { vm.accountId = it.id }, optionLabel = { it.name })
                        if (vm.categories.isNotEmpty()) {
                            DropdownInput<FinCategory?>(
                                "Category", listOf<FinCategory?>(null) + vm.categories, vm.categories.firstOrNull { it.id == vm.categoryId },
                                { vm.categoryId = it?.id }, optionLabel = { it?.name ?: "No category" },
                            )
                        }
                    }
                }
            }
            QuickKind.VOICE -> canSave = false
        }
        // The keyboard is up as soon as the sheet is: this is meant to take two seconds.
        LaunchedEffect(canSave) { if (canSave) runCatching { focus.requestFocus() } }

        CaptureError(vm.error)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { close() }, modifier = Modifier.testTag("capture_cancel")) { Text("Cancel") }
            Spacer(Modifier.width(8.dp))
            if (canSave) {
                Button(onClick = { fieldError = save(vm, kind) }, enabled = !vm.busy, modifier = Modifier.testTag("capture_save")) { Text(if (vm.busy) "Saving…" else "Save") }
            } else if (kind == QuickKind.EXPENSE && vm.accounts?.isEmpty() == true) {
                Button(onClick = { open(Routes.FINANCE) }, modifier = Modifier.testTag("capture_open_finance")) { Text("Open Finance") }
            }
        }
    }

    /** Checks the field and starts the save. Returns the message for the field when it is not valid. */
    private fun save(vm: CaptureViewModel, kind: QuickKind): String? {
        when (kind) {
            QuickKind.TASK -> {
                val title = vm.title
                if (title.isBlank()) return "Type what needs doing"
                val due = vm.due.day(Dates.today())
                vm.run { it.saveTask(title, "", due) }
            }
            QuickKind.NOTE -> {
                val text = vm.text
                if (text.isBlank()) return "Type the note"
                vm.run { it.saveNote("", text) }
            }
            QuickKind.EXPENSE -> {
                CaptureAmounts.error(vm.amount)?.let { return it }
                val minor = CaptureAmounts.parse(vm.amount) ?: return "Enter a valid amount, e.g. 1250.50"
                val account = vm.accountId
                if (account == null) {
                    vm.error = "Pick an account."
                    return null
                }
                val note = vm.text
                val category = vm.categoryId
                vm.run { it.saveExpense(minor, note, account, category) }
            }
            QuickKind.VOICE -> Unit
        }
        return null
    }

    companion object {
        /** The explicit intent every in-app caller should use (tiles; the widget fires the same action and extra). */
        fun intent(context: Context, kind: QuickKind): Intent =
            Intent(QuickKind.ACTION).setClass(context, QuickCaptureActivity::class.java).putExtra(QuickKind.EXTRA_KIND, kind.key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}

/**
 * Quick Settings tiles: a tap opens the quick capture sheet for one kind. On a locked phone Android asks
 * for the unlock first ([unlockAndRun]); the sheet is never drawn over the lock screen.
 */
abstract class CaptureTileService(private val kind: QuickKind, private val requestCode: Int) : TileService() {
    override fun onStartListening() {
        try {
            qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
        } catch (t: Throwable) {
            // A tile that cannot refresh still works when tapped.
        }
    }

    override fun onClick() {
        try {
            val launch = Runnable {
                try {
                    val pending = PendingIntent.getActivity(
                        this, requestCode, QuickCaptureActivity.intent(this, kind),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    startActivityAndCollapse(pending)
                } catch (t: Throwable) {
                    CrashGuard.record(this, t, "capture", "A Quick Settings tile could not open the sheet")
                }
            }
            if (isLocked) unlockAndRun(launch) else launch.run()
        } catch (t: Throwable) {
            CrashGuard.record(this, t, "capture", "A Quick Settings tile could not open the sheet")
        }
    }
}

class TaskTileService : CaptureTileService(QuickKind.TASK, 7101)
class ExpenseTileService : CaptureTileService(QuickKind.EXPENSE, 7102)
class NoteTileService : CaptureTileService(QuickKind.NOTE, 7103)
