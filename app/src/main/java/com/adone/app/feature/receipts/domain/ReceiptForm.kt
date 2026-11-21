package com.adone.app.feature.receipts.domain

import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.roundToLong

/** Arithmetic of a receipt. Pure Kotlin. */
object ReceiptMath {
    /** Bills are rounded to the rupee, so sums that differ by up to ₹1.00 still agree. */
    const val TOLERANCE_MINOR = 100L

    fun lineAmount(quantity: Double, unitPriceMinor: Long): Long = (quantity * unitPriceMinor).roundToLong()

    sealed interface Balance {
        /** No items and no subtotal: nothing to compare the total with. */
        data object NothingToCheck : Balance
        data class Balanced(val expectedMinor: Long) : Balance
        /** The total matches only when the tax is not added again: the item prices already include it. */
        data class TaxIncluded(val expectedMinor: Long) : Balance
        /** [differenceMinor] = total − (items + tax − discount). */
        data class Mismatch(val expectedMinor: Long, val differenceMinor: Long) : Balance
    }

    /**
     * Checks that items + tax − discount ≈ total. [itemsMinor] is the sum of the item amounts, or null when there
     * are no items, in which case the subtotal is used instead.
     */
    fun check(itemsMinor: Long?, subtotalMinor: Long, taxMinor: Long, discountMinor: Long, totalMinor: Long): Balance {
        val base = itemsMinor ?: subtotalMinor
        if (base <= 0) return Balance.NothingToCheck
        val exclusive = base + taxMinor - discountMinor
        val inclusive = base - discountMinor
        return when {
            abs(exclusive - totalMinor) <= TOLERANCE_MINOR -> Balance.Balanced(exclusive)
            taxMinor > 0 && abs(inclusive - totalMinor) <= TOLERANCE_MINOR -> Balance.TaxIncluded(inclusive)
            else -> Balance.Mismatch(exclusive, totalMinor - exclusive)
        }
    }
}

/** One editable item row of the review screen. Text fields hold what the user typed. */
data class ItemDraft(
    /** Stable key for lists; equals the stored row id for items that already exist. */
    val key: String,
    val name: String = "",
    val quantity: String = "1",
    val unitPrice: String = "",
    val amount: String = "",
    /** The parser was not sure about this row. */
    val needsCheck: Boolean = false,
)

data class ReceiptDraft(
    val merchant: String = "",
    val address: String = "",
    val phone: String = "",
    val gstin: String = "",
    val receiptNumber: String = "",
    val date: Long? = null,
    val minuteOfDay: Int? = null,
    val subtotal: String = "",
    val tax: String = "",
    val discount: String = "",
    val total: String = "",
    val paymentMethod: String = "",
    val note: String = "",
    val items: List<ItemDraft> = emptyList(),
)

data class ReceiptFormErrors(
    val merchant: String? = null, val address: String? = null, val phone: String? = null, val gstin: String? = null,
    val receiptNumber: String? = null, val date: String? = null, val subtotal: String? = null, val tax: String? = null,
    val discount: String? = null, val total: String? = null, val note: String? = null, val items: String? = null,
) {
    val ok get() = listOf(merchant, address, phone, gstin, receiptNumber, date, subtotal, tax, discount, total, note, items).all { it == null }
}

data class ItemFormErrors(val name: String? = null, val quantity: String? = null, val unitPrice: String? = null, val amount: String? = null) {
    val ok get() = name == null && quantity == null && unitPrice == null && amount == null
}

/** Field names used to key the "needs checking" hints on the review screen. */
object ReceiptFields {
    const val MERCHANT = "merchant"
    const val ADDRESS = "address"
    const val PHONE = "phone"
    const val GSTIN = "gstin"
    const val NUMBER = "number"
    const val DATE = "date"
    const val TIME = "time"
    const val SUBTOTAL = "subtotal"
    const val TAX = "tax"
    const val DISCOUNT = "discount"
    const val TOTAL = "total"
    const val PAYMENT = "payment"
}

object ReceiptForm {
    const val MERCHANT_MAX = 80
    const val ADDRESS_MAX = 200
    const val NUMBER_MAX = 40
    const val NOTE_MAX = 300
    const val ITEM_NAME_MAX = 80
    const val MAX_ITEMS = 200
    const val MAX_QUANTITY = 100_000.0

    fun quantityText(quantity: Double): String =
        if (quantity.isNaN() || quantity.isInfinite() || quantity <= 0) "1"
        else BigDecimal(quantity).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    fun parseQuantity(text: String): Double? =
        text.trim().takeIf { Regex("""\d{1,6}(\.\d{0,3})?|\.\d{1,3}""").matches(it) }?.toDoubleOrNull()?.takeIf { it > 0 && it <= MAX_QUANTITY }

    fun validateItem(name: String, quantity: String, unitPrice: String, amount: String) = ItemFormErrors(
        name = Validate.name(name, "Item name", ITEM_NAME_MAX),
        quantity = when {
            quantity.isBlank() -> "Quantity is required"
            parseQuantity(quantity) == null -> "Enter a quantity above zero, e.g. 2 or 1.250"
            else -> null
        },
        unitPrice = Validate.optionalAmount(unitPrice),
        amount = Validate.amount(amount, "Amount", allowZero = true),
    )

    fun itemsTotal(items: List<ItemDraft>): Long = items.sumOf { Money.parse(it.amount) ?: 0L }

    fun validate(draft: ReceiptDraft, today: Long): ReceiptFormErrors {
        val gstin = draft.gstin.trim().uppercase()
        return ReceiptFormErrors(
            merchant = Validate.name(draft.merchant, "Merchant", MERCHANT_MAX),
            address = Validate.maxLength(draft.address.trim(), ADDRESS_MAX, "Address"),
            phone = Validate.phone(draft.phone, required = false),
            gstin = if (gstin.isEmpty() || Gstin.isWellFormed(gstin)) null else "A GSTIN has 15 characters, e.g. 27AAPFU0939F1ZV",
            receiptNumber = Validate.maxLength(draft.receiptNumber.trim(), NUMBER_MAX, "Bill number"),
            date = when {
                draft.date == null -> "Date is required"
                draft.date > today -> "The date cannot be in the future"
                else -> null
            },
            subtotal = Validate.optionalAmount(draft.subtotal),
            tax = Validate.optionalAmount(draft.tax),
            discount = Validate.optionalAmount(draft.discount),
            total = Validate.amount(draft.total, "Total"),
            note = Validate.maxLength(draft.note.trim(), NOTE_MAX, "Note"),
            items = when {
                draft.items.size > MAX_ITEMS -> "A receipt can have at most $MAX_ITEMS items"
                draft.items.any { !validateItem(it.name, it.quantity, it.unitPrice, it.amount).ok } -> "Some items are incomplete. Open them and fix the marked fields."
                else -> null
            },
        )
    }

    /** A well-formed GSTIN whose check digit is wrong is usually one misread character: warn, do not block. */
    fun gstinWarning(text: String): String? {
        val g = text.trim().uppercase()
        return if (g.isNotEmpty() && Gstin.isWellFormed(g) && !Gstin.isValid(g)) "The check digit of this GSTIN does not match. Compare it with the paper." else null
    }

    fun balance(draft: ReceiptDraft): ReceiptMath.Balance = ReceiptMath.check(
        itemsMinor = if (draft.items.isEmpty()) null else itemsTotal(draft.items),
        subtotalMinor = Money.parse(draft.subtotal) ?: 0L,
        taxMinor = Money.parse(draft.tax) ?: 0L,
        discountMinor = Money.parse(draft.discount) ?: 0L,
        totalMinor = Money.parse(draft.total) ?: 0L,
    )

    /** Pre-fills the review form from what the parser read. Returns the draft and the fields to highlight. */
    fun fromParsed(p: ParsedReceipt, today: Long, newKey: () -> String): Pair<ReceiptDraft, Map<String, Confidence>> {
        val flags = LinkedHashMap<String, Confidence>()
        fun note(field: String, c: Confidence) { if (c != Confidence.FOUND) flags[field] = c }
        note(ReceiptFields.MERCHANT, p.merchant.confidence)
        note(ReceiptFields.ADDRESS, p.address.confidence)
        note(ReceiptFields.PHONE, p.phone.confidence)
        note(ReceiptFields.GSTIN, p.gstin.confidence)
        note(ReceiptFields.NUMBER, p.receiptNumber.confidence)
        note(ReceiptFields.TIME, p.minuteOfDay.confidence)
        note(ReceiptFields.SUBTOTAL, p.subtotalMinor.confidence)
        note(ReceiptFields.TAX, p.taxMinor.confidence)
        note(ReceiptFields.DISCOUNT, p.discountMinor.confidence)
        note(ReceiptFields.TOTAL, p.totalMinor.confidence)
        note(ReceiptFields.PAYMENT, p.paymentMethod.confidence)
        // A date in the future cannot be right: fall back to today and say so.
        val parsedDate = p.date.value
        val date = if (parsedDate == null || parsedDate > today) today else parsedDate
        if (parsedDate == null) flags[ReceiptFields.DATE] = Confidence.MISSING
        else if (parsedDate > today || p.date.confidence != Confidence.FOUND) flags[ReceiptFields.DATE] = Confidence.GUESSED
        val draft = ReceiptDraft(
            merchant = p.merchant.value, address = p.address.value, phone = p.phone.value, gstin = p.gstin.value,
            receiptNumber = p.receiptNumber.value, date = date, minuteOfDay = p.minuteOfDay.value,
            subtotal = Money.editable(p.subtotalMinor.value), tax = Money.editable(p.taxMinor.value),
            discount = Money.editable(p.discountMinor.value), total = Money.editable(p.totalMinor.value),
            paymentMethod = p.paymentMethod.value,
            items = p.items.take(MAX_ITEMS).map {
                ItemDraft(
                    key = newKey(), name = it.name, quantity = quantityText(it.quantity),
                    unitPrice = Money.editable(it.unitPriceMinor), amount = if (it.amountMinor == 0L) "0" else Money.editable(it.amountMinor),
                    needsCheck = it.confidence != Confidence.FOUND,
                )
            },
        )
        return draft to flags
    }

    /** Case-insensitive search over merchant, GSTIN, bill number and item names; every word must match somewhere. */
    fun matches(query: String, merchant: String, gstin: String, receiptNumber: String, itemNames: List<String>): Boolean {
        val words = query.trim().lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystack = (listOf(merchant, gstin, receiptNumber) + itemNames).joinToString("\n").lowercase()
        return words.all { haystack.contains(it) }
    }
}
