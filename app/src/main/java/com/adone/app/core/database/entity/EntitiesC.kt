package com.adone.app.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// Schema v3 (phase 2). Same conventions as every other table: id / createdAt / updatedAt / deleted.

// ───────────────────────── UPI payments ─────────────────────────

object UpiStatus {
    /** Handed to a UPI app; no result received yet. */
    const val INITIATED = "INITIATED"
    /** The UPI app reported success. Treat as unconfirmed until the bank confirms it. */
    const val SUCCESS = "SUCCESS"
    const val FAILED = "FAILED"
    /** The UPI app returned without a clear result (very common). The user decides. */
    const val UNCONFIRMED = "UNCONFIRMED"
    val all = listOf(INITIATED, SUCCESS, FAILED, UNCONFIRMED)
}

@Entity(tableName = "upi_payments", indices = [Index("date")])
data class UpiPayment(
    @PrimaryKey val id: String = newId(),
    /** Payee UPI id, e.g. "shop@okaxis" */
    val payeeVpa: String,
    val payeeName: String = "",
    val amountMinor: Long,
    val note: String = "",
    val date: Long,
    val status: String = UpiStatus.INITIATED,
    /** Reference we generated for this payment (tr= parameter) */
    val txnRef: String = "",
    /** Reference returned by the UPI app, when any */
    val upiTxnId: String = "",
    val categoryId: String? = null,
    val accountId: String? = null,
    /** Finance transaction logged for this payment, if any */
    val transactionId: String? = null,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Receipts ─────────────────────────

@Entity(tableName = "receipts", indices = [Index("date")])
data class Receipt(
    @PrimaryKey val id: String = newId(),
    val merchant: String,
    val address: String = "",
    val phone: String = "",
    /** GSTIN as printed, 15 characters, or "" */
    val gstin: String = "",
    val receiptNumber: String = "",
    val date: Long,
    val minuteOfDay: Int? = null,
    val subtotalMinor: Long = 0,
    val taxMinor: Long = 0,
    val discountMinor: Long = 0,
    val totalMinor: Long = 0,
    val paymentMethod: String = "",
    val note: String = "",
    /** Everything the text recogniser read, kept so nothing on the paper is lost */
    val rawText: String = "",
    /** File name of the photo in the private receipts folder, or "" */
    val imageFile: String = "",
    val transactionId: String? = null,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "receipt_items", indices = [Index("receiptId")])
data class ReceiptItem(
    @PrimaryKey val id: String = newId(),
    val receiptId: String,
    val position: Int = 0,
    val name: String,
    val quantity: Double = 1.0,
    val unitPriceMinor: Long = 0,
    val amountMinor: Long = 0,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Authenticator (encrypted like the vault) ─────────────────────────

@Entity(tableName = "totp_accounts")
data class TotpAccount(
    @PrimaryKey val id: String = newId(),
    /**
     * Base64(IV || AES-256-GCM ciphertext) of a JSON object with issuer, account name, secret,
     * algorithm, digits and period. Nothing about an account is stored in plaintext.
     */
    val cipher: String,
    val sortOrder: Int = 0,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── ID wallet (encrypted like the vault) ─────────────────────────

@Entity(tableName = "wallet_cards")
data class WalletCard(
    @PrimaryKey val id: String = newId(),
    /**
     * Base64(IV || AES-256-GCM ciphertext) of a JSON object: kind, title, holder, number, issuer,
     * dates, notes, and for each attached image its file name plus the per-file key.
     */
    val cipher: String,
    val sortOrder: Int = 0,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Documents (scans, PDFs, processed images) ─────────────────────────

object DocKind { const val SCAN = "SCAN"; const val PDF = "PDF"; const val IMAGE = "IMAGE"
    val all = listOf(SCAN, PDF, IMAGE) }

@Entity(tableName = "documents", indices = [Index("kind")])
data class DocumentFile(
    @PrimaryKey val id: String = newId(),
    val title: String,
    val kind: String = DocKind.SCAN,
    /** File name inside the private documents folder */
    val fileName: String,
    val mime: String = "application/pdf",
    val sizeBytes: Long = 0,
    val pageCount: Int = 1,
    /** Text recognised in the document, for search; "" when not recognised */
    val textContent: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Voice recorder ─────────────────────────

@Entity(tableName = "recordings", indices = [Index("createdAt")])
data class Recording(
    @PrimaryKey val id: String = newId(),
    val title: String,
    val fileName: String,
    val durationMs: Long = 0,
    /** "WAV" (lossless PCM) or "AAC" */
    val format: String = "AAC",
    val sampleRate: Int = 48000,
    val channels: Int = 2,
    val sizeBytes: Long = 0,
    val note: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

// ───────────────────────── Places and weather ─────────────────────────

@Entity(tableName = "saved_places")
data class SavedPlace(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val address: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Home, Work, Favourite, Other */
    val kind: String = "Favourite",
    val note: String = "",
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)

@Entity(tableName = "weather_locations")
data class WeatherLocation(
    @PrimaryKey val id: String = newId(),
    val name: String,
    val region: String = "",
    val latitude: Double,
    val longitude: Double,
    val isDefault: Boolean = false,
    val createdAt: Long = nowMillis(),
    val updatedAt: Long = nowMillis(),
    val deleted: Boolean = false,
)
