package com.adone.app.feature.vault.autofill

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors

private enum class AutofillStatus { ON, OFF, UNAVAILABLE }

private fun autofillStatus(context: Context): AutofillStatus = try {
    val manager = context.getSystemService(AutofillManager::class.java)
    when {
        manager == null || !manager.isAutofillSupported -> AutofillStatus.UNAVAILABLE
        manager.hasEnabledAutofillServices() -> AutofillStatus.ON
        else -> AutofillStatus.OFF
    }
} catch (t: Throwable) {
    AutofillStatus.UNAVAILABLE
}

/**
 * Vault list card: whether AD ONE is the phone's autofill service, with the one control that changes it.
 * Turning it on is done by the user in Android's own settings screen; AD ONE cannot switch itself on.
 */
@Composable
fun VaultAutofillCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var status by remember { mutableStateOf(autofillStatus(context)) }
    var problem by remember { mutableStateOf<String?>(null) }
    // The choice is made in Android settings, so it is read again every time the user comes back.
    LifecycleResumeEffect(Unit) {
        status = autofillStatus(context)
        onPauseOrDispose { }
    }
    AdCard(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Autofill", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(
                when (status) {
                    AutofillStatus.ON -> "On"
                    AutofillStatus.OFF -> "Off"
                    AutofillStatus.UNAVAILABLE -> "Not available"
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (status == AutofillStatus.ON) AdColors.Good else AdColors.TextDim,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Fills your saved usernames and passwords into other apps and browsers, and offers to save new logins after you sign in. " +
                "You unlock the vault each time, and AD ONE only suggests logins saved for that website or linked to that app.",
            style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
        )
        problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = AdColors.Warn) }
        Spacer(Modifier.height(8.dp))
        when (status) {
            AutofillStatus.OFF -> Button(
                onClick = {
                    problem = null
                    try {
                        // Opens Android's "choose autofill service" screen with AD ONE preselected. Leaving the app locks the vault.
                        context.startActivity(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:" + context.packageName)))
                    } catch (e: ActivityNotFoundException) {
                        problem = "This phone has no autofill settings screen. Look for \"Autofill service\" in Android settings."
                    } catch (e: SecurityException) {
                        problem = "Android did not open the autofill settings. Look for \"Autofill service\" in Android settings."
                    }
                },
                modifier = Modifier.testTag("vault_autofill"),
            ) { Text("Turn on autofill") }
            AutofillStatus.ON -> OutlinedButton(
                onClick = {
                    problem = null
                    try {
                        context.getSystemService(AutofillManager::class.java)?.disableAutofillServices()
                    } catch (t: Throwable) {
                        problem = "Autofill could not be turned off here. Change \"Autofill service\" in Android settings."
                    }
                    status = autofillStatus(context)
                },
                modifier = Modifier.testTag("vault_autofill"),
            ) { Text("Turn off autofill") }
            AutofillStatus.UNAVAILABLE -> Text("Autofill is not available on this phone or for this user.", style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
        }
    }
}
