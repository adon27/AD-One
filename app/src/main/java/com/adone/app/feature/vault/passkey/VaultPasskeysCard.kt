package com.adone.app.feature.vault.passkey

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.ListRow
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.feature.vault.data.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

internal class PasskeyListViewModel(private val repo: VaultRepository, private val store: PasskeyStore) : ViewModel() {
    /** The decrypted passkeys while the vault is open; dropped the moment it locks (collected eagerly for that reason). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val list: StateFlow<PasskeyList> = combine(repo.unlocked, repo.observeItems()) { unlocked, items -> unlocked to items }
        .transformLatest { (unlocked, items) ->
            if (!unlocked) {
                emit(EMPTY)
                return@transformLatest
            }
            val read = try {
                store.decryptAll(items)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Key window over or key lost: the vault screen around this card shows that state and what to do.
                EMPTY
            }
            if (repo.unlocked.value) emit(read)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, EMPTY)

    fun touch() = repo.touch()

    fun delete(id: String) {
        repo.touch()
        viewModelScope.launch {
            try {
                store.delete(id)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // The row stays listed; the user can try again.
            }
        }
    }

    private companion object {
        val EMPTY = PasskeyList(emptyList(), 0)
    }
}

private enum class ProviderStatus { ON, OFF, UNKNOWN }

private fun providerStatus(context: Context): ProviderStatus = try {
    val manager = context.getSystemService(android.credentials.CredentialManager::class.java)
    when {
        manager == null -> ProviderStatus.UNKNOWN
        manager.isEnabledCredentialProviderService(ComponentName(context, AdOnePasskeyService::class.java)) -> ProviderStatus.ON
        else -> ProviderStatus.OFF
    }
} catch (t: Throwable) {
    ProviderStatus.UNKNOWN
}

/**
 * Vault list card: the passkeys kept in the vault, and whether Android offers AD ONE when a site asks for one.
 * Shown only inside the unlocked vault. A passkey can be deleted here but never revealed, copied or exported.
 */
@Composable
fun VaultPasskeysCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val vm = adViewModel { val repo = VaultRepository(it); PasskeyListViewModel(repo, PasskeyStore(repo, PasskeyIndex(it.appContext))) }
    val list by vm.list.collectState()
    var status by remember { mutableStateOf(providerStatus(context)) }
    var problem by remember { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    // Switched on in Android settings, so it is read again every time the user comes back.
    LifecycleResumeEffect(Unit) {
        status = providerStatus(context)
        onPauseOrDispose { }
    }

    AdCard(modifier.testTag("vault_passkeys")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Passkeys", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                when (status) {
                    ProviderStatus.ON -> "On"
                    ProviderStatus.OFF -> "Off"
                    ProviderStatus.UNKNOWN -> "Check settings"
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (status == ProviderStatus.ON) AdColors.Good else AdColors.TextDim,
                modifier = Modifier.testTag("vault_passkeys_status"),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Sign in to websites and apps without a password. A passkey is made on this phone, kept in your vault, and used only after " +
                "you unlock with your fingerprint, face or screen lock. It works only on the real site it was made for.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        if (status != ProviderStatus.ON) {
            Spacer(Modifier.height(4.dp))
            Text(
                "To use it, switch on \"AD ONE vault\" in Android Settings > Passwords, passkeys and accounts. Then choose AD ONE when a site offers to create a passkey.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
        }
        problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn) }
        Spacer(Modifier.height(8.dp))
        val open = {
            problem = null
            vm.touch()
            // Opens Android's passkey provider settings. Leaving the app locks the vault.
            val opened = listOf(
                Intent(Settings.ACTION_CREDENTIAL_PROVIDER, Uri.parse("package:" + context.packageName)),
                Intent(Settings.ACTION_SETTINGS),
            ).any { intent ->
                try {
                    context.startActivity(intent); true
                } catch (t: Throwable) {
                    false
                }
            }
            if (!opened) problem = "Android settings could not be opened from here. Look for \"Passwords, passkeys and accounts\" in Settings."
        }
        if (status == ProviderStatus.ON) {
            OutlinedButton(onClick = open, modifier = Modifier.testTag("vault_passkey_settings")) { Text("Passkey settings") }
        } else {
            Button(onClick = open, modifier = Modifier.testTag("vault_passkey_settings")) { Text("Open passkey settings") }
        }

        if (list.passkeys.isNotEmpty() || list.unreadable > 0) Spacer(Modifier.height(8.dp))
        val dates = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
        for (passkey in list.passkeys.sortedWith(compareBy({ it.record.rpId }, { it.record.userName.lowercase() }))) {
            val r = passkey.record
            val created = if (r.createdAt > 0) "created " + dates.format(Date(r.createdAt)) else ""
            ListRow(
                title = r.rpId,
                subtitle = listOf(r.userName.ifEmpty { r.displayName }, created).filter { it.isNotEmpty() }.joinToString(" · "),
                leading = { Icon(Icons.Filled.Key, contentDescription = null, tint = AdColors.Blue) },
                onDelete = { vm.touch(); deleteId = passkey.id },
                modifier = Modifier.testTag("passkey_row"),
            )
        }
        if (list.unreadable > 0) {
            Text(
                "${list.unreadable} passkey(s) cannot be read with the current vault key.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.Warn,
            )
        }
    }

    list.passkeys.firstOrNull { it.id == deleteId }?.let { passkey ->
        val who = passkey.record.userName.ifEmpty { passkey.record.displayName }
        ConfirmDialog(
            title = "Delete this passkey?",
            text = "The passkey for ${passkey.record.rpId}" + (if (who.isNotEmpty()) " ($who)" else "") +
                " will be removed from this phone. You will not be able to sign in with it again. " +
                "Make sure you have another way into the account, and remove the passkey in the site's own settings too.",
            onConfirm = { deleteId = null; vm.delete(passkey.id) },
            onDismiss = { deleteId = null },
        )
    }
}
