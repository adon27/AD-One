package com.adone.app.feature.wallet.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CardMembership
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.HowToVote
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.adone.app.feature.wallet.domain.CardKind
import com.adone.app.feature.wallet.domain.CodeFormat
import com.adone.app.feature.wallet.domain.Codes
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import java.security.MessageDigest

internal fun kindIcon(kind: CardKind): ImageVector = when (kind) {
    CardKind.AADHAAR -> Icons.Filled.Fingerprint
    CardKind.PAN -> Icons.Filled.CreditCard
    CardKind.DRIVING_LICENCE -> Icons.Filled.DirectionsCar
    CardKind.PASSPORT -> Icons.Filled.Public
    CardKind.VOTER_ID -> Icons.Filled.HowToVote
    CardKind.VEHICLE_RC -> Icons.Filled.TwoWheeler
    CardKind.INSURANCE -> Icons.Filled.HealthAndSafety
    CardKind.HEALTH_CARD -> Icons.Filled.LocalHospital
    CardKind.MEMBERSHIP -> Icons.Filled.CardMembership
    CardKind.STUDENT_EMPLOYEE -> Icons.Filled.School
    CardKind.OTHER -> Icons.Filled.Badge
}

/**
 * Card colours by type (start and end of the gradient). These are the only colours in the app outside the
 * theme palette: a wallet needs cards that can be told apart at a glance. All are dark enough for the
 * near-white card text (contrast above 7:1); the type is always also shown as an icon and a label.
 */
internal fun kindColors(kind: CardKind): Pair<Color, Color> = when (kind) {
    CardKind.AADHAAR -> Color(0xFF7A2E0E) to Color(0xFF3D1707)
    CardKind.PAN -> Color(0xFF0B3A6B) to Color(0xFF061D36)
    CardKind.DRIVING_LICENCE -> Color(0xFF1B5E3A) to Color(0xFF0C2E1C)
    CardKind.PASSPORT -> Color(0xFF1A237E) to Color(0xFF0C1040)
    CardKind.VOTER_ID -> Color(0xFF4A148C) to Color(0xFF240A45)
    CardKind.VEHICLE_RC -> Color(0xFF37474F) to Color(0xFF1A2327)
    CardKind.INSURANCE -> Color(0xFF00545C) to Color(0xFF002A2E)
    CardKind.HEALTH_CARD -> Color(0xFF7B1F3A) to Color(0xFF3D0F1D)
    CardKind.MEMBERSHIP -> Color(0xFF5D4200) to Color(0xFF2E2100)
    CardKind.STUDENT_EMPLOYEE -> Color(0xFF2E4A1E) to Color(0xFF17250F)
    CardKind.OTHER -> Color(0xFF2A303B) to Color(0xFF14171D)
}

/** Draws [value] as a scannable code (black on white). Null when the value cannot be encoded in [format]. */
internal fun renderCode(format: CodeFormat, value: String, width: Int, height: Int): Bitmap? = try {
    val zxing = when (format) {
        CodeFormat.QR -> BarcodeFormat.QR_CODE
        CodeFormat.CODE_128 -> BarcodeFormat.CODE_128
        CodeFormat.EAN_13 -> BarcodeFormat.EAN_13
        CodeFormat.PDF_417 -> BarcodeFormat.PDF_417
    }
    val hints = mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8")
    val matrix = MultiFormatWriter().encode(Codes.encodable(format, value), zxing, width, height, hints)
    val w = matrix.width
    val h = matrix.height
    val px = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) px[y * w + x] = if (matrix.get(x, y)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
} catch (e: Exception) {
    null
} catch (e: OutOfMemoryError) {
    null
}

/**
 * Copies a card number to the clipboard marked as sensitive (hidden from the clipboard preview) and clears it
 * 30 seconds later if the clipboard still holds it. Only a SHA-256 digest of the value is kept for the check.
 */
internal object WalletClipboard {
    private const val CLEAR_AFTER_MS = 30_000L
    private val handler = Handler(Looper.getMainLooper())
    private var pendingDigest: ByteArray? = null
    private var dueAt = 0L

    private fun digest(text: CharSequence): ByteArray = MessageDigest.getInstance("SHA-256").digest(text.toString().toByteArray(Charsets.UTF_8))

    fun copy(context: Context, value: String): Boolean {
        val app = context.applicationContext
        val clipboard = app.getSystemService(ClipboardManager::class.java) ?: return false
        val clip = ClipData.newPlainText("AD ONE", value)
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        try {
            clipboard.setPrimaryClip(clip)
        } catch (e: RuntimeException) {
            return false
        }
        pendingDigest = digest(value)
        dueAt = SystemClock.elapsedRealtime() + CLEAR_AFTER_MS
        handler.removeCallbacksAndMessages(this)
        handler.postDelayed({ clearIfDue(app) }, this, CLEAR_AFTER_MS)
        return true
    }

    private fun clearIfDue(app: Context) {
        val expected = pendingDigest ?: return
        if (SystemClock.elapsedRealtime() < dueAt) return
        val clipboard = app.getSystemService(ClipboardManager::class.java) ?: return
        try {
            // Reading needs window focus; clearing does not. When the clipboard cannot be read (app in the
            // background) it is cleared anyway rather than leaving a card number behind.
            val current = if (clipboard.hasPrimaryClip()) clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text else null
            if (current == null || MessageDigest.isEqual(digest(current), expected)) clipboard.clearPrimaryClip()
            pendingDigest = null
        } catch (e: RuntimeException) {
            pendingDigest = null
        }
    }
}
