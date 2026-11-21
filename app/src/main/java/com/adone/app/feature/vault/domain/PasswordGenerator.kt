package com.adone.app.feature.vault.domain

import java.security.SecureRandom
import kotlin.math.ln

data class PasswordOptions(
    val length: Int = 20,
    val upper: Boolean = true,
    val lower: Boolean = true,
    val digits: Boolean = true,
    val symbols: Boolean = true,
) {
    val anyClass get() = upper || lower || digits || symbols
}

enum class PasswordStrength(val label: String) {
    NONE("No password"),
    VERY_WEAK("Very weak"),
    WEAK("Weak"),
    FAIR("Fair"),
    STRONG("Strong"),
    VERY_STRONG("Very strong"),
}

/** Cryptographically random passwords and a rough strength estimate (unit tested). */
object PasswordGenerator {
    const val MIN_LENGTH = 8
    const val MAX_LENGTH = 64

    const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    const val DIGITS = "0123456789"
    const val SYMBOLS = "!@#%^&*()-_=+[]{};:,.?/"

    fun classesOf(options: PasswordOptions): List<String> = buildList {
        if (options.upper) add(UPPER)
        if (options.lower) add(LOWER)
        if (options.digits) add(DIGITS)
        if (options.symbols) add(SYMBOLS)
    }

    /**
     * Generates a password of `options.length` (clamped to 8..64) that contains at least one character
     * of every selected class.
     * @throws IllegalArgumentException when no character class is selected.
     */
    fun generate(options: PasswordOptions, random: SecureRandom = SecureRandom()): String {
        val classes = classesOf(options)
        require(classes.isNotEmpty()) { "Select at least one character type" }
        val length = options.length.coerceIn(MIN_LENGTH, MAX_LENGTH)
        val pool = classes.joinToString("")
        val chars = CharArray(length)
        // One guaranteed character per selected class, the rest from the whole pool …
        classes.forEachIndexed { i, cls -> chars[i] = cls[random.nextInt(cls.length)] }
        for (i in classes.size until length) chars[i] = pool[random.nextInt(pool.length)]
        // … then a Fisher–Yates shuffle so the guaranteed characters are not at predictable positions.
        for (i in length - 1 downTo 1) {
            val j = random.nextInt(i + 1)
            val t = chars[i]; chars[i] = chars[j]; chars[j] = t
        }
        return String(chars)
    }

    /**
     * Rough entropy estimate in bits. Two estimates are made and the lower one wins:
     *  - the classic one: effective length × log2(size of the character pool in use);
     *  - a pattern-aware one, in which a common word ("password", also written "P@ssw0rd"), a keyboard or
     *    alphabet run ("qwerty", "123", "aaa") or a year counts as one guessable unit instead of that many
     *    random characters. This is what keeps `Password123!` from being rated strong.
     */
    fun entropyBits(password: String): Double {
        if (password.isEmpty()) return 0.0
        var pool = 0
        if (password.any { it in 'A'..'Z' }) pool += 26
        if (password.any { it in 'a'..'z' }) pool += 26
        if (password.any { it in '0'..'9' }) pool += 10
        if (password.any { !(it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9') }) pool += 33
        val perChar = ln(pool.toDouble()) / ln(2.0)
        // Repeated characters add little: "aaaaaaaaaaaa" must not score like 12 random letters.
        val effectiveLength = minOf(password.length, password.toSet().size * 2)
        return minOf(effectiveLength * perChar, PasswordPatterns.bits(password, perChar))
    }

    fun strength(password: String): PasswordStrength {
        if (password.isEmpty()) return PasswordStrength.NONE
        val bits = entropyBits(password)
        return when {
            bits < 28 -> PasswordStrength.VERY_WEAK
            bits < 40 -> PasswordStrength.WEAK
            bits < 60 -> PasswordStrength.FAIR
            bits < 90 -> PasswordStrength.STRONG
            else -> PasswordStrength.VERY_STRONG
        }
    }
}
