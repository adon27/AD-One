package com.adone.app.feature.receipts.domain

/** GSTIN (Indian GST registration number): format, check digit and repair of common OCR confusions. Pure Kotlin. */
object Gstin {
    private const val CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"

    /** 2 digits state, 5 letters + 4 digits + 1 letter (PAN), entity code, 'Z', check character. */
    val PATTERN = Regex("""\d{2}[A-Z]{5}\d{4}[A-Z][A-Z\d]Z[A-Z\d]""")

    data class Match(val value: String, val checkDigitValid: Boolean)

    fun isWellFormed(value: String): Boolean = PATTERN.matches(value)

    /** The check character for the first 14 characters, or null when they contain something else than 0-9 A-Z. */
    fun checkChar(first14: String): Char? {
        if (first14.length < 14) return null
        var sum = 0
        for (i in 0 until 14) {
            val v = CHARS.indexOf(first14[i])
            if (v < 0) return null
            val p = v * (if (i % 2 == 0) 1 else 2)
            sum += p / 36 + p % 36
        }
        return CHARS[(36 - sum % 36) % 36]
    }

    fun isValid(value: String): Boolean = isWellFormed(value) && checkChar(value) == value[14]

    private val toDigit = mapOf('O' to '0', 'Q' to '0', 'D' to '0', 'I' to '1', 'L' to '1', 'S' to '5', 'B' to '8', 'Z' to '2', 'G' to '6')
    private val toLetter = mapOf('0' to 'O', '1' to 'I', '5' to 'S', '8' to 'B', '2' to 'Z', '6' to 'G')
    private val twins = mapOf('O' to '0', '0' to 'O', 'I' to '1', '1' to 'I', 'S' to '5', '5' to 'S', 'B' to '8', '8' to 'B', 'Z' to '2', '2' to 'Z')

    /**
     * Repairs a 15-character candidate read by OCR: where the format demands a digit, look-alike letters become
     * digits (O→0, I→1, S→5 …) and the other way round. Returns null when it still is not a GSTIN.
     * The two free positions (entity code and check character) are only changed when that makes the check digit valid.
     */
    fun normalize(candidate: String): Match? {
        val c = candidate.uppercase()
        if (c.length != 15 || !c.all { it in CHARS }) return null
        val sb = StringBuilder(15)
        for (i in 0 until 15) {
            val ch = c[i]
            sb.append(
                when (i) {
                    0, 1, 7, 8, 9, 10 -> toDigit[ch] ?: ch
                    2, 3, 4, 5, 6, 11 -> toLetter[ch] ?: ch
                    13 -> if (ch == '2' || ch == '7') 'Z' else ch
                    else -> ch
                }
            )
        }
        val fixed = sb.toString()
        if (!isWellFormed(fixed)) return null
        if (isValid(fixed)) return Match(fixed, true)
        for (a in listOfNotNull(fixed[12], twins[fixed[12]])) {
            for (b in listOfNotNull(fixed[14], twins[fixed[14]])) {
                val v = fixed.substring(0, 12) + a + 'Z' + b
                if (isValid(v)) return Match(v, true)
            }
        }
        return Match(fixed, false)
    }

    /** Finds the first GSTIN in a line of receipt text, tolerating spaces inside it when the line is labelled GST. */
    fun find(line: String): Match? {
        val upper = line.uppercase()
        var weak: Match? = null
        for (m in Regex("""(?<![A-Z0-9])[A-Z0-9]{15}(?![A-Z0-9])""").findAll(upper)) {
            val n = normalize(m.value) ?: continue
            if (n.checkDigitValid) return n
            if (weak == null) weak = n
        }
        val label = Regex("""GST\s*(?:IN|TIN)?\s*(?:NO|NUMBER|NUM|REG(?:N)?)?[\s.:#\-]*""").find(upper)
        if (label != null) {
            val tail = upper.substring(label.range.last + 1).filter { it in CHARS }
            if (tail.length >= 15) {
                val n = normalize(tail.take(15))
                if (n != null && (n.checkDigitValid || weak == null)) return n
            }
        }
        return weak
    }
}
