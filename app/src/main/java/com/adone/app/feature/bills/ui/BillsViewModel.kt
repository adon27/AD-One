package com.adone.app.feature.bills.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.newId
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.JsonSafe
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import com.adone.app.core.util.safely
import com.adone.app.feature.bills.data.BillsRepository
import com.adone.app.feature.bills.domain.Bill
import com.adone.app.feature.bills.domain.BillForm
import com.adone.app.feature.bills.domain.BillFormErrors
import com.adone.app.feature.bills.domain.BillInput
import com.adone.app.feature.bills.domain.BillMath
import com.adone.app.feature.bills.domain.BillPayment
import com.adone.app.feature.bills.domain.BillStatus
import com.adone.app.feature.bills.domain.BillTotals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class BillRow(val bill: Bill, val status: BillStatus, val lastPaid: BillPayment?)

data class BillsUiState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    val rows: List<BillRow> = emptyList(),
    val payments: List<BillPayment> = emptyList(),
    val totals: BillTotals = BillTotals(0, 0),
    val overdueCount: Int = 0,
    val overdueMinor: Long = 0,
    val next30Minor: Long = 0,
    val accounts: List<Account> = emptyList(),
    val categories: List<String> = emptyList(),
)

data class PayErrors(val amount: String? = null, val date: String? = null, val account: String? = null) {
    val ok get() = amount == null && date == null && account == null
}

class BillsViewModel(private val repo: BillsRepository) : ViewModel() {
    /** One sentence for the snackbar; the screen clears it once shown. */
    val message = MutableStateFlow<String?>(null)

    val state: StateFlow<BillsUiState> =
        combine(repo.observe(), repo.observeAccounts().catch { emit(emptyList()) }) { data, accounts ->
            val today = Dates.today()
            val active = data.bills.filter { it.active }
            val overdue = active.filter { it.nextDue < today }
            BillsUiState(
                loading = false, today = today,
                rows = BillMath.sorted(data.bills).map { b ->
                    BillRow(b, BillMath.status(b, today), BillMath.paymentsFor(data, b.id).firstOrNull())
                },
                payments = data.payments,
                totals = BillMath.totals(data.bills),
                overdueCount = overdue.size, overdueMinor = overdue.sumOf { it.amountMinor },
                next30Minor = active.filter { it.nextDue in today..(today + 30) }.sumOf { it.amountMinor },
                accounts = accounts,
                categories = data.bills.map { it.category }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.sortedBy { it.lowercase() }.take(12),
            )
        }.stateInVm(viewModelScope, BillsUiState())

    private fun run(failure: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            safely(failure) { block() }.messageOrNull()?.let { message.value = it }
        }
    }

    /** Returns the validation result; saves only when valid. */
    fun save(existing: Bill?, input: BillInput): BillFormErrors {
        val errors = BillForm.validate(input)
        if (!errors.ok) return errors
        if (existing == null && state.value.rows.size >= BillMath.MAX_BILLS) {
            return errors.copy(general = "You have reached the limit of ${BillMath.MAX_BILLS} bills. Delete one you no longer need first.")
        }
        val bill = BillForm.build(input, existing, newId(), System.currentTimeMillis())
            ?: return errors.copy(general = "Please check the form and try again.")
        run("The bill could not be saved. Please try again.") {
            if (!repo.save(bill)) message.value = "The bill could not be added: the list is full."
        }
        return errors
    }

    fun validatePay(amount: String, paidOn: Long?, addToFinance: Boolean, accountId: String?) = PayErrors(
        amount = Validate.amount(amount, allowZero = true),
        date = when {
            paidOn == null -> "Pick the date you paid"
            !JsonSafe.validDay(paidOn) -> "Pick a date between 1970 and 2200"
            paidOn > Dates.today() ->"The payment date cannot be in the future"
            else -> null
        },
        account = if (addToFinance && accountId == null) "Pick the account it was paid from" else null,
    )

    fun markPaid(bill: Bill, amount: String, paidOn: Long?, addToFinance: Boolean, accountId: String?): PayErrors {
        val errors = validatePay(amount, paidOn, addToFinance, accountId)
        if (!errors.ok) return errors
        val minor = Money.parse(amount) ?: return errors.copy(amount = "Enter a valid amount, e.g. 1250.50")
        val day = paidOn ?: return errors
        run("The payment could not be recorded. Please try again.") {
            val result = repo.markPaid(bill.id, day, minor, if (addToFinance) accountId else null)
            message.value = when {
                !result.saved -> "The payment could not be recorded. Please try again."
                addToFinance && !result.addedToFinance -> "Marked paid, but it could not be added to Finance."
                addToFinance -> "Marked paid and added to Finance."
                else -> "Marked paid."
            }
        }
        return errors
    }

    fun setActive(bill: Bill, active: Boolean) = run("That did not work. Please try again.") { repo.setActive(bill.id, active) }
    fun delete(bill: Bill) = run("The bill could not be deleted. Please try again.") { repo.delete(bill.id) }
    fun removePayment(payment: BillPayment) = run("The payment could not be removed. Please try again.") { repo.removePayment(payment.id) }
}
