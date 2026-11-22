package com.adone.app.feature.vault.autofill

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.VaultItem
import com.adone.app.core.security.AuthRequiredException
import com.adone.app.core.security.KeyInvalidatedException
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.tagsAsIds
import com.adone.app.feature.vault.data.VaultRepository
import com.adone.app.feature.vault.domain.VaultKinds
import com.adone.app.feature.vault.ui.VaultEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest

/** Lock state of the vault as the autofill screens see it, plus the decrypted LOGIN items while it is open. */
internal data class AutofillVaultState(
    val deviceSecure: Boolean = true,
    val unlocked: Boolean = false,
    val loading: Boolean = false,
    val keyInvalidated: Boolean = false,
    val logins: List<VaultEntry> = emptyList(),
)

/**
 * The vault for the autofill screens: the same session, repository and decrypt path as the vault screen
 * ([com.adone.app.feature.vault.ui.VaultViewModel]), reduced to what filling and saving need.
 * Only LOGIN items are ever decrypted here; cards, identities and notes are not touched.
 */
internal open class AutofillVaultViewModel(protected val repo: VaultRepository) : ViewModel() {
    private class Inputs(val secure: Boolean, val unlocked: Boolean, val invalidated: Boolean, val items: List<VaultItem>)

    private val deviceSecure = MutableStateFlow(repo.isDeviceSecure())
    private val keyInvalidated = MutableStateFlow(false)

    /** One line for the user; never contains item content. */
    var notice by mutableStateOf<String?>(null)
        protected set

    /** The unlock prompt opens by itself once per screen, not again after a rotation or a cancelled prompt. */
    var autoPrompted = false

    /** Collected eagerly, like the vault screen: when the session locks, the decrypted list is dropped at once. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<AutofillVaultState> =
        combine(deviceSecure, repo.unlocked, keyInvalidated, repo.observeItems()) { secure, unlocked, invalidated, items ->
            Inputs(secure, unlocked, invalidated, items)
        }.transformLatest { input ->
            if (!input.secure || input.invalidated || !input.unlocked) {
                emit(AutofillVaultState(deviceSecure = input.secure, unlocked = input.secure && input.unlocked, keyInvalidated = input.invalidated))
                return@transformLatest
            }
            val rows = input.items.filter { it.category == VaultKinds.LOGIN }
            if (rows.isNotEmpty()) emit(AutofillVaultState(unlocked = true, loading = true))
            val logins = ArrayList<VaultEntry>(rows.size)
            for (item in rows) {
                val payload = try {
                    repo.decrypt(item)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: AuthRequiredException) {
                    authExpired("The vault locked itself for your security. Unlock to continue.")
                    return@transformLatest
                } catch (e: KeyInvalidatedException) {
                    keyInvalidated.value = true
                    return@transformLatest
                } catch (e: Throwable) {
                    null // unreadable row: left out, exactly as the vault screen lists it as unreadable
                }
                if (payload != null) logins += VaultEntry(item.id, item.category, payload)
            }
            if (!repo.unlocked.value) return@transformLatest // locked while decrypting: the lock emission follows
            emit(
                AutofillVaultState(
                    unlocked = true,
                    logins = logins.sortedWith(compareBy<VaultEntry> { !it.payload.favorite }.thenBy { it.payload.title.lowercase() }),
                )
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, AutofillVaultState(deviceSecure = deviceSecure.value))

    /** The Keystore refused the key (its authentication window is over): lock, so the screen asks again. */
    protected fun authExpired(message: String) {
        repo.lock()
        notice = message
    }

    protected fun keyLost() { keyInvalidated.value = true }

    /** Call from the success callback of the authentication prompt only. */
    fun onAuthenticated() {
        deviceSecure.value = repo.isDeviceSecure()
        notice = null
        repo.onAuthenticated()
    }

    fun touch() = repo.touch()
    fun showNotice(message: String) { notice = message }
}

/**
 * Frame of both autofill screens: a dimmed backdrop over the other app with one AD ONE card in the middle.
 * Tapping the backdrop calls [onBackdropTap]; pass null where a stray tap must not throw work away (saving).
 */
@Composable
internal fun AutofillSheet(title: String, onBackdropTap: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    // AdOneTheme paints the window with the page colour (right for the main app). These two screens float over
    // another app, so the window is made see-through again after every pass; the dimming is drawn below instead.
    val window = (LocalView.current.context as? android.app.Activity)?.window
    SideEffect { window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)) }
    Box(Modifier.fillMaxSize().tagsAsIds(), contentAlignment = Alignment.Center) {
        // The backdrop is a sibling UNDER the card, so taps on the card never reach it.
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim).then(
                if (onBackdropTap == null) Modifier
                else Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClickLabel = "Cancel", onClick = onBackdropTap)
            )
        )
        Surface(
            modifier = Modifier.systemBarsPadding().imePadding().padding(16.dp).widthIn(max = 520.dp).fillMaxWidth().testTag("autofill_sheet"),
            shape = MaterialTheme.shapes.large,
            color = AdColors.Surface1,
            contentColor = AdColors.Text,
            border = BorderStroke(1.dp, AdColors.Hairline),
        ) {
            Column(Modifier.padding(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = AdColors.Blue, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                }
                Spacer(Modifier.height(12.dp))
                content()
            }
        }
    }
}

/** Shows why the vault is not open (with the Unlock button), or [content] once the logins are decrypted. */
@Composable
internal fun ColumnScope.AutofillVaultGate(
    state: AutofillVaultState,
    notice: String?,
    lockedText: String,
    onUnlock: () -> Unit,
    onCancel: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (notice != null) {
        Text(notice, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn)
        Spacer(Modifier.height(8.dp))
    }
    when {
        !state.deviceSecure -> GateMessage(
            "The vault needs a screen lock. Set a PIN, pattern or password in Android settings, then add your logins in AD ONE.", onCancel,
        )
        state.keyInvalidated -> GateMessage(
            "The screen lock of this phone was changed and the vault key is no longer valid. Open the vault in AD ONE to see what can be done.", onCancel,
        )
        !state.unlocked -> {
            Text(lockedText, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                TextButton(onClick = onCancel, modifier = Modifier.testTag("autofill_cancel")) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onUnlock, modifier = Modifier.testTag("autofill_unlock")) { Text("Unlock") }
            }
        }
        state.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), color = AdColors.Blue, strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Text("Decrypting…", color = AdColors.TextDim)
        }
        else -> content()
    }
}

@Composable
private fun ColumnScope.GateMessage(text: String, onCancel: () -> Unit) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = AdColors.TextDim)
    Spacer(Modifier.height(16.dp))
    TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End).testTag("autofill_cancel")) { Text("Close") }
}
