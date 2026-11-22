package com.adone.app.feature.ittools.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.SecureScreen
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.enterStagger
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.ittools.domain.JsonTool
import com.adone.app.feature.ittools.domain.JwtTool
import kotlinx.coroutines.delay
import java.time.ZoneId

/**
 * Keeps the token, the secret and the key in memory only, so they survive a rotation but are never written to
 * saved state or storage, and are gone when the screen is left.
 */
internal class JwtViewModel : ViewModel() {
    var token by mutableStateOf("")
    var secret by mutableStateOf("")
    var pem by mutableStateOf("")
    /** Verdict of the last public-key check and the token it was made for. */
    var keyCheck by mutableStateOf<Pair<String, JwtTool.KeyCheck>?>(null)

    fun clear() { token = ""; secret = ""; pem = ""; keyCheck = null }
    override fun onCleared() { clear(); super.onCleared() }
}

@Composable
fun JwtScreen(onBack: () -> Unit) {
    // Tokens are credentials: keep them out of screenshots, recordings and the recent-apps preview.
    SecureScreen()
    val vm = adViewModel { JwtViewModel() }
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)
    val zone = remember { safelyOrNull { ZoneId.systemDefault() } ?: ZoneId.of("UTC") }
    // "valid for 4 min" must not go stale while the screen is open.
    val now by produceState(System.currentTimeMillis() / 1000) { while (true) { delay(5_000); value = System.currentTimeMillis() / 1000 } }

    ItScreen("JWT decoder", onBack, snackbar) {
        ItInput(vm.token, { vm.token = it.trim(); vm.keyCheck = null }, "Token", tag = "it_jwt_input", lines = 4, maxLength = JwtTool.MAX_CHARS, placeholder = "eyJhbGciOi…")
        ItNote("Decoded on this phone. The token is never sent anywhere, never saved, and this screen cannot be captured.")
        val decoded = remember(vm.token) { if (vm.token.isEmpty()) null else JwtTool.decode(vm.token) }
        when (decoded) {
            null -> Unit
            is JwtTool.Decoded.Error -> ItStatus(decoded.message, Tone.BAD, tag = "it_jwt_error")
            is JwtTool.Decoded.Ok -> {
                val p = decoded.parts
                val headerJson = remember(p) { JsonTool.pretty(p.header) }
                val payloadJson = remember(p) { p.payload?.let { JsonTool.pretty(it) } ?: p.payloadText }
                SectionHeader("Header")
                ItOutput(headerJson, Modifier.enterStagger(0, key = p.alg), tag = "it_jwt_header")
                SectionHeader("Payload")
                ItOutput(payloadJson, Modifier.enterStagger(1, key = p.alg), tag = "it_jwt_payload")

                val claims = remember(p, now) { JwtTool.claims(p, now, zone) }
                if (claims.isNotEmpty()) {
                    SectionHeader("Claims")
                    AdCard(Modifier.enterStagger(2, key = p.alg).testTag("it_jwt_claims")) {
                        claims.forEachIndexed { i, c ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                                Text(c.name + if (c.meaning.isEmpty()) "" else "  ·  " + c.meaning, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
                                Text(c.value, fontFamily = Mono, fontSize = 14.sp, color = AdColors.Text)
                            }
                            if (i < claims.lastIndex) Spacer(Modifier.height(2.dp))
                        }
                    }
                }

                SectionHeader("What to know about this token")
                val warnings = remember(p, now / 30) { JwtTool.warnings(p, now) }
                warnings.forEachIndexed { i, w ->
                    val serious = w.contains("NOT signed") || w.contains("expired") || w.contains("not valid yet") || w.contains("must reject")
                    ItStatus(w, if (serious) Tone.BAD else if (i == warnings.lastIndex) Tone.INFO else Tone.WARN)
                }

                SectionHeader("Check the signature")
                when {
                    p.alg.equals("none", ignoreCase = true) || p.alg.isEmpty() -> ItNote("There is no signature to check.")
                    p.alg.startsWith("HS") -> {
                        ItInput(vm.secret, { vm.secret = it }, "Shared secret", tag = "it_jwt_secret", password = true, maxLength = 4096, paste = false)
                        if (vm.secret.isNotEmpty()) {
                            // Checked as typed: a keyed hash of a few hundred bytes takes microseconds.
                            when (remember(p, vm.secret) { safelyOrNull { JwtTool.verifyHmac(p, vm.secret.toByteArray(Charsets.UTF_8)) } }) {
                                true -> ItStatus("Signature valid: the token was signed with this secret and has not been changed.", Tone.GOOD, tag = "it_jwt_verdict")
                                false -> ItStatus("Signature does NOT match this secret. Either the secret is different or the token was changed.", Tone.BAD, tag = "it_jwt_verdict")
                                null -> ItStatus("${p.alg} cannot be checked on this phone.", Tone.WARN, tag = "it_jwt_verdict")
                            }
                            ItNote("The secret is used as the text you typed (UTF-8). If the server stores it Base64-encoded, this check will not match.")
                        }
                    }
                    else -> {
                        ItInput(vm.pem, { vm.pem = it; vm.keyCheck = null }, "Public key or certificate (PEM)", tag = "it_jwt_key", lines = 4, maxLength = 20_000, placeholder = "-----BEGIN PUBLIC KEY-----")
                        ItRun("Check signature", "jwt", Icons.Filled.VerifiedUser, {
                            vm.keyCheck = vm.token to (safelyOrNull { JwtTool.verifyPublicKey(p, vm.pem) } ?: JwtTool.KeyCheck.Problem("The key could not be used."))
                        }, enabled = vm.pem.isNotBlank())
                        vm.keyCheck?.takeIf { it.first == vm.token }?.second?.let { check ->
                            when (check) {
                                is JwtTool.KeyCheck.Problem -> ItStatus(check.message, Tone.WARN, tag = "it_jwt_verdict")
                                is JwtTool.KeyCheck.Result ->
                                    if (check.valid) ItStatus("Signature valid for this key (${check.keyInfo}).", Tone.GOOD, tag = "it_jwt_verdict")
                                    else ItStatus("Signature does NOT verify with this key (${check.keyInfo}). The token was changed or signed with another key.", Tone.BAD, tag = "it_jwt_verdict")
                            }
                        }
                        ItNote("Only ever paste a PUBLIC key here. RS256/384/512, PS256/384/512 and ES256/384/512 are supported.")
                    }
                }
                ItActions("jwt", { "Header:\n$headerJson\n\nPayload:\n$payloadJson" }, notify, sensitive = true, onPaste = { vm.token = it.trim(); vm.keyCheck = null }, onClear = { vm.clear() }, pasteMax = JwtTool.MAX_CHARS)
            }
        }
        if (decoded !is JwtTool.Decoded.Ok) ItActions("jwt", { "" }, notify, onPaste = { vm.token = it.trim(); vm.keyCheck = null }, onClear = { vm.clear() }, pasteMax = JwtTool.MAX_CHARS)
    }
}
