package com.adone.app.feature.capture.ui

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.resilience.CrashGuard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.capture.data.CaptureFailure
import com.adone.app.feature.capture.data.CaptureRepository
import com.adone.app.feature.capture.data.CaptureSaved
import com.adone.app.feature.capture.domain.DueChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Whether the person in front of the phone has shown it is them, for sheets opened while AD ONE's app lock
 * is on. Survives rotation; the activity sets it back to locked whenever the sheet leaves the screen.
 */
class CaptureGate : ViewModel() {
    var unlocked by mutableStateOf(false)
    var autoPrompted = false
    var notice by mutableStateOf<String?>(null)
}

/** State of both capture sheets. Survives rotation, so a copy in progress is not started twice. */
internal class CaptureViewModel(private val repo: CaptureRepository, private val appContext: Context) : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var saved by mutableStateOf<CaptureSaved?>(null)
        private set
    var error by mutableStateOf<String?>(null)

    // What is being typed. Held here so it is still there after rotation and after the lock was shown again.
    var title by mutableStateOf("")
    var text by mutableStateOf("")
    var amount by mutableStateOf("")
    var due by mutableStateOf(DueChoice.NONE)
    var accountId by mutableStateOf<String?>(null)
    var categoryId by mutableStateOf<String?>(null)
    var prefilled = false

    var accounts by mutableStateOf<List<Account>?>(null)
        private set
    var categories by mutableStateOf<List<FinCategory>>(emptyList())
        private set

    /** Text read from a shared text file: null while reading, "" when it could not be read. */
    var fileText by mutableStateOf<String?>(null)
        private set
    private var fileTextRequested = false

    /** Runs one save. A second tap while it runs does nothing. */
    fun run(block: suspend (CaptureRepository) -> CaptureSaved) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                saved = block(repo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CaptureFailure) {
                error = e.message
            } catch (t: Throwable) {
                // Recorded by type and place only; nothing of what was being saved goes into the log.
                CrashGuard.record(appContext, t, "capture", "Quick capture could not save")
                error = "It could not be saved. Please try again."
            } finally {
                busy = false
            }
        }
    }

    fun another() {
        saved = null
        error = null
        title = ""; text = ""; amount = ""; due = DueChoice.NONE
    }

    fun loadFinance() {
        if (accounts != null) return
        viewModelScope.launch {
            try {
                val list = repo.accounts()
                categories = repo.expenseCategories()
                if (accountId == null || list.none { it.id == accountId }) accountId = list.firstOrNull()?.id
                accounts = list
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                CrashGuard.record(appContext, t, "capture", "Accounts could not be read")
                accounts = emptyList()
                error = "Your accounts could not be read. Open Finance to add the expense."
            }
        }
    }

    fun loadFileText(uri: android.net.Uri?) {
        if (fileTextRequested) return
        fileTextRequested = true
        if (uri == null) { fileText = ""; return }
        viewModelScope.launch { fileText = repo.readText(uri).orEmpty() }
    }
}

/**
 * The card both capture sheets are drawn in: centred over the app that is behind, which stays visible but dimmed.
 * Same window handling as the vault's fill sheet (features do not import each other, so it is repeated here).
 */
@Composable
internal fun CaptureSheet(title: String, icon: ImageVector, onBackdropTap: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    // AdOneTheme paints the window with the page colour (right for the main app). This sheet floats over
    // another app, so the window is made see-through again after every pass; the dimming is drawn below instead.
    val window = (LocalView.current.context as? android.app.Activity)?.window
    SideEffect { window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)) }
    Box(Modifier.fillMaxSize().tagsAsIds(), contentAlignment = Alignment.Center) {
        // The backdrop is a sibling UNDER the card, so taps on the card never reach it.
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f)).then(
                if (onBackdropTap == null) Modifier
                else Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Close", onClick = onBackdropTap)
            )
        )
        Surface(
            modifier = Modifier.systemBarsPadding().imePadding().padding(16.dp).widthIn(max = 520.dp).fillMaxWidth().testTag("capture_sheet"),
            shape = MaterialTheme.shapes.large,
            color = AdColors.Surface1,
            contentColor = AdColors.Text,
            border = BorderStroke(1.dp, AdColors.Hairline),
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                }
                Spacer(Modifier.height(12.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
            }
        }
    }
}

/** Shown instead of the sheet's content while AD ONE's app lock has not been answered. */
@Composable
internal fun CaptureLocked(notice: String?, onUnlock: () -> Unit, onCancel: () -> Unit) {
    Text(
        "AD ONE is locked. Confirm it is you with your fingerprint, face or screen lock to continue.",
        style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim,
    )
    if (notice != null) Text(notice, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onCancel, modifier = Modifier.testTag("capture_cancel")) { Text("Cancel") }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onUnlock, modifier = Modifier.testTag("capture_unlock")) { Text("Unlock") }
    }
}

/** Says what was saved and offers to open it. [onAnother] null hides "Add another". */
@Composable
internal fun CaptureDone(saved: CaptureSaved, onOpen: () -> Unit, onDone: () -> Unit, onAnother: (() -> Unit)? = null) {
    Text(
        saved.line, style = MaterialTheme.typography.bodyLarge, color = AdColors.Good,
        modifier = Modifier.testTag("capture_saved").semantics { liveRegion = LiveRegionMode.Polite },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        if (onAnother != null) {
            TextButton(onClick = onAnother, modifier = Modifier.testTag("capture_another")) { Text("Add another") }
            Spacer(Modifier.width(8.dp))
        }
        TextButton(onClick = onOpen, modifier = Modifier.testTag("capture_open")) { Text("Open") }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onDone, modifier = Modifier.testTag("capture_done")) { Text("Done") }
    }
}

@Composable
internal fun CaptureError(text: String?) {
    if (text != null) {
        Text(
            text, style = MaterialTheme.typography.bodySmall, color = AdColors.Bad,
            modifier = Modifier.testTag("capture_error").semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
