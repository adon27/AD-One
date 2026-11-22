package com.adone.app.feature.vault.autofill

/** What a text field of another app's screen is for, as far as autofill is concerned. */
enum class FieldRole { USERNAME, PASSWORD, NEW_PASSWORD, GENERIC, IGNORED }

/**
 * One text field of the screen being filled, reduced to what detection needs. Pure data: the service converts
 * Android's `ViewNode` into this, so the rules below run (and are tested) without Android.
 *
 * It never carries the field's VALUE. [token] is the position of the field's `AutofillId` in the list the service keeps.
 */
data class FieldNode(
    val token: Int,
    /** `android:autofillHints` (or what a browser reports in their place). */
    val hints: List<String> = emptyList(),
    /** HTML tag for a field of a web page ("input"), empty for a native view. */
    val htmlTag: String = "",
    /** HTML attributes with lower-case names: type, autocomplete, name, id, placeholder, aria-label, label. */
    val htmlAttrs: Map<String, String> = emptyMap(),
    /** `android.text.InputType` bits; 0 when unknown. */
    val inputType: Int = 0,
    /** Resource id name of the view, e.g. "et_password". */
    val idEntry: String = "",
    /** The hint shown inside the empty field. */
    val hintText: String = "",
    val isFocused: Boolean = false,
    /** Host of the web page (or frame) this field belongs to; empty for native views. */
    val webDomain: String = "",
    val webScheme: String = "",
)

/**
 * The sign-in fields found on a screen.
 * [canFill] is false for sign-up and change-password forms: a stored password must never be typed into a
 * "new password" box. [canSave] is false when there is no password to save (first step of a two-step sign-in).
 */
data class DetectedForm(
    val username: FieldNode?,
    val password: FieldNode?,
    val canFill: Boolean,
    val canSave: Boolean,
) {
    val webDomain: String get() = (password ?: username)?.webDomain.orEmpty()
    val webScheme: String get() = (password ?: username)?.webScheme.orEmpty()
}

/**
 * Finds the username and password field of a screen. Evidence is used in this order, strongest first:
 *  1. autofill hints, 2. HTML (`type`, `autocomplete`, name / id) for web pages, 3. `inputType`,
 *  4. the words in the view id and the hint text.
 * Search boxes, one-time codes and card fields are ignored at every step.
 */
object FieldDetector {
    internal class Verdict(val role: FieldRole, val strong: Boolean)

    private val IGNORED = Verdict(FieldRole.IGNORED, true)
    private val GENERIC = Verdict(FieldRole.GENERIC, false)

    // android.text.InputType values, repeated here so this file needs no Android classes.
    private const val CLASS_MASK = 0x0000000f
    private const val VARIATION_MASK = 0x00000ff0
    private const val FLAG_MULTI_LINE = 0x00020000
    private const val CLASS_TEXT = 1
    private const val CLASS_NUMBER = 2
    private const val CLASS_PHONE = 3
    private const val CLASS_DATETIME = 4
    private const val TEXT_EMAIL = 0x20
    private const val TEXT_PASSWORD = 0x80
    private const val TEXT_WEB_EMAIL = 0xd0
    private const val TEXT_WEB_PASSWORD = 0xe0
    private const val NUMBER_PASSWORD = 0x10

    // Hints are compared with everything but letters and digits removed, so "newPassword", "new-password" and
    // "NEW_PASSWORD" are one spelling. The second half of each list is what Chromium reports for its own guesses.
    private val NEW_PASSWORD_HINTS = setOf("newpassword", "confirmpassword", "accountcreationpassword", "probablynewpassword", "confirmationpassword")
    private val PASSWORD_HINTS = setOf("password", "currentpassword")
    private val USERNAME_HINTS = setOf("username", "newusername", "emailaddress", "email", "singleusername", "usernameandemailaddress")
    private val PHONE_HINTS = setOf("phone", "phonenumber", "phonenational", "phonenumberdevice", "tel", "telnational")
    private val IGNORED_HINTS = setOf("name", "givenname", "familyname", "middlename", "fullname")
    private val IGNORED_HINT_PARTS = listOf("otp", "onetimecode", "creditcard", "cardnumber", "cvc", "cvv", "securitycode", "expir", "postal", "gender", "birth", "personname")

    private val NON_TEXT_INPUT_TYPES = setOf(
        "hidden", "submit", "button", "reset", "checkbox", "radio", "file", "image", "range", "color",
        "date", "datetime-local", "month", "week", "time", "search", "number", "url",
    )
    private val IGNORED_AUTOCOMPLETE = setOf(
        "one-time-code", "name", "given-name", "family-name", "additional-name", "nickname", "honorific-prefix", "honorific-suffix",
        "organization", "organization-title", "street-address", "country", "country-name", "postal-code", "sex", "url", "photo", "language",
    )
    private val IGNORED_AUTOCOMPLETE_PREFIXES = listOf("cc-", "address-", "bday", "transaction-")

    private enum class Names { NEGATIVE, PASSWORD, USERNAME, PHONE, NONE }

    // Words looked for inside ids, names, labels and hint texts (letters and digits only, lower case).
    private val NEGATIVE_WORDS = listOf(
        "search", "query", "otp", "onetime", "verificationcode", "verifycode", "smscode", "authcode", "securitycode",
        "twofactor", "2fa", "totp", "captcha", "cvv", "cvc", "cardnumber", "cardno", "creditcard", "debitcard", "ccnum",
        "expiry", "expdate", "expiration", "coupon", "promo", "voucher", "postal", "postcode", "zipcode", "pincode",
        "countrycode", "firstname", "lastname", "fullname", "surname", "comment", "message",
    )
    private val NOT_PASSWORD_WORDS = listOf("passport", "passenger", "compass", "bypass", "passive")
    private val PASSWORD_WORDS = listOf("password", "passwd", "passwort", "passphrase", "passcode", "pwd", "pass")
    private val USERNAME_WORDS = listOf("username", "userid", "user", "login", "signin", "email", "mail", "accountname", "accountid", "identifier", "memberid", "customerid")
    private val PHONE_WORDS = listOf("phone", "mobile", "msisdn")

    private fun squash(s: String): String = buildString(s.length) { for (c in s) if (c.isLetterOrDigit()) append(c.lowercaseChar()) }

    private fun names(texts: List<String>): Names {
        val squashed = texts.map { squash(it) }.filter { it.isNotEmpty() }
        if (squashed.isEmpty()) return Names.NONE
        if (squashed.any { s -> NEGATIVE_WORDS.any { s.contains(it) } }) return Names.NEGATIVE
        val passwordish = squashed.any { s ->
            var t = s
            for (w in NOT_PASSWORD_WORDS) t = t.replace(w, "")
            PASSWORD_WORDS.any { t.contains(it) }
        }
        return when {
            passwordish -> Names.PASSWORD
            squashed.any { s -> USERNAME_WORDS.any { s.contains(it) } } -> Names.USERNAME
            squashed.any { s -> PHONE_WORDS.any { s.contains(it) } } -> Names.PHONE
            else -> Names.NONE
        }
    }

    private fun byNames(n: Names): Verdict = when (n) {
        Names.NEGATIVE -> IGNORED
        Names.PASSWORD -> Verdict(FieldRole.PASSWORD, false)
        Names.USERNAME -> Verdict(FieldRole.USERNAME, true)
        // A phone number alone is too common outside sign-in to be offered without a password field next to it.
        Names.PHONE -> Verdict(FieldRole.USERNAME, false)
        Names.NONE -> GENERIC
    }

    private fun byHints(hints: List<String>): Verdict? {
        val h = hints.map { squash(it) }.filter { it.isNotEmpty() }
        return when {
            h.isEmpty() -> null
            h.any { it in NEW_PASSWORD_HINTS } -> Verdict(FieldRole.NEW_PASSWORD, true)
            h.any { it in PASSWORD_HINTS } -> Verdict(FieldRole.PASSWORD, true)
            h.any { it in USERNAME_HINTS } -> Verdict(FieldRole.USERNAME, true)
            h.any { it in PHONE_HINTS } -> Verdict(FieldRole.USERNAME, false)
            h.any { hint -> hint in IGNORED_HINTS || IGNORED_HINT_PARTS.any { hint.contains(it) } } -> IGNORED
            // Hints this code does not know (browsers send their own type names) decide nothing.
            else -> null
        }
    }

    private fun byHtml(n: FieldNode, names: Names): Verdict {
        if (!n.htmlTag.equals("input", ignoreCase = true)) return IGNORED // textarea, select, button
        val type = n.htmlAttrs["type"].orEmpty().trim().lowercase().ifEmpty { "text" }
        val autocomplete = n.htmlAttrs["autocomplete"].orEmpty().lowercase().split(' ', '\t', '\n').filter { it.isNotEmpty() }
        return when {
            type in NON_TEXT_INPUT_TYPES -> IGNORED
            "new-password" in autocomplete -> Verdict(FieldRole.NEW_PASSWORD, true)
            "current-password" in autocomplete -> Verdict(FieldRole.PASSWORD, true)
            autocomplete.any { a -> a in IGNORED_AUTOCOMPLETE || IGNORED_AUTOCOMPLETE_PREFIXES.any { a.startsWith(it) } } -> IGNORED
            // Sites use type=password for card security codes and one-time codes too: the name gives those away.
            type == "password" -> if (names == Names.NEGATIVE) IGNORED else Verdict(FieldRole.PASSWORD, true)
            "username" in autocomplete || "email" in autocomplete -> Verdict(FieldRole.USERNAME, true)
            names == Names.NEGATIVE -> IGNORED
            autocomplete.any { it == "tel" || it.startsWith("tel-") } -> Verdict(FieldRole.USERNAME, false)
            type == "email" -> Verdict(FieldRole.USERNAME, true)
            type == "tel" -> Verdict(FieldRole.USERNAME, false)
            else -> byNames(names)
        }
    }

    /** Null when the input type says nothing useful (plain text, "visible password", unknown). */
    private fun byInputType(inputType: Int, names: Names): Verdict? {
        if (inputType == 0) return null
        val variation = inputType and VARIATION_MASK
        return when (inputType and CLASS_MASK) {
            CLASS_TEXT -> when {
                names == Names.NEGATIVE -> IGNORED
                variation == TEXT_PASSWORD || variation == TEXT_WEB_PASSWORD -> Verdict(FieldRole.PASSWORD, true)
                (inputType and FLAG_MULTI_LINE) != 0 -> IGNORED
                variation == TEXT_EMAIL || variation == TEXT_WEB_EMAIL -> Verdict(FieldRole.USERNAME, true)
                // "Visible password" is widely used just to switch off spell checking, so it proves nothing by itself.
                else -> null
            }
            CLASS_NUMBER -> when {
                names == Names.NEGATIVE -> IGNORED
                variation == NUMBER_PASSWORD -> Verdict(FieldRole.PASSWORD, false)
                names == Names.USERNAME || names == Names.PHONE -> Verdict(FieldRole.USERNAME, false)
                else -> IGNORED
            }
            CLASS_PHONE -> when (names) {
                Names.NEGATIVE -> IGNORED
                Names.PASSWORD -> Verdict(FieldRole.PASSWORD, false)
                else -> Verdict(FieldRole.USERNAME, false)
            }
            CLASS_DATETIME -> IGNORED
            else -> null
        }
    }

    internal fun classify(n: FieldNode): Verdict {
        byHints(n.hints)?.let { return it }
        val a = n.htmlAttrs
        val names = names(listOf(n.idEntry, n.hintText, a["name"].orEmpty(), a["id"].orEmpty(), a["placeholder"].orEmpty(), a["aria-label"].orEmpty(), a["label"].orEmpty()))
        if (n.htmlTag.isNotEmpty()) return byHtml(n, names)
        return byInputType(n.inputType, names) ?: byNames(names)
    }

    /** The role given to one field; exposed for tests and diagnostics. */
    fun roleOf(n: FieldNode): FieldRole = classify(n).role

    private fun isPassword(v: Verdict) = v.role == FieldRole.PASSWORD || v.role == FieldRole.NEW_PASSWORD

    /**
     * @param all every text field of the screen, in reading order.
     * @return null when the screen has neither a password field nor a recognisable username field.
     */
    fun detect(all: List<FieldNode>): DetectedForm? {
        if (all.isEmpty()) return null
        val allVerdicts = all.map { classify(it) }

        // A page can embed frames of other sites. Only fields of ONE page are ever combined: the one the user
        // is typing in, else the one holding the first password field.
        val focusedAt = all.indexOfFirst { it.isFocused }
        val anchorAt = when {
            focusedAt >= 0 -> focusedAt
            else -> allVerdicts.indexOfFirst { isPassword(it) }.takeIf { it >= 0 }
                ?: allVerdicts.indexOfFirst { it.role == FieldRole.USERNAME }.takeIf { it >= 0 }
                ?: return null
        }
        val anchor = all[anchorAt]

        // Fields that are certainly something else (search, codes, cards) are left out before forms are told apart.
        val kept = all.indices.filter { i ->
            allVerdicts[i].role != FieldRole.IGNORED &&
                all[i].webDomain.equals(anchor.webDomain, ignoreCase = true) && all[i].webScheme.equals(anchor.webScheme, ignoreCase = true)
        }
        if (kept.isEmpty()) return null
        val nodes = kept.map { all[it] }
        val verdicts = kept.map { allVerdicts[it] }
        // Position of the focused field among the kept ones (or of the first kept field after it); -1 without focus.
        val focusPos = if (focusedAt < 0) -1 else kept.indexOfFirst { it >= focusedAt }.let { if (it < 0) kept.size else it }

        // Password fields that directly follow each other belong to one form: "password, repeat password".
        val clusters = ArrayList<IntRange>()
        var i = 0
        while (i < nodes.size) {
            if (isPassword(verdicts[i])) {
                var j = i
                while (j + 1 < nodes.size && isPassword(verdicts[j + 1])) j++
                clusters += i..j
                i = j + 1
            } else {
                i++
            }
        }

        if (clusters.isEmpty()) {
            // First step of a two-step sign-in: a clear username or e-mail field and nothing else to go by.
            val candidates = nodes.indices.filter { verdicts[it].role == FieldRole.USERNAME && verdicts[it].strong }
            val pick = candidates.firstOrNull { nodes[it].isFocused } ?: candidates.firstOrNull() ?: return null
            return DetectedForm(username = nodes[pick], password = null, canFill = true, canSave = false)
        }

        // With a login form and a sign-up form on one page, the one being typed in (or the next one below) counts.
        val cluster = if (focusPos < 0) clusters.first() else clusters.firstOrNull { focusPos <= it.last } ?: clusters.last()
        val size = cluster.last - cluster.first + 1
        val signUp = size >= 2 || cluster.any { verdicts[it].role == FieldRole.NEW_PASSWORD }
        val passwordAt = when {
            !signUp -> cluster.first
            // The password to save from a sign-up or change-password form is the new one.
            else -> cluster.firstOrNull { verdicts[it].role == FieldRole.NEW_PASSWORD } ?: if (size >= 3) cluster.first + 1 else cluster.first
        }

        // The username is the nearest username-like field above, without crossing into another form's password.
        var usernameAt = -1
        var k = cluster.first - 1
        while (k >= 0 && !isPassword(verdicts[k])) {
            if (verdicts[k].role == FieldRole.USERNAME) { usernameAt = k; break }
            k--
        }
        // Without one, the unlabelled text box directly above the password is the usual custom-built username field.
        if (usernameAt < 0 && cluster.first > 0 && verdicts[cluster.first - 1].role == FieldRole.GENERIC) usernameAt = cluster.first - 1

        return DetectedForm(
            username = if (usernameAt >= 0) nodes[usernameAt] else null,
            password = nodes[passwordAt],
            canFill = !signUp,
            canSave = true,
        )
    }
}
