package com.adone.app.feature.upi.domain

import com.adone.app.core.database.entity.UpiStatus
import com.adone.app.core.util.Money
import java.math.BigDecimal

/** Building the outgoing payment link. Pure Kotlin. */
object UpiLink {
    /** UPI amounts are written as plain rupees with exactly two decimals: 125050 → "1250.50". */
    fun formatAmount(minor: Long): String = BigDecimal(minor).movePointLeft(2).setScale(2).toPlainString()

    /**
     * The `upi://pay` link handed to the user's UPI app. Only parameters that have a value are included;
     * the currency is always INR.
     */
    fun build(payeeVpa: String, payeeName: String, amountMinor: Long, note: String, txnRef: String, merchantCode: String = ""): String {
        val parts = ArrayList<String>()
        parts.add("pa=" + UpiCodec.encode(payeeVpa.trim(), keepAt = true))
        if (payeeName.isNotBlank()) parts.add("pn=" + UpiCodec.encode(payeeName.trim()))
        if (merchantCode.isNotBlank()) parts.add("mc=" + UpiCodec.encode(merchantCode.trim()))
        if (txnRef.isNotBlank()) parts.add("tr=" + UpiCodec.encode(txnRef.trim()))
        if (note.isNotBlank()) parts.add("tn=" + UpiCodec.encode(note.trim()))
        if (amountMinor > 0) parts.add("am=" + formatAmount(amountMinor))
        parts.add("cu=INR")
        return "upi://pay?" + parts.joinToString("&")
    }

    /** A fresh reference for one payment attempt: letters and digits only, at most 35 characters. */
    fun newTxnRef(nowMillis: Long, random: java.util.Random): String {
        val alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val tail = (1..8).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
        return ("AD" + java.lang.Long.toString(nowMillis.coerceAtLeast(0), 36).uppercase() + tail).take(35)
    }
}

/** What the UPI app told us when it returned. */
data class UpiOutcome(
    /** One of [UpiStatus.SUCCESS], [UpiStatus.FAILED], [UpiStatus.UNCONFIRMED]. */
    val status: String,
    val txnId: String = "",
    val responseCode: String = "",
    val approvalRef: String = "",
    val txnRef: String = "",
)

object UpiResponse {
    /**
     * Parses the `response` extra a UPI app returns, e.g. `txnId=…&responseCode=00&Status=SUCCESS&txnRef=…`
     * (any key case, any order). Many apps return nothing at all: that is UNCONFIRMED, never a failure or a success.
     * A success whose reference does not match [expectedRef] is not trusted either.
     */
    fun parse(response: String?, expectedRef: String = ""): UpiOutcome = try {
        val fields = HashMap<String, String>()
        for (part in response.orEmpty().take(4096).split('&')) {
            val key = UpiCodec.decode(part.substringBefore('=')).trim().lowercase()
            if (key.isEmpty() || !part.contains('=') || key in fields) continue
            val value = UpiCodec.decode(part.substringAfter('=')).trim()
            fields[key] = if (value.equals("null", true) || value.equals("undefined", true)) "" else value.filter { !it.isISOControl() }.take(100)
        }
        val ref = fields["txnref"].orEmpty()
        val reported = fields["status"].orEmpty().lowercase()
        val status = when {
            reported == "success" || reported == "successful" ->
                // Any app can answer the intent with the word SUCCESS. Only a reply that echoes the reference we
                // generated for this payment is trusted; anything else is left for the user to confirm.
                if (expectedRef.isNotEmpty() && !ref.equals(expectedRef, ignoreCase = true)) UpiStatus.UNCONFIRMED
                else UpiStatus.SUCCESS
            reported.startsWith("fail") || reported == "declined" -> UpiStatus.FAILED
            else -> UpiStatus.UNCONFIRMED
        }
        UpiOutcome(
            status = status, txnId = fields["txnid"].orEmpty(), responseCode = fields["responsecode"].orEmpty(),
            approvalRef = fields["approvalrefno"].orEmpty(), txnRef = ref,
        )
    } catch (e: Throwable) { // the reply is written by another app: no failure reading it may escape
        UpiOutcome(UpiStatus.UNCONFIRMED)
    }

    /** Some apps return separate extras instead of one string; join them into the common form. */
    fun fromExtras(extras: Map<String, String?>): String =
        extras.filterValues { !it.isNullOrBlank() }.entries.joinToString("&") { "${it.key}=${UpiCodec.encode(it.value.orEmpty())}" }
}

/** Field-level validation errors of the confirm screen; all null means valid. */
data class UpiFormErrors(val vpa: String? = null, val name: String? = null, val amount: String? = null, val note: String? = null) {
    val ok get() = vpa == null && name == null && amount == null && note == null
}

object UpiRules {
    /** AD ONE's own ceiling per payment (₹1,00,000.00). UPI apps and banks apply their own limits as well. */
    const val MAX_MINOR = 1_00_000_00L
    const val NOTE_MAX = UpiQr.NOTE_MAX
    const val NAME_MAX = UpiQr.NAME_MAX

    fun validateVpa(vpa: String): String? = when {
        vpa.isBlank() -> "UPI ID is required"
        !UpiQr.isValidVpa(vpa) -> "Enter a valid UPI ID, e.g. name@bank"
        else -> null
    }

    fun validateAmount(text: String): String? {
        if (text.isBlank()) return "Amount is required"
        val minor = Money.parse(text) ?: return "Enter a valid amount, e.g. 1250.50"
        return when {
            minor <= 0 -> "Amount must be greater than zero"
            minor > MAX_MINOR -> "Amount must be at most 1,00,000.00"
            else -> null
        }
    }

    fun validate(vpa: String, name: String, amountText: String, note: String) = UpiFormErrors(
        vpa = validateVpa(vpa),
        name = if (name.trim().length > NAME_MAX) "Payee name must be at most $NAME_MAX characters" else null,
        amount = validateAmount(amountText),
        note = if (note.trim().length > NOTE_MAX) "Note must be at most $NOTE_MAX characters" else null,
    )

    /** Text shown for a stored status. Never says "confirmed": AD ONE cannot know what the bank did. */
    fun statusLabel(status: String): String = when (status) {
        UpiStatus.SUCCESS -> "Reported paid"
        UpiStatus.FAILED -> "Not paid"
        UpiStatus.UNCONFIRMED -> "Unconfirmed"
        else -> "No result received"
    }
}
