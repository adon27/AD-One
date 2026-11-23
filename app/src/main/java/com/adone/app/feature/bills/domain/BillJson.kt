package com.adone.app.feature.bills.domain

import com.adone.app.core.util.JsonSafe
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import org.json.JSONArray
import org.json.JSONObject

/** The bills file as JSON text. Decoding never throws and brings every value back into its allowed range. */
object BillJson {
    const val VERSION = 1

    fun encode(data: BillsData): String {
        val bills = JSONArray()
        data.bills.take(BillMath.MAX_BILLS).forEach { b ->
            bills.put(
                JSONObject().put("id", b.id).put("name", b.name).put("amount", b.amountMinor).put("category", b.category)
                    .put("cycle", b.cycle).put("customDays", b.customDays).put("nextDue", b.nextDue).put("anchorDay", b.anchorDay)
                    .put("method", b.method).put("autoPay", b.autoPay).put("notes", b.notes).put("active", b.active)
                    .put("remindDays", b.remindDays).put("createdAt", b.createdAt).put("updatedAt", b.updatedAt)
            )
        }
        val payments = JSONArray()
        data.payments.takeLast(BillMath.MAX_PAYMENTS).forEach { p ->
            payments.put(
                JSONObject().put("id", p.id).put("billId", p.billId).put("dueDate", p.dueDate).put("paidOn", p.paidOn)
                    .put("amount", p.amountMinor).put("inFinance", p.inFinance)
            )
        }
        return JSONObject().put("v", VERSION).put("bills", bills).put("payments", payments).toString()
    }

    /** Null when the text is not a bills file (or was written by a newer version of the app). */
    fun decode(text: String): BillsData? {
        val o = JsonSafe.obj(text) ?: return null
        if (o.optInt("v", 0) !in 1..VERSION) return null
        val bills = ArrayList<Bill>()
        val seen = HashSet<String>()
        val a = o.optJSONArray("bills")
        if (a != null) for (i in 0 until a.length()) {
            if (bills.size >= BillMath.MAX_BILLS) break
            val b = a.optJSONObject(i)?.let { billFrom(it) } ?: continue
            if (seen.add(b.id)) bills.add(b)
        }
        val payments = ArrayList<BillPayment>()
        val seenPayments = HashSet<String>()
        val p = o.optJSONArray("payments")
        if (p != null) for (i in maxOf(0, p.length() - BillMath.MAX_PAYMENTS) until p.length()) {
            val row = p.optJSONObject(i)?.let { paymentFrom(it) } ?: continue
            // A payment of a bill that no longer exists has nothing to be shown under.
            if (row.billId in seen && seenPayments.add(row.id)) payments.add(row)
        }
        return BillsData(bills, payments)
    }

    private fun billFrom(o: JSONObject): Bill? {
        val id = JsonSafe.id(o.optString("id", "")) ?: return null
        val name = JsonSafe.line(o, "name", BillMath.MAX_NAME).ifEmpty { return null }
        val due = JsonSafe.day(o, "nextDue") ?: return null
        return Bill(
            id = id, name = name, amountMinor = JsonSafe.amount(o, "amount"),
            category = JsonSafe.line(o, "category", BillMath.MAX_CATEGORY),
            cycle = o.optString("cycle", Cycle.MONTHLY).takeIf { it in Cycle.all } ?: Cycle.MONTHLY,
            customDays = o.optInt("customDays", 30).coerceIn(1, Cycle.MAX_CUSTOM_DAYS),
            nextDue = due, anchorDay = o.optInt("anchorDay", 0).coerceIn(0, 31),
            method = JsonSafe.line(o, "method", BillMath.MAX_METHOD), autoPay = o.optBoolean("autoPay", false),
            notes = JsonSafe.text(o, "notes", BillMath.MAX_NOTES), active = o.optBoolean("active", true),
            remindDays = o.optInt("remindDays", 3).coerceIn(-1, BillMath.MAX_REMIND_DAYS),
            createdAt = o.optLong("createdAt", 0).coerceAtLeast(0), updatedAt = o.optLong("updatedAt", 0).coerceAtLeast(0),
        )
    }

    private fun paymentFrom(o: JSONObject): BillPayment? {
        val id = JsonSafe.id(o.optString("id", "")) ?: return null
        val billId = JsonSafe.id(o.optString("billId", "")) ?: return null
        return BillPayment(
            id = id, billId = billId,
            dueDate = JsonSafe.day(o, "dueDate") ?: return null, paidOn = JsonSafe.day(o, "paidOn") ?: return null,
            amountMinor = JsonSafe.amount(o, "amount"), inFinance = o.optBoolean("inFinance", false),
        )
    }
}

/** What the bill form holds, as typed. */
data class BillInput(
    val name: String = "",
    val amount: String = "",
    val category: String = "",
    val cycle: String = Cycle.MONTHLY,
    val customDays: String = "30",
    val nextDue: Long? = null,
    val method: String = "",
    val autoPay: Boolean = false,
    val notes: String = "",
    val remind: Boolean = true,
    val remindDays: String = "3",
)

data class BillFormErrors(
    val name: String? = null, val amount: String? = null, val customDays: String? = null,
    val nextDue: String? = null, val remindDays: String? = null, val general: String? = null,
) {
    val ok get() = name == null && amount == null && customDays == null && nextDue == null && remindDays == null && general == null
}

object BillForm {
    fun validate(input: BillInput): BillFormErrors = BillFormErrors(
        name = Validate.name(input.name, "Name", max = BillMath.MAX_NAME),
        amount = Validate.amount(input.amount),
        customDays = if (input.cycle == Cycle.CUSTOM) Validate.positiveInt(input.customDays, "Days", max = Cycle.MAX_CUSTOM_DAYS) else null,
        nextDue = when {
            input.nextDue == null -> "Pick the next due date"
            !JsonSafe.validDay(input.nextDue) -> "Pick a date between 1970 and 2200"
            else -> null
        },
        remindDays = if (input.remind) Validate.optionalInt(input.remindDays, "Days", min = 0, max = BillMath.MAX_REMIND_DAYS) else null,
    )

    /** The bill the form describes, or null when the input is not valid. [existing] keeps its id and creation time. */
    fun build(input: BillInput, existing: Bill?, newId: String, now: Long): Bill? {
        if (!validate(input).ok) return null
        val due = input.nextDue ?: return null
        val amount = Money.parse(input.amount) ?: return null
        return Bill(
            id = existing?.id ?: newId,
            name = input.name.trim().replace('\n', ' ').take(BillMath.MAX_NAME),
            amountMinor = amount,
            category = input.category.trim().take(BillMath.MAX_CATEGORY),
            cycle = input.cycle.takeIf { it in Cycle.all } ?: Cycle.MONTHLY,
            customDays = input.customDays.trim().toIntOrNull()?.coerceIn(1, Cycle.MAX_CUSTOM_DAYS) ?: 30,
            nextDue = due,
            // A newly picked date sets the bill's own day of the month; an untouched date keeps the one it had
            // (a bill of the 31st that currently stands on 28 February stays a bill of the 31st).
            anchorDay = if (existing != null && existing.nextDue == due && existing.anchorDay in 1..31) existing.anchorDay
            else java.time.LocalDate.ofEpochDay(due).dayOfMonth,
            method = input.method.trim().take(BillMath.MAX_METHOD),
            autoPay = input.autoPay,
            notes = input.notes.trim().take(BillMath.MAX_NOTES),
            active = existing?.active ?: true,
            remindDays = if (!input.remind) -1 else input.remindDays.trim().toIntOrNull()?.coerceIn(0, BillMath.MAX_REMIND_DAYS) ?: 0,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
    }

    fun inputOf(bill: Bill): BillInput = BillInput(
        name = bill.name, amount = Money.editable(bill.amountMinor), category = bill.category, cycle = bill.cycle,
        customDays = bill.customDays.toString(), nextDue = bill.nextDue, method = bill.method, autoPay = bill.autoPay,
        notes = bill.notes, remind = bill.remindDays >= 0, remindDays = bill.remindDays.coerceAtLeast(0).toString(),
    )
}
