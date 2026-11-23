package com.adone.app.feature.expiry.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.newId
import com.adone.app.core.hub.HubItem
import com.adone.app.core.ui.stateInVm
import com.adone.app.core.util.Dates
import com.adone.app.core.util.safely
import com.adone.app.feature.expiry.data.ExpiryRepository
import com.adone.app.feature.expiry.domain.ExpiryForm
import com.adone.app.feature.expiry.domain.ExpiryFormErrors
import com.adone.app.feature.expiry.domain.ExpiryGroup
import com.adone.app.feature.expiry.domain.ExpiryInput
import com.adone.app.feature.expiry.domain.ExpiryItem
import com.adone.app.feature.expiry.domain.ExpiryRow
import com.adone.app.feature.expiry.domain.ExpiryRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class ExpiryUiState(
    val loading: Boolean = true,
    val today: Long = Dates.today(),
    val groups: List<Pair<ExpiryGroup, List<ExpiryRow>>> = emptyList(),
    val items: List<ExpiryItem> = emptyList(),
    val expiredCount: Int = 0,
    val within30Count: Int = 0,
)

class ExpiryViewModel(private val repo: ExpiryRepository) : ViewModel() {
    /** One sentence for the snackbar; the screen clears it once shown. */
    val message = MutableStateFlow<String?>(null)

    private val hub = MutableStateFlow<List<HubItem>>(emptyList())

    val state: StateFlow<ExpiryUiState> =
        combine(repo.observe(), repo.observeVehicleDocs().catch { emit(emptyList()) }, hub) { data, docs, hubItems ->
            val today = Dates.today()
            val rows = ExpiryRules.merge(data.items, docs, ExpiryRepository.VEHICLE_ROUTE, hubItems) { Dates.epochDayOf(it) }
            val groups = ExpiryRules.grouped(rows, today)
            ExpiryUiState(
                loading = false, today = today, groups = groups, items = data.items,
                expiredCount = groups.firstOrNull { it.first == ExpiryGroup.EXPIRED }?.second?.size ?: 0,
                within30Count = groups.firstOrNull { it.first == ExpiryGroup.WITHIN_30 }?.second?.size ?: 0,
            )
        }.stateInVm(viewModelScope, ExpiryUiState())

    init { refresh() }

    /** Asks the other features again what they have that expires. */
    fun refresh() {
        viewModelScope.launch {
            safely { repo.hubItems() }.valueOrNull()?.let { hub.value = it }
        }
    }

    private fun run(failure: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            safely(failure) { block() }.messageOrNull()?.let { message.value = it }
        }
    }

    /** Returns the validation result; saves only when valid. */
    fun save(existing: ExpiryItem?, input: ExpiryInput): ExpiryFormErrors {
        val errors = ExpiryForm.validate(input)
        if (!errors.ok) return errors
        if (existing == null && state.value.items.size >= ExpiryRules.MAX_ITEMS) {
            return errors.copy(general = "You have reached the limit of ${ExpiryRules.MAX_ITEMS} entries. Delete one you no longer need first.")
        }
        val item = ExpiryForm.build(input, existing, newId(), System.currentTimeMillis())
            ?: return errors.copy(general = "Please check the form and try again.")
        run("The entry could not be saved. Please try again.") {
            if (!repo.save(item)) message.value = "The entry could not be added: the list is full."
        }
        return errors
    }

    fun renew(item: ExpiryItem) = run("That did not work. Please try again.") {
        repo.renew(item.id)
        message.value = "Moved on by one year."
    }

    fun delete(item: ExpiryItem) = run("The entry could not be deleted. Please try again.") { repo.delete(item.id) }

    fun say(text: String) { message.value = text }
}
