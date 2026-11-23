package com.adone.app.feature.lend.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Person
import com.adone.app.core.database.entity.newId
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.JsonSafe
import com.adone.app.core.util.Money
import com.adone.app.core.util.safely
import com.adone.app.feature.lend.data.LendRepository
import com.adone.app.feature.lend.domain.LendEntry
import com.adone.app.feature.lend.domain.LendForm
import com.adone.app.feature.lend.domain.LendFormErrors
import com.adone.app.feature.lend.domain.LendInput
import com.adone.app.feature.lend.domain.LendMath
import com.adone.app.feature.lend.domain.LendTotals
import com.adone.app.feature.lend.domain.PersonBalance
import com.adone.app.feature.lend.domain.SplitForm
import com.adone.app.feature.lend.domain.SplitInput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class LendUiState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    val balances: List<PersonBalance> = emptyList(),
    val totals: LendTotals = LendTotals(0, 0),
    val entryCount: Int = 0,
    val people: List<Person> = emptyList(),
)

data class SettleErrors(val amount: String? = null, val date: String? = null) {
    val ok get() = amount == null && date == null
}

class LendViewModel(private val repo: LendRepository) : ViewModel() {
    /** One sentence for the snackbar; the screen clears it once shown. */
    val message = MutableStateFlow<String?>(null)

    val state: StateFlow<LendUiState> =
        combine(repo.observe(), repo.observePeople().catch { emit(emptyList()) }) { data, people ->
            val balances = LendMath.balances(data.entries)
            LendUiState(
                loading = false, today = Dates.today(), balances = balances, totals = LendMath.totals(balances),
                entryCount = data.entries.size, people = people,
            )
        }.stateInVm(viewModelScope, LendUiState())

    private fun run(failure: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            safely(failure) { block() }.messageOrNull()?.let { message.value = it }
        }
    }

    private fun full(adding: Int) = state.value.entryCount + adding > LendMath.MAX_ENTRIES

    /** Returns the validation result; saves only when valid. */
    fun save(existing: LendEntry?, input: LendInput): LendFormErrors {
        val errors = LendForm.validate(input, existing)
        if (!errors.ok) return errors
        if (existing == null && full(1)) {
            return errors.copy(general = "You have reached the limit of ${LendMath.MAX_ENTRIES} entries. Delete settled ones you no longer need first.")
        }
        val entry = LendForm.build(input, existing, newId(), System.currentTimeMillis())
            ?: return errors.copy(general = "Please check the form and try again.")
        run("The entry could not be saved. Please try again.") {
            if (repo.save(listOf(entry)) == 0) message.value = "The entry could not be added: the list is full."
        }
        return errors
    }

    /** Creates one entry per other person. Returns a sentence saying why not, or null when it was started. */
    fun createSplit(input: SplitInput): String? {
        SplitForm.compute(input).error?.let { return it }
        val entries = SplitForm.entries(input, { newId() }, System.currentTimeMillis())
        if (entries.isEmpty()) return "There is nothing to add."
        if (full(entries.size)) return "There is not enough room for ${entries.size} more entries. Delete settled ones you no longer need first."
        run("The split could not be saved. Please try again.") {
            val added = repo.save(entries)
            message.value = if (added == entries.size) "Added $added ${if (added == 1) "entry" else "entries"}." else "Only $added of ${entries.size} entries could be added."
        }
        return null
    }

    fun settle(entry: LendEntry, amount: String, date: Long?, note: String): SettleErrors {
        val minor = if (amount.isBlank()) null else Money.parse(amount)
        val errors = SettleErrors(
            amount = if (amount.isBlank()) "Amount is required" else LendMath.settleError(entry, minor),
            date = when {
                date == null -> "Pick the date"
                !JsonSafe.validDay(date) -> "Pick a date between 1970 and 2200"
                date < entry.date -> "The payment cannot be before the entry's date"
                else -> null
            },
        )
        if (!errors.ok || minor == null || date == null) return errors
        run("The payment could not be recorded. Please try again.") {
            repo.settle(entry.id, minor, date, note)?.let { message.value = it }
        }
        return errors
    }

    fun settleFully(entry: LendEntry) {
        if (entry.isSettled) return
        run("The payment could not be recorded. Please try again.") {
            repo.settle(entry.id, entry.outstandingMinor, maxOf(Dates.today(), entry.date), "")?.let { message.value = it }
        }
    }

    fun removeSettlement(entryId: String, settlementId: String) =
        run("The payment could not be removed. Please try again.") { repo.removeSettlement(entryId, settlementId) }

    fun delete(entry: LendEntry) = run("The entry could not be deleted. Please try again.") { repo.delete(entry.id) }

    fun say(text: String) { message.value = text }
}
