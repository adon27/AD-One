package com.adone.app.feature.upi.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.UpiPayment
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Money
import com.adone.app.feature.upi.data.UpiRepository
import com.adone.app.feature.upi.domain.UpiFormErrors
import com.adone.app.feature.upi.domain.UpiLink
import com.adone.app.feature.upi.domain.UpiResponse
import com.adone.app.feature.upi.domain.UpiRules
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class UpiUiState(
    val loading: Boolean = true,
    val payments: List<UpiPayment> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val categories: List<FinCategory> = emptyList(),
    /** Payments whose Finance transaction still exists. */
    val loggedIds: Set<String> = emptySet(),
)

/** A payment that was saved as INITIATED and the link to hand to the UPI app. */
data class PreparedPayment(val payment: UpiPayment, val uri: String)

class UpiViewModel(private val repo: UpiRepository) : ViewModel() {
    val state: StateFlow<UpiUiState> =
        combine(repo.observePayments(), repo.observeAccounts(), repo.observeExpenseCategories(), repo.observeLoggedIds()) { payments, accounts, categories, logged ->
            UpiUiState(loading = false, payments = payments, accounts = accounts, categories = categories, loggedIds = logged)
        }.stateInVm(viewModelScope, UpiUiState())

    fun validate(vpa: String, name: String, amount: String, note: String): UpiFormErrors = UpiRules.validate(vpa, name, amount, note)

    /** Saves the payment as INITIATED and builds its link. Call only with input that passed [validate]. */
    suspend fun prepare(vpa: String, name: String, amount: String, note: String, merchantCode: String, accountId: String?, categoryId: String?): PreparedPayment? {
        if (!validate(vpa, name, amount, note).ok) return null
        val minor = Money.parse(amount) ?: return null
        val payment = repo.createInitiated(vpa.trim(), name.trim(), minor, note.trim(), accountId, categoryId.takeIf { accountId != null })
        return PreparedPayment(payment, UpiLink.build(payment.payeeVpa, payment.payeeName, payment.amountMinor, payment.note, payment.txnRef, merchantCode))
    }

    /** Called when the UPI app returns. [response] is its `response` extra, often null. */
    fun onResult(paymentId: String, response: String?) = viewModelScope.launch {
        val payment = repo.get(paymentId) ?: return@launch
        repo.applyOutcome(paymentId, UpiResponse.parse(response, payment.txnRef))
    }

    fun markPaid(paymentId: String) = viewModelScope.launch { repo.markPaid(paymentId) }
    fun markNotPaid(paymentId: String) = viewModelScope.launch { repo.markNotPaid(paymentId) }
    fun markUnconfirmed(paymentId: String) = viewModelScope.launch { repo.markUnconfirmed(paymentId) }
    fun delete(paymentId: String) = viewModelScope.launch { repo.delete(paymentId) }
}
