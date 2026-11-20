package com.adone.app.core.util

/** Small, pure validators shared by all forms. Each returns an error message or null when valid. */
object Validate {
    fun required(value: String, label: String = "This field"): String? =
        if (value.isBlank()) "$label is required" else null

    fun maxLength(value: String, max: Int, label: String = "This field"): String? =
        if (value.length > max) "$label must be at most $max characters" else null

    fun name(value: String, label: String = "Name", max: Int = 80): String? =
        required(value, label) ?: maxLength(value.trim(), max, label)

    fun amount(value: String, label: String = "Amount", allowZero: Boolean = false): String? {
        if (value.isBlank()) return "$label is required"
        val minor = Money.parse(value) ?: return "Enter a valid amount, e.g. 1250.50"
        return if (!allowZero && minor == 0L) "$label must be greater than zero" else null
    }

    fun optionalAmount(value: String): String? =
        if (value.isBlank()) null else if (Money.parse(value) == null) "Enter a valid amount, e.g. 1250.50" else null

    fun positiveInt(value: String, label: String = "Value", max: Int = 1_000_000): String? {
        if (value.isBlank()) return "$label is required"
        val n = value.trim().toIntOrNull() ?: return "$label must be a whole number"
        return when {
            n <= 0 -> "$label must be greater than zero"
            n > max -> "$label must be at most $max"
            else -> null
        }
    }

    fun optionalInt(value: String, label: String = "Value", min: Int = 0, max: Int = 1_000_000): String? {
        if (value.isBlank()) return null
        val n = value.trim().toIntOrNull() ?: return "$label must be a whole number"
        return if (n < min || n > max) "$label must be between $min and $max" else null
    }

    fun positiveDecimal(value: String, label: String = "Value", max: Double = 10_000_000.0): String? {
        if (value.isBlank()) return "$label is required"
        val n = value.trim().toDoubleOrNull() ?: return "$label must be a number"
        return when {
            n.isNaN() || n.isInfinite() -> "$label must be a number"
            n <= 0 -> "$label must be greater than zero"
            n > max -> "$label is too large"
            else -> null
        }
    }

    fun optionalDecimal(value: String, label: String = "Value", max: Double = 10_000_000.0): String? {
        if (value.isBlank()) return null
        val n = value.trim().toDoubleOrNull() ?: return "$label must be a number"
        return if (n.isNaN() || n.isInfinite() || n < 0 || n > max) "$label is out of range" else null
    }

    fun phone(value: String, required: Boolean = true): String? {
        if (value.isBlank()) return if (required) "Phone number is required" else null
        return if (Regex("""\+?[0-9][0-9 \-()]{2,18}[0-9]""").matches(value.trim())) null else "Enter a valid phone number"
    }

    fun email(value: String): String? {
        if (value.isBlank()) return null
        return if (Regex("""[^@\s]+@[^@\s]+\.[^@\s]{2,}""").matches(value.trim())) null else "Enter a valid email address"
    }

    fun url(value: String, httpsOnly: Boolean = false): String? {
        if (value.isBlank()) return null
        val v = value.trim()
        val ok = if (httpsOnly) v.startsWith("https://") else v.startsWith("https://") || v.startsWith("http://")
        return if (ok && v.length > 10 && !v.contains(' ')) null else if (httpsOnly) "URL must start with https://" else "Enter a valid URL"
    }

    /** Returns the first non-null error, or null. */
    fun first(vararg errors: String?): String? = errors.firstOrNull { it != null }
}
