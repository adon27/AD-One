package com.adone.app.feature.smscapture.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.adone.app.core.database.AppDatabase
import com.adone.app.core.database.entity.Account
import com.adone.app.core.database.entity.FinCategory
import com.adone.app.core.database.entity.Transaction
import com.adone.app.core.database.entity.TxType
import com.adone.app.core.di.AppContainer
import com.adone.app.core.ui.Routes
import com.adone.app.core.util.Dates
import com.adone.app.core.util.Money
import com.adone.app.feature.smscapture.domain.BankSmsParser
import com.adone.app.feature.smscapture.domain.Candidate
import com.adone.app.feature.smscapture.domain.KnownTx
import com.adone.app.feature.smscapture.domain.KnownUpi
import com.adone.app.feature.smscapture.domain.ParsedSms
import com.adone.app.feature.smscapture.domain.SmsDirection
import com.adone.app.feature.smscapture.domain.SmsKey
import com.adone.app.feature.smscapture.domain.SmsMatch
import com.adone.app.feature.smscapture.domain.SmsMatcher
import com.adone.app.feature.smscapture.domain.squash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One bank message that parsed. [snippet] is the start of its text and lives in memory only. */
data class SmsProposal(val key: String, val sender: String, val receivedAt: Long, val parsed: ParsedSms, val snippet: String)

/** @param read how many inbox messages were looked at; @param capped true when the inbox held more than the limit. */
data class ScanResult(val proposals: List<SmsProposal>, val read: Int, val capped: Boolean)

/** A reviewed proposal ready to become a Finance transaction. */
data class NewEntry(
    val key: String, val accountId: String, val direction: SmsDirection, val amountMinor: Long,
    val categoryId: String?, val note: String, val date: Long,
)

/**
 * Reads bank messages from the phone's inbox and writes the ones the user accepts into Finance.
 *
 * Privacy rules this class keeps: the inbox is read only inside [scan], which only the open screen calls;
 * message text is parsed in memory and never written to the database, a file, preferences or the log;
 * what is stored for a message is its hash ([SmsKey]) in `Transaction.sourceId` and the resulting transaction.
 */
class SmsCaptureRepository(private val context: Context, private val db: AppDatabase) {
    constructor(c: AppContainer) : this(c.appContext, c.db)

    private val accounts = db.accountDao()
    private val categories = db.finCategoryDao()
    private val transactions = db.transactionDao()
    private val upiPayments = db.upiPaymentDao()
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** Accounts a transaction can be added to (archived ones are left out). */
    fun observeAccounts(): Flow<List<Account>> = accounts.observeAll().map { list -> list.filter { !it.archived } }
    fun observeCategories(): Flow<List<FinCategory>> = categories.observeAll()

    // ── Remembered choices (no message content) ──

    fun savedPeriod(): Int = try { prefs.getInt(KEY_PERIOD, DEFAULT_PERIOD).takeIf { it in PERIODS } ?: DEFAULT_PERIOD } catch (t: Throwable) { DEFAULT_PERIOD }

    fun savePeriod(days: Int) {
        try { prefs.edit().putInt(KEY_PERIOD, days).apply() } catch (t: Throwable) { /* a lost preference is not worth failing for */ }
    }

    /** Account digits ("1234", or [com.adone.app.feature.smscapture.domain.AccountHints.NONE]) to the AD ONE account id chosen for them. */
    fun hintAccounts(): Map<String, String> = try {
        prefs.all.mapNotNull { (k, v) -> if (k.startsWith(KEY_HINT) && v is String) k.removePrefix(KEY_HINT) to v else null }.toMap()
    } catch (t: Throwable) {
        emptyMap()
    }

    fun rememberAccount(hintKey: String, accountId: String) {
        try { prefs.edit().putString(KEY_HINT + hintKey, accountId).apply() } catch (t: Throwable) { /* asked again next time */ }
    }

    // ── Reading ──

    /**
     * Reads the inbox for the last [periodDays] days, newest first, and keeps what parses as a transaction.
     * At most [MAX_MESSAGES] messages are looked at, one row at a time, so a huge inbox cannot exhaust memory.
     * Throws SecurityException when the permission is missing or was taken away meanwhile.
     */
    suspend fun scan(periodDays: Int, now: Long = System.currentTimeMillis()): ScanResult = withContext(Dispatchers.IO) {
        val since = now - periodDays.coerceIn(1, 366) * DAY_MS
        val zone = Dates.zone()
        val out = ArrayList<SmsProposal>()
        val seen = HashSet<String>()
        var read = 0
        var capped = false
        val cursor = context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} >= ?", arrayOf(since.toString()), "${Telephony.Sms.DATE} DESC",
        ) ?: throw IllegalStateException("The messages provider returned nothing")
        cursor.use { c ->
            val iAddress = c.getColumnIndex(Telephony.Sms.ADDRESS)
            val iBody = c.getColumnIndex(Telephony.Sms.BODY)
            val iDate = c.getColumnIndex(Telephony.Sms.DATE)
            if (iBody < 0 || iDate < 0) return@use
            while (c.moveToNext()) {
                if (read >= MAX_MESSAGES) { capped = true; break }
                read++
                if (read % 200 == 0) ensureActive()
                // One unreadable row (an oversized or damaged message) is skipped, not fatal.
                val body: String? = try { c.getString(iBody) } catch (t: Throwable) { null }
                if (body == null || body.length > BankSmsParser.MAX_BODY) continue
                val sender: String = try { if (iAddress >= 0) c.getString(iAddress).orEmpty() else "" } catch (t: Throwable) { "" }
                val date: Long = try { c.getLong(iDate) } catch (t: Throwable) { continue }
                val parsed = BankSmsParser.parse(sender, body, date, zone) ?: continue
                val key = SmsKey.of(sender, body, date)
                // Some phones store the same message twice (dual SIM, restored backups).
                if (seen.add(key)) out += SmsProposal(key, sender.take(40), date, parsed, squash(body).take(SNIPPET_CHARS))
            }
        }
        ScanResult(out, read, capped)
    }

    // ── Comparing with what Finance already has ──

    /**
     * Keys of every message ever added, read with plain SQL because the DAO only returns live rows:
     * a transaction the user deleted afterwards must not be offered again.
     */
    private fun addedKeys(): Set<String> {
        val out = HashSet<String>()
        db.openHelper.readableDatabase.query("SELECT sourceId FROM transactions WHERE sourceId LIKE '$KEY_PREFIX%'").use { c ->
            while (c.moveToNext()) c.getString(0)?.let { out += it }
        }
        return out
    }

    /** New / already added / looks like a duplicate / personal number, in the order of [proposals]. */
    suspend fun classify(proposals: List<SmsProposal>): List<SmsMatch> = withContext(Dispatchers.IO) {
        val added = addedKeys()
        val live = transactions.getAll()
        val liveIds = live.mapTo(HashSet()) { it.id }
        val loggedUpi = live.filter { it.sourceModule == Routes.UPI }.mapNotNullTo(HashSet()) { it.sourceId }
        val known = live.map { tx ->
            KnownTx(
                amountMinor = tx.amountMinor, date = tx.date,
                direction = when (tx.type) {
                    TxType.EXPENSE -> SmsDirection.DEBIT
                    TxType.INCOME -> SmsDirection.CREDIT
                    else -> null
                },
                fromUpi = tx.sourceModule == Routes.UPI,
                smsKey = tx.sourceId?.takeIf { it.startsWith(KEY_PREFIX) },
            )
        }
        val upi = upiPayments.getAll().map { p ->
            KnownUpi(listOf(p.txnRef, p.upiTxnId), logged = p.id in loggedUpi || (p.transactionId != null && p.transactionId in liveIds))
        }
        SmsMatcher.classify(
            proposals.map { Candidate(it.key, it.parsed.direction, it.parsed.amountMinor, it.parsed.dateEpochDay, it.parsed.reference, it.parsed.confidence, it.parsed.fromPersonalNumber) },
            added, known, upi,
        )
    }

    // ── Writing ──

    /**
     * Adds the entries as ordinary Finance transactions in one database transaction and returns the keys that
     * were written. An entry is skipped when its key was added before (so running this twice adds nothing the
     * second time), when its account no longer exists, or when its amount is not a valid amount.
     */
    suspend fun add(entries: List<NewEntry>): Set<String> = withContext(Dispatchers.IO) {
        WRITE_LOCK.withLock {
            val added = addedKeys()
            val liveAccounts = accounts.getAll().mapTo(HashSet()) { it.id }
            val kinds = categories.getAll().associate { it.id to it.kind }
            val now = System.currentTimeMillis()
            val taken = HashSet<String>()
            val rows = ArrayList<Transaction>()
            for (e in entries) {
                if (!e.key.startsWith(KEY_PREFIX) || e.key in added || e.key in taken) continue
                if (e.accountId !in liveAccounts || e.amountMinor <= 0 || e.amountMinor > Money.MAX_MINOR) continue
                taken += e.key
                val type = if (e.direction == SmsDirection.CREDIT) TxType.INCOME else TxType.EXPENSE
                rows += Transaction(
                    accountId = e.accountId, type = type, amountMinor = e.amountMinor,
                    // Same rule as the Finance form: a category must be of the transaction's own kind.
                    categoryId = e.categoryId?.takeIf { kinds[it] == type },
                    note = e.note.trim().take(200), date = e.date,
                    // sourceModule stays null so the row reads like one typed in by hand; the key alone marks it.
                    sourceModule = null, sourceId = e.key, createdAt = now, updatedAt = now,
                )
            }
            // One @Upsert call is one SQLite transaction: either every row is written or none.
            if (rows.isNotEmpty()) transactions.upsertAll(rows)
            taken
        }
    }

    companion object {
        /** SharedPreferences file with the period and the account chosen per account number. "Erase all data" should clear it. */
        const val PREFS = "smscapture_prefs"
        private const val KEY_PERIOD = "period_days"
        private const val KEY_HINT = "account_for_"
        private const val KEY_PREFIX = "sms:"

        val PERIODS = listOf(7, 30, 90, 365)
        const val DEFAULT_PERIOD = 30
        const val MAX_MESSAGES = 5_000
        private const val SNIPPET_CHARS = 140
        private const val DAY_MS = 86_400_000L

        /** One writer at a time in the whole process, so two quick taps cannot both pass the "already added" check. */
        private val WRITE_LOCK = Mutex()
    }
}
