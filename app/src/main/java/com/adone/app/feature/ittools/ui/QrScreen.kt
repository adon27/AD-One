package com.adone.app.feature.ittools.ui

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.LocalAppContainer
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.ui.ShimmerBlock
import com.adone.app.core.ui.SwitchRow
import com.adone.app.core.util.safelyOrNull
import com.adone.app.feature.ittools.data.ItRepository
import com.adone.app.feature.ittools.domain.QrPayloads
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object QrRender {
    /**
     * Dark modules on white whatever the app's theme: scanners expect that polarity, and a light-on-dark code fails
     * on many of them. The four-module margin is the quiet zone the standard requires.
     * Null when the text does not fit in a QR code at this error-correction level.
     */
    fun render(text: String, level: String, sizePx: Int): Bitmap? = safelyOrNull {
        val ec = when (level) { "L" -> ErrorCorrectionLevel.L; "Q" -> ErrorCorrectionLevel.Q; "H" -> ErrorCorrectionLevel.H; else -> ErrorCorrectionLevel.M }
        val hints = mapOf(EncodeHintType.CHARACTER_SET to "UTF-8", EncodeHintType.ERROR_CORRECTION to ec, EncodeHintType.MARGIN to 4)
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) pixels[row + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(pixels, 0, w, 0, 0, w, h) }
    }
}

private val QR_KINDS = listOf("Text", "Link", "Wi-Fi", "Contact", "Email", "SMS", "Phone", "Location", "UPI")

@Composable
fun QrScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val container = LocalAppContainer.current
    val repo = remember(container) { ItRepository(container) }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val notify = rememberNotify(snackbar)

    var kind by rememberSaveable { mutableStateOf("Text") }
    var level by rememberSaveable { mutableStateOf("M") }
    var size by rememberSaveable { mutableStateOf(768) }
    // One set of fields per kind; a..i are reused so switching kind keeps what was typed for each.
    var text by rememberSaveable { mutableStateOf("") }
    var link by rememberSaveable { mutableStateOf("") }
    var ssid by rememberSaveable { mutableStateOf("") }
    var wifiPassword by remember { mutableStateOf("") } // a secret: not written to saved state
    var security by rememberSaveable { mutableStateOf("WPA") }
    var hidden by rememberSaveable { mutableStateOf(false) }
    var first by rememberSaveable { mutableStateOf("") }
    var last by rememberSaveable { mutableStateOf("") }
    var org by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var website by rememberSaveable { mutableStateOf("") }
    var subject by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var lat by rememberSaveable { mutableStateOf("") }
    var lng by rememberSaveable { mutableStateOf("") }
    var vpa by rememberSaveable { mutableStateOf("") }
    var payee by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }

    val payload: String? = when (kind) {
        "Text" -> text.takeIf { it.isNotEmpty() }
        "Link" -> QrPayloads.url(link)
        "Wi-Fi" -> QrPayloads.wifi(ssid, wifiPassword, security, hidden)
        "Contact" -> QrPayloads.vcard(QrPayloads.Contact(first, last, org, phone = phone, email = email, website = website, note = note))
        "Email" -> QrPayloads.email(email, subject, body)
        "SMS" -> QrPayloads.sms(phone, body)
        "Phone" -> QrPayloads.phone(phone)
        "Location" -> QrPayloads.geo(lat, lng)
        else -> QrPayloads.upi(vpa, payee, amount, note)
    }
    val bytes = payload?.toByteArray(Charsets.UTF_8)?.size ?: 0
    val capacity = QrPayloads.CAPACITY[level] ?: 2331

    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var rendering by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // Rendering waits for a pause in typing and happens off the main thread; a newer input cancels an older render.
    LaunchedEffect(payload, level, size) {
        failed = false
        if (payload == null || bytes > capacity) { bitmap = null; rendering = false; return@LaunchedEffect }
        rendering = true
        delay(250)
        val result = withContext(Dispatchers.Default) { QrRender.render(payload, level, size) }
        bitmap = result
        failed = result == null
        rendering = false
    }

    val fileName = "qr-" + kind.lowercase().replace(Regex("[^a-z]"), "") + ".png"
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val b = bitmap
        if (uri != null && b != null) scope.launch { notify(if (repo.savePng(b, uri)) "Saved" else "The picture could not be saved") }
    }

    ItScreen("QR generator", onBack, snackbar) {
        ChipRow(QR_KINDS, kind, { kind = it })
        when (kind) {
            "Text" -> ItInput(text, { text = it }, "Text", tag = "it_qr_input", lines = 3, maxLength = 2953, mono = false)
            "Link" -> ItInput(link, { link = it.trim() }, "Web address", tag = "it_qr_input", maxLength = 2000, keyboardType = KeyboardType.Uri, placeholder = "example.com/page")
            "Wi-Fi" -> {
                ItInput(ssid, { ssid = it }, "Network name (SSID)", tag = "it_qr_input", maxLength = 32, mono = false)
                ChipRow(listOf("WPA", "WEP", "nopass"), security, { security = it }, label = { when (it) { "WPA" -> "WPA / WPA2 / WPA3"; "WEP" -> "WEP"; else -> "Open (no password)" } })
                if (security != "nopass") ItInput(wifiPassword, { wifiPassword = it }, "Password", tag = "it_qr_password", password = true, maxLength = 63, paste = false)
                SwitchRow("Hidden network", hidden, { hidden = it })
                ItNote("Anyone who scans the code can read the password. Special characters ( \\ ; , : \" ) are escaped the way phones expect.")
            }
            "Contact" -> {
                ItInput(first, { first = it }, "First name", tag = "it_qr_input", maxLength = 60, mono = false)
                ItInput(last, { last = it }, "Last name", maxLength = 60, mono = false)
                ItInput(org, { org = it }, "Company", maxLength = 80, mono = false)
                ItInput(phone, { phone = it }, "Phone", maxLength = 30, keyboardType = KeyboardType.Phone)
                ItInput(email, { email = it.trim() }, "Email", maxLength = 120, keyboardType = KeyboardType.Email)
                ItInput(website, { website = it.trim() }, "Website", maxLength = 200, keyboardType = KeyboardType.Uri)
                ItInput(note, { note = it }, "Note", maxLength = 200, mono = false)
            }
            "Email" -> {
                ItInput(email, { email = it.trim() }, "To", tag = "it_qr_input", maxLength = 120, keyboardType = KeyboardType.Email)
                ItInput(subject, { subject = it }, "Subject", maxLength = 200, mono = false)
                ItInput(body, { body = it }, "Message", lines = 3, maxLength = 1000, mono = false)
            }
            "SMS" -> {
                ItInput(phone, { phone = it }, "Phone number", tag = "it_qr_input", maxLength = 30, keyboardType = KeyboardType.Phone)
                ItInput(body, { body = it }, "Message", lines = 3, maxLength = 600, mono = false)
            }
            "Phone" -> ItInput(phone, { phone = it }, "Phone number", tag = "it_qr_input", maxLength = 30, keyboardType = KeyboardType.Phone)
            "Location" -> {
                ItInput(lat, { lat = it.trim() }, "Latitude", tag = "it_qr_input", maxLength = 20, placeholder = "12.9716")
                ItInput(lng, { lng = it.trim() }, "Longitude", maxLength = 20, placeholder = "77.5946")
            }
            else -> {
                ItInput(vpa, { vpa = it.trim() }, "UPI ID to receive at", tag = "it_qr_input", maxLength = 100, keyboardType = KeyboardType.Email, placeholder = "name@bank")
                ItInput(payee, { payee = it }, "Name shown to the payer", maxLength = 60, mono = false)
                ItInput(amount, { v -> if (v.all { it.isDigit() || it == '.' }) amount = v }, "Amount in rupees (optional)", maxLength = 10, keyboardType = KeyboardType.Decimal)
                ItInput(note, { note = it }, "Note (optional)", maxLength = 60, mono = false)
                ItNote("This makes a code someone else scans to pay this UPI ID. Nothing is paid by making or showing it; the payer approves in their own UPI app.")
            }
        }

        SectionHeader("Code")
        when {
            payload == null -> ItNote(if (kind == "Text") "Type something to make a code." else "Fill in the fields above. The code appears as soon as they are valid.")
            bytes > capacity -> ItStatus("Too long: $bytes bytes, and a QR code at level $level holds $capacity. Shorten it or choose a lower error-correction level.", Tone.BAD)
            failed -> ItStatus("This could not be made into a QR code.", Tone.BAD)
            else -> {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Crossfade(bitmap, label = "qr") { b ->
                        if (b == null) ShimmerBlock(Modifier.widthIn(max = 320.dp).aspectRatio(1f), height = 320.dp)
                        else Image(
                            b.asImageBitmap(), contentDescription = "QR code for the $kind above", filterQuality = FilterQuality.None,
                            // White card around the code in both themes, so the quiet zone is never swallowed by a dark page.
                            modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(6.dp).testTag("it_qr_image"),
                        )
                    }
                }
                Text("$bytes of $capacity bytes${if (rendering) " · updating…" else ""}", style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
            }
        }
        Text("Error correction", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        ChipRow(listOf("L", "M", "Q", "H"), level, { level = it }, label = { when (it) { "L" -> "Low 7%"; "M" -> "Medium 15%"; "Q" -> "High 25%"; else -> "Highest 30%" } })
        ItNote("Higher levels survive more damage or a logo over the code, but hold less.")
        Text("Picture size", style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
        ChipRow(listOf(512, 768, 1024, 1536), size, { size = it }, label = { "$it px" })

        ItActions(
            "qr", { payload ?: "" }, notify, sensitive = kind == "Wi-Fi",
            onClear = {
                text = ""; link = ""; ssid = ""; wifiPassword = ""; first = ""; last = ""; org = ""; phone = ""; email = ""; website = ""
                subject = ""; body = ""; lat = ""; lng = ""; vpa = ""; payee = ""; amount = ""; note = ""
            },
        ) {
            ItChip("Save PNG", Icons.Filled.Save, {
                if (bitmap == null) notify("There is no code to save yet")
                else try { saver.launch(fileName) } catch (e: ActivityNotFoundException) { notify("No file picker is available on this phone") }
            }, Modifier.testTag("it_qr_save"))
            ItChip("Share picture", Icons.Filled.Share, {
                val b = bitmap
                if (b == null) notify("There is no code to share yet") else scope.launch { context.itLaunch(repo.sharePng(b, fileName), notify) }
            }, Modifier.testTag("it_qr_run"))
        }
        ItNote("Copy and Share above use the text inside the code; Save PNG and Share picture use the image.")
    }
}
