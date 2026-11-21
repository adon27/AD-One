package com.adone.app.feature.wallet.ui

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.adone.app.core.security.BiometricAuth
import com.adone.app.core.security.BiometricAuth.findFragmentActivity
import com.adone.app.core.ui.AdCard
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.SectionHeader
import com.adone.app.core.util.Dates
import com.adone.app.feature.wallet.domain.CardImage
import com.adone.app.feature.wallet.domain.CardNumbers
import com.adone.app.feature.wallet.domain.CodeFormat
import com.adone.app.feature.wallet.domain.Expiry
import com.adone.app.feature.wallet.domain.ExpiryState
import com.adone.app.feature.wallet.domain.WalletPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Decrypts a picture to memory while it is on screen. The bitmap is never cached beyond the composition. */
@Composable
internal fun rememberCardImage(vm: WalletViewModel, image: CardImage?, maxSide: Int = 1600): Pair<Bitmap?, Boolean> {
    val state by produceState<Pair<Bitmap?, Boolean>>(null to (image != null), image?.file) {
        value = if (image == null) null to false else vm.loadImage(image, maxSide) to false
    }
    return state
}

@Composable
internal fun rememberCode(format: CodeFormat, text: String, width: Int, height: Int): Bitmap? {
    val bitmap by produceState<Bitmap?>(null, format, text, width, height) {
        value = if (text.isEmpty()) null else withContext(Dispatchers.Default) { renderCode(format, text, width, height) }
    }
    return bitmap
}

/** The drawn face used when a card has no picture: type colour, icon, title, holder and masked number. */
@Composable
internal fun GeneratedFace(p: WalletPayload, modifier: Modifier = Modifier, showNumber: Boolean = false) {
    val kind = p.cardKind
    val (c1, c2) = kindColors(kind)
    Column(modifier.background(Brush.linearGradient(listOf(c1, c2))).padding(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(kindIcon(kind), contentDescription = null, tint = AdColors.Text, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(8.dp))
            Text(kind.label, style = MaterialTheme.typography.titleSmall, color = AdColors.Text)
        }
        Spacer(Modifier.weight(1f))
        Text(p.title, style = MaterialTheme.typography.titleLarge, color = AdColors.Text, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (p.number.isNotEmpty()) {
            Text(if (showNumber) p.number else CardNumbers.mask(p.number), style = MaterialTheme.typography.titleMedium, color = AdColors.Text, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
        if (p.holder.isNotEmpty()) Text(p.holder, style = MaterialTheme.typography.bodyMedium, color = AdColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ───────────────────────── full-screen card ─────────────────────────

@Composable
internal fun CardDetailScreen(
    vm: WalletViewModel, entry: WalletEntry, snackbar: SnackbarHostState,
    onClose: () -> Unit, onCounter: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit,
) {
    val p = entry.payload
    val kind = p.cardKind
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showBack by rememberSaveable(entry.id) { mutableStateOf(false) }
    var sharingFront by rememberSaveable(entry.id) { mutableStateOf<Boolean?>(null) }
    val status = remember(p.expiryDate) { Expiry.status(p.expiryDate, Dates.today()) }
    val copy: (String, String) -> Unit = { label, value ->
        vm.touch()
        vm.showNotice(if (WalletClipboard.copy(context, value)) "$label copied. The clipboard is cleared in 30 seconds." else "Could not copy")
    }

    ScreenScaffold(
        title = p.title,
        onBack = onClose,
        snackbar = snackbar,
        actions = { IconButton(onClick = onEdit, modifier = Modifier.testTag("wallet_edit")) { Icon(Icons.Filled.Edit, contentDescription = "Edit card") } },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            FlipCard(vm, p, showBack, onFlip = { if (p.back != null) showBack = !showBack })
            if (p.back != null) {
                TextButton(onClick = { showBack = !showBack }, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("wallet_flip")) {
                    Text(if (showBack) "Show front" else "Show back")
                }
            } else {
                Spacer(Modifier.height(12.dp))
            }

            if (status.state != ExpiryState.NONE) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    if (status.needsAttention) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = expiryColor(status), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(Expiry.label(status), color = expiryColor(status), style = MaterialTheme.typography.titleSmall)
                    p.reminderDays?.let { Text("  ·  reminder ${if (it == 0) "on the day" else "$it days before"}", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall) }
                }
            }

            Button(onClick = onCounter, modifier = Modifier.fillMaxWidth().testTag("wallet_counter")) { Text("Show at counter") }
            Spacer(Modifier.height(8.dp))

            AdCard {
                Text(kind.label, style = MaterialTheme.typography.labelLarge, color = AdColors.BlueSoft)
                DetailField("Name on card", p.holder, secret = false, onCopy = copy, onTouch = vm::touch)
                DetailField(kind.numberLabel, p.number, secret = true, onCopy = { l, v -> copy(l, if (kind == com.adone.app.feature.wallet.domain.CardKind.AADHAAR) v.filter { it.isDigit() } else v) }, onTouch = vm::touch)
                DetailField(kind.issuerLabel, p.issuer, secret = false, onCopy = copy, onTouch = vm::touch)
                p.issueDate?.let { DetailField("Issued on", Dates.formatDate(it), secret = false, onCopy = null, onTouch = vm::touch) }
                p.expiryDate?.let { DetailField("Expires on", Dates.formatDate(it), secret = false, onCopy = null, onTouch = vm::touch) }
                kind.extras.forEach { f -> DetailField(f.label, p.extras[f.key].orEmpty(), secret = false, onCopy = copy, onTouch = vm::touch) }
                DetailField("Notes", p.notes, secret = false, onCopy = copy, onTouch = vm::touch)
            }

            if (p.codeValue.isNotEmpty()) {
                SectionHeader(CodeFormat.of(p.codeFormat).label)
                CodeImage(CodeFormat.of(p.codeFormat), p.codeValue, Modifier.fillMaxWidth())
                Text(
                    "If a scanner struggles, turn the screen brightness up or use \"Show at counter\", which does it for you.",
                    style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(top = 4.dp),
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (p.front != null) OutlinedButton(onClick = { sharingFront = true }, modifier = Modifier.weight(1f)) { Text("Share front") }
                if (p.back != null) OutlinedButton(onClick = { sharingFront = false }, modifier = Modifier.weight(1f)) { Text("Share back") }
            }
            OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("wallet_delete")) { Text("Delete card", color = AdColors.Bad) }
            Text(WALLET_DISCLAIMER, style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, modifier = Modifier.padding(vertical = 16.dp))
        }
    }

    sharingFront?.let { front ->
        val image = if (front) p.front else p.back
        ConfirmDialog(
            title = "Share a decrypted copy?",
            text = "The picture leaves the wallet's protection: an unencrypted copy is placed in the app's temporary share folder and handed to " +
                "the app you choose, which can keep or forward it. Only share ID pictures with people and apps you trust. " +
                "You will be asked to confirm it is you.",
            confirmLabel = "Continue",
            onConfirm = {
                sharingFront = null
                if (image != null) {
                    BiometricAuth.prompt(context, "Share ID picture", "Confirm it is you") { ok, error ->
                        if (!ok) {
                            if (error != null) vm.showNotice(error)
                        } else {
                            vm.onAuthenticated()
                            scope.launch {
                                val intent = vm.shareIntent(image, kind, front)
                                if (intent == null) vm.showNotice("The picture could not be prepared")
                                else try {
                                    context.startActivity(intent)
                                } catch (e: ActivityNotFoundException) {
                                    vm.showNotice("No app can receive the picture")
                                }
                            }
                        }
                    }
                }
            },
            onDismiss = { sharingFront = null },
        )
    }
}

/** Card with a front and (optionally) a back that flips around its vertical axis. */
@Composable
private fun FlipCard(vm: WalletViewModel, p: WalletPayload, showBack: Boolean, onFlip: () -> Unit) {
    val rotation by animateFloatAsState(if (showBack) 180f else 0f, label = "flip")
    val density = LocalDensity.current.density
    val backVisible = rotation > 90f
    val (front, frontLoading) = rememberCardImage(vm, p.front)
    val (back, backLoading) = rememberCardImage(vm, if (showBack || backVisible) p.back else null)
    Box(
        Modifier.fillMaxWidth().aspectRatio(1.586f)
            .graphicsLayer { rotationY = rotation; cameraDistance = 14f * density }
            .clip(RoundedCornerShape(18.dp))
            .background(AdColors.Surface2)
            .clickable(onClickLabel = if (p.back != null) "Flip card" else null, enabled = p.back != null, onClick = onFlip),
        contentAlignment = Alignment.Center,
    ) {
        // The back is drawn mirrored back so its picture reads normally after the flip.
        val sideModifier = Modifier.fillMaxSize().graphicsLayer { rotationY = if (backVisible) 180f else 0f }
        val bitmap = if (backVisible) back else front
        val loading = if (backVisible) backLoading else frontLoading
        val expected = if (backVisible) p.back else p.front
        when {
            bitmap != null -> Image(
                remember(bitmap) { bitmap.asImageBitmap() },
                contentDescription = if (backVisible) "Back of the card" else "Front of the card",
                modifier = sideModifier, contentScale = ContentScale.Fit,
            )
            loading -> CircularProgressIndicator(color = AdColors.Blue)
            expected != null -> Text("This picture could not be opened.", color = AdColors.TextDim, modifier = sideModifier.padding(24.dp), textAlign = TextAlign.Center)
            else -> GeneratedFace(p, sideModifier)
        }
    }
}

/** One read-only field. Numbers are masked until the user asks to see them; labels never contain the value. */
@Composable
private fun DetailField(label: String, value: String, secret: Boolean, onCopy: ((String, String) -> Unit)?, onTouch: () -> Unit) {
    if (value.isEmpty()) return
    var shown by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = AdColors.TextDim)
            Text(
                if (secret && !shown) CardNumbers.mask(value) else value,
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = if (secret) FontFamily.Monospace else null,
            )
        }
        if (secret) {
            IconButton(onClick = { shown = !shown; onTouch() }) {
                Icon(
                    if (shown) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (shown) "Hide ${label.lowercase()}" else "Show ${label.lowercase()}",
                    tint = AdColors.TextDim,
                )
            }
        }
        if (onCopy != null) {
            IconButton(onClick = { onCopy(label, value) }) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy ${label.lowercase()}", tint = AdColors.Blue)
            }
        }
    }
}

/** The barcode / QR code on a light panel (scanners need dark bars on a light background). */
@Composable
internal fun CodeImage(format: CodeFormat, value: String, modifier: Modifier = Modifier) {
    val square = format == CodeFormat.QR
    val bitmap = rememberCode(format, value, if (square) 600 else 900, if (square) 600 else 300)
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(AdColors.Text).padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                remember(bitmap) { bitmap.asImageBitmap() },
                // The description says what it is, not what it contains.
                contentDescription = "${format.label} of this card",
                modifier = if (square) Modifier.fillMaxWidth(0.7f).aspectRatio(1f) else Modifier.fillMaxWidth().aspectRatio(3f),
                contentScale = ContentScale.Fit,
            )
        } else {
            Text("This value cannot be drawn as a ${format.label}.", color = AdColors.Black, modifier = Modifier.padding(16.dp), textAlign = TextAlign.Center)
        }
    }
}

// ───────────────────────── show at counter ─────────────────────────

/** Bright, uncluttered view for handing the phone over: the code (or the number) as large as possible. */
@Composable
internal fun CounterScreen(vm: WalletViewModel, entry: WalletEntry, snackbar: SnackbarHostState, onClose: () -> Unit) {
    val p = entry.payload
    val kind = p.cardKind
    val activity = LocalContext.current.findFragmentActivity()
    // Full brightness while this view is open; the previous setting is restored when it closes.
    DisposableEffect(activity) {
        val window = activity?.window
        val previous = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL } }
        onDispose { window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = previous } } }
    }
    val (front, frontLoading) = rememberCardImage(vm, if (p.codeValue.isEmpty()) p.front else null)

    ScreenScaffold(title = kind.label, onBack = onClose, snackbar = snackbar) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(p.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            if (p.holder.isNotEmpty()) Text(p.holder, style = MaterialTheme.typography.titleMedium, color = AdColors.TextDim, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            if (p.codeValue.isNotEmpty()) {
                CodeImage(CodeFormat.of(p.codeFormat), p.codeValue, Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
            } else if (front != null) {
                Image(
                    remember(front) { front.asImageBitmap() }, contentDescription = "Front of the card",
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillWidth,
                )
                Spacer(Modifier.height(12.dp))
            } else if (frontLoading) {
                CircularProgressIndicator(color = AdColors.Blue)
            }
            if (p.number.isNotEmpty()) {
                Text(kind.numberLabel, style = MaterialTheme.typography.labelLarge, color = AdColors.TextDim)
                // Shown in full on purpose: this view exists to let someone read or scan the card.
                Text(p.number, style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
            }
            p.expiryDate?.let { Text("Valid until ${Dates.formatDate(it)}", style = MaterialTheme.typography.bodyLarge, color = AdColors.TextDim, modifier = Modifier.padding(top = 8.dp)) }
            Spacer(Modifier.height(24.dp))
            Text(
                "Screen brightness is turned up while this view is open. " + WALLET_DISCLAIMER,
                style = MaterialTheme.typography.bodySmall, color = AdColors.TextDim, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = onClose, modifier = Modifier.testTag("wallet_counter_close")) { Text("Done") }
        }
    }
}
