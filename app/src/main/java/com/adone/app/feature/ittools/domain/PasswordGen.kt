package com.adone.app.feature.ittools.domain

import java.security.SecureRandom
import kotlin.math.ln

data class PasswordOptions(
    val length: Int = 20,
    val lower: Boolean = true,
    val upper: Boolean = true,
    val digits: Boolean = true,
    val symbols: Boolean = true,
    /** Leaves out characters that are easy to confuse when read aloud or typed from paper: I l 1 | O 0 o and quotes. */
    val excludeLookAlikes: Boolean = false,
    /** Guarantees at least one character from every chosen class (most password rules demand it). */
    val requireEach: Boolean = true,
)

data class PassphraseOptions(val words: Int = 5, val separator: String = "-", val capitalise: Boolean = false, val addNumber: Boolean = false)

data class Strength(val label: String, val fraction: Float, val level: Int)

/**
 * Generators take a [SecureRandom] and nothing else: no seed, no clock, no fallback to a weaker source.
 * Nothing here stores or logs what it produces.
 */
object PasswordGen {
    const val MIN_LENGTH = 8
    const val MAX_LENGTH = 128
    const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    const val DIGITS = "0123456789"
    const val SYMBOLS = "!@#$%^&*()-_=+[]{};:,.?/~|'\"`<>\\"
    const val LOOK_ALIKES = "Il1|O0o'\"`"

    /** The character sets in use, each already without look-alikes when those are excluded. Empty sets are dropped. */
    fun classes(o: PasswordOptions): List<String> = listOfNotNull(
        LOWER.takeIf { o.lower }, UPPER.takeIf { o.upper }, DIGITS.takeIf { o.digits }, SYMBOLS.takeIf { o.symbols },
    ).map { set -> if (o.excludeLookAlikes) set.filter { it !in LOOK_ALIKES } else set }.filter { it.isNotEmpty() }

    /** Null when no character class is selected. The length is clamped to [MIN_LENGTH]..[MAX_LENGTH]. */
    fun random(o: PasswordOptions, rnd: SecureRandom = SecureRandom()): String? {
        val sets = classes(o)
        if (sets.isEmpty()) return null
        val length = o.length.coerceIn(MIN_LENGTH, MAX_LENGTH)
        val pool = sets.joinToString("")
        val out = CharArray(length)
        var filled = 0
        if (o.requireEach) for (set in sets) out[filled++] = set[rnd.nextInt(set.length)]
        while (filled < length) out[filled++] = pool[rnd.nextInt(pool.length)]
        // Fisher-Yates, so the guaranteed characters do not sit at the front.
        for (i in length - 1 downTo 1) {
            val j = rnd.nextInt(i + 1)
            val t = out[i]; out[i] = out[j]; out[j] = t
        }
        return String(out)
    }

    fun passphrase(wordList: List<String>, o: PassphraseOptions, rnd: SecureRandom = SecureRandom()): String? {
        if (wordList.size < 2) return null
        val count = o.words.coerceIn(3, 12)
        val words = List(count) { wordList[rnd.nextInt(wordList.size)].let { w -> if (o.capitalise) w.replaceFirstChar { it.uppercaseChar() } else w } }.toMutableList()
        if (o.addNumber) {
            val at = rnd.nextInt(count)
            words[at] = words[at] + rnd.nextInt(10)
        }
        return words.joinToString(o.separator.take(3))
    }

    fun pin(length: Int, rnd: SecureRandom = SecureRandom()): String {
        val n = length.coerceIn(4, 12)
        return String(CharArray(n) { DIGITS[rnd.nextInt(10)] })
    }

    private fun log2(x: Double) = ln(x) / ln(2.0)

    /** length × log2(pool size): the bits an attacker who knows the settings still has to guess. */
    fun entropyRandom(o: PasswordOptions): Double {
        val pool = classes(o).sumOf { it.length }
        return if (pool < 2) 0.0 else o.length.coerceIn(MIN_LENGTH, MAX_LENGTH) * log2(pool.toDouble())
    }

    fun entropyPassphrase(listSize: Int, o: PassphraseOptions): Double {
        if (listSize < 2) return 0.0
        val count = o.words.coerceIn(3, 12)
        // The digit adds its value (10 choices) and its position (one of the words).
        return count * log2(listSize.toDouble()) + if (o.addNumber) log2(10.0 * count) else 0.0
    }

    fun entropyPin(length: Int): Double = length.coerceIn(4, 12) * log2(10.0)

    fun strength(bits: Double): Strength = when {
        bits < 40 -> Strength("Weak", (bits / 128).toFloat().coerceIn(0.04f, 1f), 0)
        bits < 60 -> Strength("Fair", (bits / 128).toFloat(), 1)
        bits < 80 -> Strength("Good", (bits / 128).toFloat(), 2)
        bits < 110 -> Strength("Strong", (bits / 128).toFloat(), 3)
        else -> Strength("Very strong", (bits / 128).toFloat().coerceAtMost(1f), 4)
    }

    /** Words from the bundled list: lower-case a-z only, one per line. Anything else in the file is ignored. */
    fun parseWords(text: String): List<String> = text.lineSequence().map { it.trim() }.filter { w -> w.length in 3..10 && w.all { it in 'a'..'z' } }.distinct().toList()
}
