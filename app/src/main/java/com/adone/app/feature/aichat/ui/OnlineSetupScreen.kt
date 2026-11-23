package com.adone.app.feature.aichat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.BuildConfig
import com.adone.app.core.di.AppContainer
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.selectedChipColors
import com.adone.app.feature.aichat.data.AiChatPrefs
import com.adone.app.feature.aichat.data.OnlineClient
import com.adone.app.feature.aichat.data.TestResult
import com.adone.app.feature.aichat.domain.BaseUrlCheck
import com.adone.app.feature.aichat.domain.BaseUrls
import com.adone.app.feature.aichat.domain.Engine
import com.adone.app.feature.aichat.domain.Providers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class OnlineViewModel(c: AppContainer) : ViewModel() {
    private val prefs = AiChatPrefs(c.appContext, c.prefsCrypto)
    private val client = OnlineClient()

    var providerId by mutableStateOf(prefs.providerId)
        private set
    var baseUrl by mutableStateOf(prefs.baseUrl(providerId))
    var model by mutableStateOf(prefs.model(providerId))
    /** Only what the user is typing now; a saved key is never read back into the screen. */
    var newKey by mutableStateOf("")
    var keySaved by mutableStateOf(prefs.hasKey(providerId))
        private set
    var baseError by mutableStateOf<String?>(null)
        private set
    var testing by mutableStateOf(false)
        private set
    var result by mutableStateOf<String?>(null)
        private set
    var models by mutableStateOf<List<String>>(emptyList())
        private set
    var useOnline by mutableStateOf(prefs.defaultEngine == Engine.ONLINE)
        private set
    var notice by mutableStateOf<String?>(null)

    private var testJob: Job? = null

    fun selectProvider(id: String) {
        testJob?.cancel()
        providerId = Providers.byId(id).id
        prefs.providerId = providerId
        baseUrl = prefs.baseUrl(providerId)
        model = prefs.model(providerId)
        keySaved = prefs.hasKey(providerId)
        newKey = ""
        baseError = null; result = null; models = emptyList()
    }

    /** Saves URL, model and (when typed) the key. Returns false when the URL is not acceptable. */
    fun save(): Boolean {
        when (val check = BaseUrls.check(baseUrl, allowLocalHttp = BuildConfig.DEBUG)) {
            is BaseUrlCheck.Bad -> { baseError = check.message; return false }
            is BaseUrlCheck.Ok -> { baseError = null; baseUrl = check.url }
        }
        prefs.saveEndpoint(providerId, baseUrl, model)
        if (newKey.isNotBlank()) {
            try {
                prefs.saveKey(providerId, newKey)
                keySaved = true
                newKey = ""
            } catch (t: Throwable) {
                notice = "The key could not be stored securely on this phone."
                return false
            }
        }
        return true
    }

    fun removeKey() {
        prefs.forgetKey(providerId)
        keySaved = false
        notice = "The API key was removed from this phone."
    }

    fun changeUseOnline(v: Boolean) {
        useOnline = v
        prefs.defaultEngine = if (v) Engine.ONLINE else Engine.LOCAL
    }

    fun test() {
        if (!save()) return
        val preset = Providers.byId(providerId)
        testJob?.cancel()
        testing = true; result = null; models = emptyList()
        testJob = viewModelScope.launch {
            val r = client.test(baseUrl, prefs.key(providerId), model, preset.listsModels)
            testing = false
            when (r) {
                is TestResult.Ok -> {
                    models = r.models
                    val apertus = r.models.filter { it.contains("apertus", ignoreCase = true) }
                    result = when {
                        r.models.isEmpty() -> "Connected. The provider answered a 1-token test request."
                        apertus.isEmpty() -> "Connected. ${r.models.size} models listed, none named Apertus."
                        else -> "Connected. Apertus models: ${apertus.size}. Tap one to use it."
                    }
                }
                is TestResult.Failed -> result = r.error.message
            }
        }
    }
}

@Composable
fun OnlineSetupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm = adViewModel { OnlineViewModel(it) }
    val snackbar = remember { SnackbarHostState() }
    val preset = Providers.byId(vm.providerId)

    LaunchedEffect(vm.notice) {
        val text = vm.notice ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.notice = null
    }

    ScreenScaffold(title = "Online (your own key)", onBack = onBack, snackbar = snackbar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AdCard {
                Text("Optional", style = MaterialTheme.typography.titleSmall)
                Text(ONLINE_NOTICE, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            }
            Row(Modifier.fillMaxWidth()) {
                Text("Use online for new chats", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(top = 12.dp))
                androidx.compose.material3.Switch(checked = vm.useOnline, onCheckedChange = vm::changeUseOnline, modifier = Modifier.testTag("aichat_use_online"))
            }

            SectionHeader("Provider")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in Providers.ALL) {
                    FilterChip(
                        selected = p.id == vm.providerId,
                        onClick = { vm.selectProvider(p.id) },
                        label = { Text(p.name) },
                        colors = selectedChipColors(),
                        modifier = Modifier.testTag("aichat_provider_${p.id}"),
                    )
                }
            }
            if (preset.note.isNotEmpty()) Text(preset.note, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim)
            if (preset.docsUrl.isNotEmpty()) {
                TextButton(onClick = { if (!ChatActions.open(context, preset.docsUrl)) vm.notice = "No browser could open the page." }) {
                    Text("Provider API documentation")
                }
            }

            OutlinedTextField(
                value = vm.baseUrl,
                onValueChange = { if (it.length <= BaseUrls.MAX_LENGTH) vm.baseUrl = it },
                label = { Text("Base URL") },
                placeholder = { Text("https://…/v1") },
                singleLine = true,
                isError = vm.baseError != null,
                supportingText = vm.baseError?.let { { Text(it, color = AdColors.Bad) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().testTag("aichat_base_url"),
            )
            OutlinedTextField(
                value = vm.model,
                onValueChange = { if (it.length <= 200) vm.model = it },
                label = { Text("Model id") },
                placeholder = { Text("As written in the provider's model list") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().testTag("aichat_model"),
            )
            val suggestions = (preset.models + vm.models.filter { it.contains("apertus", ignoreCase = true) }).distinct()
            if (suggestions.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in suggestions) {
                        FilterChip(selected = m == vm.model, onClick = { vm.model = m }, label = { Text(m) }, colors = selectedChipColors())
                    }
                }
            }

            OutlinedTextField(
                value = vm.newKey,
                onValueChange = { if (it.length <= 400) vm.newKey = it.trim() },
                label = { Text(if (vm.keySaved) "Replace API key" else "API key") },
                placeholder = { Text(if (vm.keySaved) "A key is saved (hidden)" else "Paste your key") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                supportingText = { Text("Stored encrypted with this phone's Keystore. Never shown again, never backed up.") },
                modifier = Modifier.fillMaxWidth().testTag("aichat_key"),
            )
            if (vm.keySaved) TextButton(onClick = vm::removeKey) { Text("Remove saved key", color = AdColors.Bad) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { if (vm.save()) vm.notice = "Saved." }) { Text("Save") }
                OutlinedButton(onClick = vm::test, enabled = !vm.testing, modifier = Modifier.testTag("aichat_test")) { Text("Test connection") }
                if (vm.testing) CircularProgressIndicator(Modifier.padding(top = 8.dp).height(20.dp))
            }
            vm.result?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text(
                if (preset.listsModels) "Test connection lists the provider's models (GET /models). It does not send a chat message."
                else "This provider does not document a model list, so the test sends one tiny request (1 token), which may be billed.",
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim,
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}
