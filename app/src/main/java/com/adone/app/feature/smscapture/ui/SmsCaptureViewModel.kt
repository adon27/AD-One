package com.adone.app.feature.smscapture.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.util.Money
import com.adone.app.core.util.Validate
import com.adone.app.feature.smscapture.data.NewEntry
import com.adone.app.feature.smscapture.data.SmsCaptureRepository
import com.adone.app.feature.smscapture.data.SmsProposal
import com.adone.app.feature.smscapture.domain.AccountHints
import com.adone.app.feature.smscapture.domain.ParsedSms
import com.adone.app.feature.smscapture.domain.ProposalStatus
import com.adone.app.feature.smscapture.domain.SmsCategories
import com.adone.app.feature.smscapture.domain.SmsConfidence
import com.adone.app.feature.smscapture.domain.SmsDirection
import com.adone.app.feature.smscapture.domain.SmsMatch
import com.adone.app.feature.smscapture.domain.SmsNote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * One proposed transaction on screen. [amountMinor], [counterparty] and the category start as what the message
 * said and may be edited before adding. Held in memory only: after the app is closed the inbox is scanned again.
 */
data class SmsRow(
    val key: String,
    val sender: String,
    val receivedAt: Long,
    val parsed: ParsedSms,
    val snippet: String,
    val status: ProposalStatus,
    val reason: String?,
    val selected: Boolean,
    val amountMinor: Long,
    val counterparty: String,
    /** The user's own choice; only meaningful when [categoryChosen]. Otherwise the category is guessed. */
    val categoryId: String?,
    val categoryChosen: Boolean,
) {
    val hintKey: String get() = AccountHints.key(parsed.accountHint)

    /** Messages AD ONE is sure enough about to tick for the user. */
    val trusted: Boolean get() = status == ProposalStatus.NEW && parsed.confidence != SmsConfidence.LOW
}

data class SmsUiState(
    val periodDays: Int = SmsCaptureRepository.DEFAULT_PERIOD,
    val scanning: Boolean = false,
    val scanned: Boolean = false,
    val adding: Boolean = false,
    val rows: List<SmsRow> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val accountsLoaded: Boolean = false,
    val categories: List<FinCategory> = emptyList(),
    /** Account digits to AD ONE account id, as chosen by the user or suggested from account names. */
    val hintAccounts: Map<String, String> = emptyMap(),
    val read: Int = 0,
    val capped: Boolean = false,
    /** Shown once in a snackbar. */
    val message: String? = null,
    /** Outcome of the last "Add selected", kept on screen. */
    val result: String? = null,
) {
    val selectedCount: Int get() = rows.count { it.selected }
    val trustedCount: Int get() = rows.count { it.trusted }
    val allTrustedSelected: Boolean get() = rows.any { it.trusted } && rows.all { !it.trusted || it.selected }

    fun accountFor(row: SmsRow): Account? = hintAccounts[row.hintKey]?.let { id -> accounts.firstOrNull { it.id == id } }

    /** The category the row will be added with: the user's choice, else a guess among the existing categories. */
    fun categoryFor(row: SmsRow): FinCategory? {
        val wanted = if (row.parsed.direction == SmsDirection.CREDIT) TxType.INCOME else TxType.EXPENSE
        val id = if (row.categoryChosen) row.categoryId else SmsCategories.pick(
            row.parsed.categoryKey, row.parsed.direction, categories.map { SmsCategories.Option(it.id, it.name, it.kind == TxType.INCOME) },
        )
        return categories.firstOrNull { it.id == id && it.kind == wanted }
    }
}

data class SmsEditErrors(val amount: String? = null, val counterparty: String? = null) {
    val ok get() = amount == null && counterparty == null
}

class SmsCaptureViewModel(private val repo: SmsCaptureRepository) : ViewModel() {
    private val local = MutableStateFlow(SmsUiState(periodDays = repo.savedPeriod(), hintAccounts = repo.hintAccounts()))
    val state: StateFlow<SmsUiState> = local.asStateFlow()

    init {
        viewModelScope.launch {
            guarded { repo.observeAccounts().collect { list -> local.update { suggest(it.copy(accounts = list, accountsLoaded = true)) } } }
        }
        viewModelScope.launch {
            guarded { repo.observeCategories().collect { list -> local.update { it.copy(categories = list) } } }
        }
    }

    /** A failing database read must not take the screen down; cancellation still has to pass. */
    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            local.update { it.copy(message = "Finance data could not be loaded. Go back and open this screen again.") }
        }
    }

    /** Fills in an account for digits the user has not decided on, when exactly one account is named after them. */
    private fun suggest(s: SmsUiState): SmsUiState {
        if (s.accounts.isEmpty() || s.rows.isEmpty()) return s
        val names = s.accounts.map { it.id to it.name }
        val ids = s.accounts.mapTo(HashSet()) { it.id }
        val extra = HashMap<String, String>()
        for (row in s.rows) {
            val key = row.hintKey
            if (key in extra || s.hintAccounts[key] in ids) continue
            AccountHints.suggest(row.parsed.accountHint, names)?.let { extra[key] = it }
        }
        return if (extra.isEmpty()) s else s.copy(hintAccounts = s.hintAccounts + extra)
    }

    fun hasPermission(): Boolean = repo.hasPermission()

    fun setPeriod(days: Int) {
        if (days !in SmsCaptureRepository.PERIODS || days == local.value.periodDays || local.value.scanning || local.value.adding) return
        repo.savePeriod(days)
        local.update { it.copy(periodDays = days) }
        if (repo.hasPermission()) scan()
    }

    /** Opening the screen with permission already granted scans once; later scans are the user's tap. */
    fun scanIfNeeded() {
        if (!local.value.scanned) scan()
    }

    fun scan() {
        val s = local.value
        if (s.scanning || s.adding) return
        local.update { it.copy(scanning = true, message = null) }
        viewModelScope.launch {
            try {
                val found = repo.scan(s.periodDays)
                val matches = repo.classify(found.proposals)
                local.update { old ->
                    suggest(old.copy(rows = merge(old.rows, found.proposals, matches), scanned = true, read = found.read, capped = found.capped, result = null))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                local.update { it.copy(message = "AD ONE is not allowed to read messages. Allow it in the phone's settings and try again.") }
            } catch (t: Throwable) {
                // Throwable: a damaged inbox row or a huge inbox ends in an Error, not an Exception.
                local.update { it.copy(message = "The messages could not be read. Nothing was changed. Please try again.") }
            } finally {
                local.update { it.copy(scanning = false) }
            }
        }
    }

    /** Builds the rows of a fresh scan, keeping what the user had ticked or edited on rows that are still there. */
    private fun merge(old: List<SmsRow>, proposals: List<SmsProposal>, matches: List<SmsMatch>): List<SmsRow> {
        val before = old.associateBy { it.key }
        return proposals.mapIndexed { i, p ->
            val match = matches.getOrNull(i) ?: SmsMatch(ProposalStatus.NEW)
            val kept = before[p.key]
            val fresh = SmsRow(
                key = p.key, sender = p.sender, receivedAt = p.receivedAt, parsed = p.parsed, snippet = p.snippet,
                status = match.status, reason = match.reason, selected = false,
                amountMinor = p.parsed.amountMinor, counterparty = p.parsed.counterparty.orEmpty(), categoryId = null, categoryChosen = false,
            )
            when {
                match.status == ProposalStatus.ADDED -> fresh
                kept != null && kept.status == match.status -> fresh.copy(
                    selected = kept.selected, amountMinor = kept.amountMinor, counterparty = kept.counterparty,
                    categoryId = kept.categoryId, categoryChosen = kept.categoryChosen,
                )
                else -> fresh.copy(selected = fresh.trusted)
            }
        }.sortedWith(compareByDescending<SmsRow> { it.parsed.dateEpochDay }.thenByDescending { it.receivedAt })
    }

    fun toggle(key: String) = local.update { s ->
        s.copy(rows = s.rows.map { if (it.key == key && it.status != ProposalStatus.ADDED) it.copy(selected = !it.selected) else it })
    }

    /** Ticks every message AD ONE trusts, or clears every tick. Duplicates and doubtful ones are only ever ticked one by one. */
    fun selectAll(on: Boolean) = local.update { s ->
        s.copy(rows = s.rows.map { if (on) (if (it.trusted) it.copy(selected = true) else it) else it.copy(selected = false) })
    }

    fun setAccount(hintKey: String, accountId: String) {
        if (local.value.accounts.none { it.id == accountId }) return
        repo.rememberAccount(hintKey, accountId)
        local.update { it.copy(hintAccounts = it.hintAccounts + (hintKey to accountId)) }
    }

    fun validateEdit(amount: String, counterparty: String) = SmsEditErrors(
        amount = Validate.amount(amount),
        counterparty = Validate.maxLength(counterparty.trim(), 80, "Name"),
    )

    /** Returns the validation result; changes the row only when valid. [categoryId] null means "no category". */
    fun edit(key: String, amount: String, counterparty: String, categoryId: String?): SmsEditErrors {
        val errors = validateEdit(amount, counterparty)
        if (!errors.ok) return errors
        val minor = Money.parse(amount) ?: return errors.copy(amount = "Enter a valid amount, e.g. 1250.50")
        local.update { s ->
            s.copy(rows = s.rows.map {
                if (it.key == key && it.status != ProposalStatus.ADDED) {
                    it.copy(amountMinor = minor, counterparty = counterparty.trim(), categoryId = categoryId, categoryChosen = true)
                } else it
            })
        }
        return errors
    }

    fun addSelected() {
        val s = local.value
        if (s.adding || s.scanning) return
        val chosen = s.rows.filter { it.selected && it.status != ProposalStatus.ADDED }
        if (chosen.isEmpty()) {
            local.update { it.copy(message = "Nothing is selected. Tick the messages you want to add.") }
            return
        }
        val entries = chosen.mapNotNull { row ->
            val account = s.accountFor(row) ?: return@mapNotNull null
            NewEntry(
                key = row.key, accountId = account.id, direction = row.parsed.direction, amountMinor = row.amountMinor,
                categoryId = s.categoryFor(row)?.id,
                note = SmsNote.build(row.counterparty, row.parsed.reference, row.parsed.direction, row.parsed.instrument),
                date = row.parsed.dateEpochDay,
            )
        }
        val waiting = chosen.size - entries.size
        if (entries.isEmpty()) {
            local.update { it.copy(message = "Choose an account for these messages first (under Accounts).") }
            return
        }
        local.update { it.copy(adding = true, message = null) }
        viewModelScope.launch {
            try {
                val written = repo.add(entries)
                val text = buildString {
                    append(if (written.size == 1) "Added 1 transaction to Finance." else "Added ${written.size} transactions to Finance.")
                    val already = entries.size - written.size
                    if (already > 0) append(" $already had been added before or could not be added.")
                    if (waiting > 0) append(" $waiting still need an account (under Accounts).")
                }
                local.update { old ->
                    old.copy(
                        // Everything that was sent is settled now: written, or already in Finance.
                        rows = old.rows.map { r ->
                            if (r.key in written) r.copy(status = ProposalStatus.ADDED, reason = null, selected = false)
                            else if (entries.any { it.key == r.key }) r.copy(selected = false)
                            else r
                        },
                        message = text, result = text,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                local.update { it.copy(message = "The transactions could not be added. Nothing was changed.") }
            } finally {
                local.update { it.copy(adding = false) }
            }
        }
    }

    fun messageShown() = local.update { it.copy(message = null) }
}
