package com.adone.app.feature.vault.domain

/** Recognises the predictable parts of human-chosen passwords. Pure and deterministic. */
internal object PasswordPatterns {
    /** A common word is one pick out of a short list, however long it is. */
    private const val WORD_BITS = 7.0
    private const val YEAR_BITS = 7.0

    /** Frequent passwords and the words they are built from (lower case, letters only, 4+ characters). */
    private val COMMON: List<String> = listOf(
        "password", "passwort", "passw", "qwerty", "qwertz", "azerty", "letmein", "welcome", "admin", "administrator",
        "login", "master", "monkey", "dragon", "football", "baseball", "basketball", "soccer", "hockey", "iloveyou",
        "loveyou", "love", "sunshine", "princess", "shadow", "superman", "batman", "trustno", "access", "secret",
        "hello", "freedom", "whatever", "michael", "jordan", "jennifer", "thomas", "charlie", "robert", "daniel",
        "andrew", "jessica", "ashley", "nicole", "summer", "winter", "spring", "autumn", "monday", "friday",
        "sunday", "january", "february", "march", "april", "june", "july", "august", "september", "october",
        "november", "december", "computer", "internet", "google", "facebook", "samsung", "android", "apple", "pokemon",
        "starwars", "killer", "hunter", "ranger", "harley", "mustang", "ginger", "pepper", "cookie", "banana",
        "orange", "flower", "angel", "tiger", "eagle", "buster", "maggie", "bailey", "changeme", "default",
        "guest", "root", "user", "test", "pass", "india", "delhi", "mumbai", "cricket", "krishna",
        "money", "lucky", "happy", "family", "mother", "father", "baby", "king", "queen", "ninja",
        "zxcvbn", "asdf", "qazwsx", "abcd",
    ).sortedByDescending { it.length }

    /** Runs people type: keyboard rows, the alphabet and the digits (each also backwards). */
    private val RUNS: List<String> =
        listOf("qwertyuiop", "asdfghjkl", "zxcvbnm", "qwertzuiop", "abcdefghijklmnopqrstuvwxyz", "01234567890", "1234567890")
            .flatMap { listOf(it, it.reversed()) }

    /** Undoes the usual letter substitutions so "P@ssw0rd" is seen as "password". */
    private fun fold(c: Char): Char = when (val l = c.lowercaseChar()) {
        '0' -> 'o'
        '1', '!', '|' -> 'i'
        '3' -> 'e'
        '4', '@' -> 'a'
        '5', '$' -> 's'
        '7' -> 't'
        '8' -> 'b'
        '9' -> 'g'
        else -> l
    }

    private fun runLength(lower: String, start: Int): Int {
        // The same character repeated.
        var same = 1
        while (start + same < lower.length && lower[start + same] == lower[start]) same++
        var best = if (same >= 3) same else 0
        // The longest piece of a known run that starts here.
        var len = minOf(lower.length - start, 26)
        while (len >= 3 && len > best) {
            val piece = lower.substring(start, start + len)
            if (RUNS.any { it.contains(piece) }) best = len
            len--
        }
        return best
    }

    fun bits(password: String, perChar: Double): Double {
        val lower = String(CharArray(password.length) { password[it].lowercaseChar() })
        val folded = String(CharArray(password.length) { fold(password[it]) })
        var bits = 0.0
        var i = 0
        while (i < password.length) {
            val word = COMMON.firstOrNull { folded.startsWith(it, i) }
            if (word != null) {
                // Capitals and substitutions inside a known word add a guess or two, not real strength.
                val plain = password.regionMatches(i, word, 0, word.length)
                bits += WORD_BITS + if (plain) 0.0 else 2.0
                i += word.length
                continue
            }
            val run = runLength(lower, i)
            if (run >= 3) {
                bits += perChar + (run - 1)
                i += run
                continue
            }
            if (i + 4 <= lower.length && (lower.startsWith("19", i) || lower.startsWith("20", i)) && lower[i + 2].isDigit() && lower[i + 3].isDigit()) {
                bits += YEAR_BITS
                i += 4
                continue
            }
            bits += perChar
            i++
        }
        return bits
    }
}

/** One login as seen by the health check. [changedAt] is epoch millis, 0 when unknown. */
class HealthInput(val id: String, val password: String, val changedAt: Long)

class HealthReport(
    /** Groups of item ids that share one password (each group has at least two ids). */
    val reused: List<List<String>>,
    /** Ids whose password is rated "Weak" or "Very weak". */
    val weak: List<String>,
    /** Ids whose password was set more than [PasswordHealth.OLD_AFTER_DAYS] days ago. */
    val old: List<String>,
    /** Logins that have a password. */
    val checked: Int,
    /** Logins whose password age is not known, so they cannot be judged old. */
    val unknownAge: Int,
) {
    val reusedCount: Int get() = reused.sumOf { it.size }
    val allGood: Boolean get() = reused.isEmpty() && weak.isEmpty() && old.isEmpty()
}

/** Password health of the logins in the vault. Pure: works on values already in memory; the time is passed in. */
object PasswordHealth {
    const val OLD_AFTER_DAYS = 365
    private const val DAY_MS = 86_400_000L

    fun analyse(items: List<HealthInput>, now: Long): HealthReport {
        val withPassword = items.filter { it.password.isNotEmpty() }
        val reused = withPassword.groupBy { it.password }.values.filter { it.size > 1 }.map { g -> g.map { it.id } }
        val weak = withPassword.filter { PasswordGenerator.strength(it.password) <= PasswordStrength.WEAK }.map { it.id }
        val old = withPassword.filter { it.changedAt > 0 && now - it.changedAt > OLD_AFTER_DAYS * DAY_MS }.map { it.id }
        return HealthReport(reused, weak, old, checked = withPassword.size, unknownAge = withPassword.count { it.changedAt <= 0 })
    }
}
