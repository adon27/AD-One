package com.adone.app.core.util

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/** Money is stored as Long minor units (1/100). Never use floating point for amounts. */
object Money {
    const val MAX_MINOR = 99_999_999_999_99L

    /** Parses user input such as "1,250.50" into minor units. Returns null when invalid or negative. */
    fun parse(input: String): Long? {
        val cleaned = input.trim().replace(",", "").replace(" ", "")
        if (cleaned.isEmpty()) return null
        if (!Regex("""\d{1,13}(\.\d{0,2})?|\.\d{1,2}""").matches(cleaned)) return null
        return try {
            BigDecimal(cleaned).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()
                .takeIf { it in 0..MAX_MINOR }
        } catch (e: ArithmeticException) {
            null
        } catch (e: NumberFormatException) {
            null
        }
    }

    private val fmt = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))

    /** "1,250.50" without a currency symbol. */
    fun plain(minor: Long): String = fmt.format(BigDecimal(minor).movePointLeft(2))

    /** Text suitable for pre-filling an edit field: "1250.5" → "1250.50", 0 → "". */
    fun editable(minor: Long): String =
        if (minor == 0L) "" else BigDecimal(minor).movePointLeft(2).setScale(2).toPlainString()

    fun format(minor: Long, symbol: String): String =
        if (minor < 0) "-$symbol${plain(-minor)}" else "$symbol${plain(minor)}"
}
