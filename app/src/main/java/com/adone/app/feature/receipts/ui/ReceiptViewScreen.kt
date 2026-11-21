package com.adone.app.feature.receipts.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adone.app.core.database.entity.Receipt
import com.adone.app.core.database.entity.ReceiptItem
import com.adone.app.core.ui.AdColors
import com.adone.app.core.ui.CenterMessage
import com.adone.app.core.ui.ChipRow
import com.adone.app.core.ui.ConfirmDialog
import com.adone.app.core.ui.LocalCurrencySymbol
import com.adone.app.core.ui.ScreenScaffold
import com.adone.app.core.ui.adViewModel
import com.adone.app.core.ui.collectState
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.receipts.data.ReceiptsRepository
import com.adone.app.feature.receipts.domain.ReceiptForm
import java.io.File

private const val TAB_DIGITAL = "Digital receipt"
private const val TAB_PHOTO = "Photo"
private const val TAB_TEXT = "Text read"

/** A saved receipt: the clean digital copy, the original photo and the raw recognised text. */
@Composable
fun ReceiptViewScreen(receiptId: String, onBack: () -> Unit, onEdit: (String) -> Unit) {
    val vm = adViewModel(key = "receipt-view-$receiptId") { ReceiptViewViewModel(ReceiptsRepository(it), receiptId) }
    val state by vm.state.collectState()
    var tab by rememberSaveable { mutableStateOf(TAB_DIGITAL) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var showPhoto by rememberSaveable { mutableStateOf(false) }
    val receipt = state.receipt

    ScreenScaffold(
        title = receipt?.merchant ?: "Receipt", onBack = onBack,
        actions = {
            if (receipt != null) {
                IconButton(onClick = { onEdit(receipt.id) }, modifier = Modifier.testTag("receipt_edit")) { Icon(Icons.Filled.Edit, contentDescription = "Edit receipt") }
                IconButton(onClick = { deleting = true }, modifier = Modifier.testTag("receipt_delete")) { Icon(Icons.Filled.Delete, contentDescription = "Delete receipt") }
            }
        },
    ) { padding ->
        when {
            state.loading -> CenterMessage("Loading…")
            receipt == null -> CenterMessage("This receipt no longer exists.")
            else -> Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ChipRow(listOf(TAB_DIGITAL, TAB_PHOTO, TAB_TEXT), tab, { tab = it })
                when (tab) {
                    TAB_PHOTO -> PhotoTab(state.photo, hadPhoto = receipt.imageFile.isNotBlank()) { showPhoto = true }
                    TAB_TEXT -> if (receipt.rawText.isBlank()) {
                        Text("No recognised text is stored. This receipt was typed in by hand, or nothing could be read from its photo.", color = AdColors.TextDim)
                    } else {
                        Text("Exactly what the on-device text recognition read, row by row.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        SelectionContainer { Text(receipt.rawText, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.testTag("receipt_raw_text")) }
                    }
                    else -> {
                        DigitalReceipt(receipt, state.items)
                        Text(
                            if (state.logged) "Logged in Finance as an expense." else "Not logged in Finance.",
                            color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall,
                        )
                        Text("This digital copy was made from the details you checked. It is not a tax document.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    val photo = state.photo
    if (showPhoto && photo != null) PhotoViewer(photo) { showPhoto = false }

    if (deleting && receipt != null) ConfirmDialog(
        title = "Delete receipt?",
        text = deleteText(receipt.merchant, receipt.imageFile.isNotBlank(), state.logged),
        onConfirm = { deleting = false; vm.delete(receipt.id, onBack) },
        onDismiss = { deleting = false },
    )
}

@Composable
private fun PhotoTab(photo: File?, hadPhoto: Boolean, onOpen: () -> Unit) {
    if (photo == null) {
        Text(
            if (hadPhoto) "The photo of this receipt is no longer on this phone. Photos are not part of backups." else "No photo was saved with this receipt.",
            color = AdColors.TextDim,
        )
        return
    }
    val bitmap = rememberPhoto(photo, 1600)
    if (bitmap == null) {
        Text("Loading the photo…", color = AdColors.TextDim)
    } else {
        Image(
            bitmap.asImageBitmap(), contentDescription = "Photo of the receipt. Tap to open full screen.", contentScale = ContentScale.FillWidth,
            modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Open photo full screen", onClick = onOpen).testTag("receipt_photo"),
        )
        Text("Tap the photo to zoom.", color = AdColors.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

/** The saved data laid out like a printed receipt: light paper, dark monospaced ink. */
@Composable
private fun DigitalReceipt(r: Receipt, items: List<ReceiptItem>) {
    val ink = AdColors.Black
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = ink)
    val symbol = LocalCurrencySymbol.current
    Surface(color = AdColors.Text, contentColor = ink, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth().testTag("digital_receipt")) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                r.merchant, style = mono.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold), textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
            )
            if (r.address.isNotBlank()) Text(r.address, style = mono, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            if (r.phone.isNotBlank()) Text("Ph: ${r.phone}", style = mono, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            if (r.gstin.isNotBlank()) Text("GSTIN: ${r.gstin}", style = mono, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            Dashes()
            Row(Modifier.fillMaxWidth()) {
                Text(if (r.receiptNumber.isNotBlank()) "Bill No: ${r.receiptNumber}" else "", style = mono, modifier = Modifier.weight(1f))
                Text(Dates.formatDate(r.date) + (r.minuteOfDay?.let { "  " + Dates.formatTime(it) } ?: ""), style = mono, textAlign = TextAlign.End)
            }
            Dashes()
            if (items.isNotEmpty()) {
                val head = mono.copy(fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth()) {
                    Text("Item", style = head, modifier = Modifier.weight(1f))
                    Text("Qty", style = head, textAlign = TextAlign.End, modifier = Modifier.width(48.dp))
                    Text("Rate", style = head, textAlign = TextAlign.End, modifier = Modifier.width(72.dp))
                    Text("Amount", style = head, textAlign = TextAlign.End, modifier = Modifier.width(80.dp))
                }
                items.forEach { item ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(item.name, style = mono, modifier = Modifier.weight(1f))
                        Text(ReceiptForm.quantityText(item.quantity), style = mono, textAlign = TextAlign.End, modifier = Modifier.width(48.dp))
                        Text(if (item.unitPriceMinor > 0) Money.plain(item.unitPriceMinor) else "", style = mono, textAlign = TextAlign.End, modifier = Modifier.width(72.dp))
                        Text(Money.plain(item.amountMinor), style = mono, textAlign = TextAlign.End, modifier = Modifier.width(80.dp))
                    }
                }
                Dashes()
            }
            val subtotal = if (r.subtotalMinor > 0) r.subtotalMinor else items.sumOf { it.amountMinor }
            if (subtotal > 0) Line("Subtotal", Money.plain(subtotal), mono)
            if (r.taxMinor > 0) Line("Taxes", Money.plain(r.taxMinor), mono)
            if (r.discountMinor > 0) Line("Discount", "-" + Money.plain(r.discountMinor), mono)
            Dashes()
            Line("TOTAL", Money.format(r.totalMinor, symbol), mono.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold))
            Dashes()
            if (r.paymentMethod.isNotBlank()) Line("Paid by", r.paymentMethod, mono)
            if (r.note.isNotBlank()) Text(r.note, style = mono)
        }
    }
}

@Composable
private fun Line(label: String, value: String, style: TextStyle) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, style = style, modifier = Modifier.weight(1f))
        Text(value, style = style, textAlign = TextAlign.End)
    }
}

@Composable
private fun Dashes() {
    val ink = AdColors.Black
    Canvas(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(1.dp)) {
        drawLine(ink, Offset(0f, 0f), Offset(size.width, 0f), strokeWidth = 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
    }
}
