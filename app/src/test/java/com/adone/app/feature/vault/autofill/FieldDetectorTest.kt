package com.adone.app.feature.vault.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldDetectorTest {
    // android.text.InputType values
    private val text = 0x1
    private val textPassword = 0x81
    private val textVisiblePassword = 0x91
    private val textEmail = 0x21
    private val textMultiLine = 0x20001
    private val number = 0x2
    private val numberPassword = 0x12
    private val phone = 0x3

    private fun html(token: Int, type: String, vararg attrs: Pair<String, String>, focused: Boolean = false, domain: String = "example.com") =
        FieldNode(token, htmlTag = "input", htmlAttrs = mapOf("type" to type) + attrs, isFocused = focused, webDomain = domain, webScheme = "https")

    // ── Android autofill hints ──

    @Test fun androidHintsGiveALoginForm() {
        val form = FieldDetector.detect(listOf(FieldNode(0, hints = listOf("username")), FieldNode(1, hints = listOf("password"))))!!
        assertEquals(0, form.username?.token)
        assertEquals(1, form.password?.token)
        assertTrue(form.canFill)
        assertTrue(form.canSave)
    }

    @Test fun hintsWinOverEverythingElse() {
        // Looks like a search box by id, but the app says it is the e-mail address of the login.
        assertEquals(FieldRole.USERNAME, FieldDetector.roleOf(FieldNode(0, hints = listOf("emailAddress"), idEntry = "search_src_text")))
        assertEquals(FieldRole.PASSWORD, FieldDetector.roleOf(FieldNode(0, hints = listOf("current-password"), inputType = text)))
        assertEquals(FieldRole.NEW_PASSWORD, FieldDetector.roleOf(FieldNode(0, hints = listOf("newPassword"), inputType = textPassword)))
    }

    @Test fun unknownHintsDecideNothing() {
        // Browsers send their own type names; the field is then judged by its HTML.
        assertEquals(FieldRole.PASSWORD, FieldDetector.roleOf(html(0, "password").copy(hints = listOf("UNKNOWN_TYPE"))))
    }

    // ── HTML ──

    @Test fun htmlLoginForm() {
        val form = FieldDetector.detect(listOf(html(0, "email", "name" to "login"), html(1, "password", "name" to "pw"), html(2, "submit")))!!
        assertEquals(0, form.username?.token)
        assertEquals(1, form.password?.token)
        assertTrue(form.canFill)
        assertEquals("example.com", form.webDomain)
        assertEquals("https", form.webScheme)
    }

    @Test fun htmlAutocompleteAttribute() {
        assertEquals(FieldRole.USERNAME, FieldDetector.roleOf(html(0, "text", "autocomplete" to "username")))
        assertEquals(FieldRole.PASSWORD, FieldDetector.roleOf(html(0, "password", "autocomplete" to "current-password")))
        assertEquals(FieldRole.NEW_PASSWORD, FieldDetector.roleOf(html(0, "password", "autocomplete" to "section-a new-password")))
        assertEquals(FieldRole.IGNORED, FieldDetector.roleOf(html(0, "text", "autocomplete" to "one-time-code")))
        assertEquals(FieldRole.IGNORED, FieldDetector.roleOf(html(0, "text", "autocomplete" to "cc-number")))
        assertEquals(FieldRole.IGNORED, FieldDetector.roleOf(html(0, "text", "autocomplete" to "given-name")))
    }

    @Test fun htmlTextFieldNamedByIdOrPlaceholder() {
        assertEquals(FieldRole.USERNAME, FieldDetector.roleOf(html(0, "text", "id" to "user_login")))
        assertEquals(FieldRole.USERNAME, FieldDetector.roleOf(html(0, "text", "placeholder" to "E-mail or phone")))
        assertEquals(FieldRole.GENERIC, FieldDetector.roleOf(html(0, "text", "name" to "field1")))
    }

    @Test fun plainTextBoxAbovePasswordIsTheUsername() {
        val form = FieldDetector.detect(listOf(html(0, "text", "name" to "f1"), html(1, "password")))!!
        assertEquals(0, form.username?.token)
    }

    @Test fun nonInputTagsAreIgnored() {
        assertEquals(FieldRole.IGNORED, FieldDetector.roleOf(FieldNode(0, htmlTag = "textarea", htmlAttrs = mapOf("name" to "username"))))
    }

    // ── Password-only form (second step of a two-step sign-in) ──

    @Test fun passwordOnlyForm() {
        val form = FieldDetector.detect(listOf(html(0, "password", focused = true)))!!
        assertNull(form.username)
        assertEquals(0, form.password?.token)
        assertTrue(form.canFill)
        assertTrue(form.canSave)
    }

    @Test fun usernameOnlyFormIsOfferedButNotSaved() {
        val form = FieldDetector.detect(listOf(html(0, "email", "autocomplete" to "username")))!!
        assertEquals(0, form.username?.token)
        assertNull(form.password)
        assertTrue(form.canFill)
        assertFalse(form.canSave)
    }

    @Test fun phoneNumberAloneIsNotASignIn() {
        assertNull(FieldDetector.detect(listOf(FieldNode(0, inputType = phone, hintText = "Mobile number"))))
        // ...but next to a password it is the username.
        val form = FieldDetector.detect(listOf(FieldNode(0, inputType = phone, hintText = "Mobile number"), FieldNode(1, inputType = textPassword)))!!
        assertEquals(0, form.username?.token)
    }

    // ── Sign-up and change-password forms: never filled, save only ──

    @Test fun signUpWithTwoPasswordFieldsIsSaveOnly() {
        val form = FieldDetector.detect(
            listOf(html(0, "text", "name" to "fullname"), html(1, "email"), html(2, "password", "name" to "password"), html(3, "password", "name" to "password_confirm")),
        )!!
        assertFalse(form.canFill)
        assertTrue(form.canSave)
        assertEquals(1, form.username?.token)
        assertEquals(2, form.password?.token)
    }

    @Test fun singleNewPasswordFieldIsSaveOnly() {
        val form = FieldDetector.detect(listOf(FieldNode(0, hints = listOf("emailAddress")), FieldNode(1, hints = listOf("newPassword"))))!!
        assertFalse(form.canFill)
        assertTrue(form.canSave)
        assertEquals(1, form.password?.token)
    }

    @Test fun changePasswordSavesTheNewOne() {
        val hinted = FieldDetector.detect(
            listOf(html(0, "password", "autocomplete" to "current-password"), html(1, "password", "autocomplete" to "new-password"), html(2, "password", "autocomplete" to "new-password")),
        )!!
        assertFalse(hinted.canFill)
        assertEquals(1, hinted.password?.token)
        // Without hints, three in a row are read as old, new, repeat.
        val bare = FieldDetector.detect(listOf(html(0, "password"), html(1, "password"), html(2, "password")))!!
        assertFalse(bare.canFill)
        assertEquals(1, bare.password?.token)
    }

    @Test fun loginAndSignUpOnOnePageFollowTheFocus() {
        fun page(focus: Int) = listOf(
            html(0, "text", "name" to "username", focused = focus == 0), html(1, "password", focused = focus == 1),
            html(2, "email", "name" to "reg_email", focused = focus == 2), html(3, "password", "name" to "reg_password", focused = focus == 3), html(4, "password", "name" to "reg_password2"),
        )
        val login = FieldDetector.detect(page(0))!!
        assertTrue(login.canFill)
        assertEquals(0, login.username?.token)
        assertEquals(1, login.password?.token)
        val signUp = FieldDetector.detect(page(2))!!
        assertFalse(signUp.canFill)
        assertEquals(2, signUp.username?.token)
        assertEquals(3, signUp.password?.token)
    }

    // ── Things that are not sign-in fields ──

    @Test fun searchBoxIsIgnored() {
        assertNull(FieldDetector.detect(listOf(html(0, "search", "name" to "q", focused = true))))
        assertNull(FieldDetector.detect(listOf(html(0, "text", "placeholder" to "Search or type web address"))))
        assertNull(FieldDetector.detect(listOf(FieldNode(0, inputType = text, idEntry = "search_src_text", hintText = "Search by username", isFocused = true))))
    }

    @Test fun oneTimeCodeIsIgnored() {
        assertNull(FieldDetector.detect(listOf(FieldNode(0, hints = listOf("smsOTPCode"), inputType = number))))
        assertNull(FieldDetector.detect(listOf(FieldNode(0, inputType = numberPassword, idEntry = "otp_input"))))
        assertNull(FieldDetector.detect(listOf(html(0, "password", "name" to "otp"))))
        assertNull(FieldDetector.detect(listOf(html(0, "number", "name" to "code"))))
    }

    @Test fun creditCardFieldsAreIgnored() {
        val card = listOf(
            FieldNode(0, hints = listOf("creditCardNumber"), inputType = number),
            FieldNode(1, hints = listOf("creditCardExpirationDate")),
            FieldNode(2, hints = listOf("creditCardSecurityCode"), inputType = numberPassword),
            html(3, "text", "autocomplete" to "cc-name"),
            html(4, "password", "name" to "cvv"),
        )
        assertNull(FieldDetector.detect(card))
    }

    @Test fun ignoredFieldBetweenIsNotTakenAsUsername() {
        // user, one-time code, password: the code box directly above the password is not the username.
        val form = FieldDetector.detect(listOf(html(0, "text", "name" to "user"), html(1, "text", "name" to "otp"), html(2, "password")))!!
        assertEquals(0, form.username?.token)
        assertEquals(2, form.password?.token)
    }

    @Test fun multiLineTextIsIgnored() {
        assertEquals(FieldRole.IGNORED, FieldDetector.roleOf(FieldNode(0, inputType = textMultiLine)))
    }

    // ── inputType and names ──

    @Test fun inputTypeVariations() {
        assertEquals(FieldRole.PASSWORD, FieldDetector.roleOf(FieldNode(0, inputType = textPassword)))
        assertEquals(FieldRole.PASSWORD, FieldDetector.roleOf(FieldNode(0, inputType = 0xe1)))
        assertEquals(FieldRole.USERNAME, FieldDetector.roleOf(FieldNode(0, inputType = textEmail)))
        assertEquals(FieldRole.USERNAME, FieldDetector.roleOf(FieldNode(0, inputType = 0xd1)))
        assertEquals(FieldRole.PASSWORD, FieldDetector.roleOf(FieldNode(0, inputType = numberPassword)))
        // "Visible password" alone proves nothing; the id decides.
        assertEquals(FieldRole.GENERIC, FieldDetector.roleOf(FieldNode(0, inputType = textVisiblePassword)))
        assertEquals(FieldRole.PASSWORD, FieldDetector.roleOf(FieldNode(0, inputType = textVisiblePassword, idEntry = "password_edit")))
        assertEquals(FieldRole.USERNAME, FieldDetector.roleOf(FieldNode(0, inputType = textVisiblePassword, idEntry = "login_id")))
    }

    @Test fun formWithoutHintsButWithIdNames() {
        val form = FieldDetector.detect(listOf(FieldNode(0, idEntry = "et_username"), FieldNode(1, idEntry = "et_pwd"), FieldNode(2, idEntry = "promo_code")))!!
        assertEquals(0, form.username?.token)
        assertEquals(1, form.password?.token)
        assertTrue(form.canFill)
    }

    @Test fun passportAndPassengerAreNotPasswords() {
        assertEquals(FieldRole.GENERIC, FieldDetector.roleOf(FieldNode(0, idEntry = "passport_number")))
        assertEquals(FieldRole.GENERIC, FieldDetector.roleOf(FieldNode(0, hintText = "Passenger")))
        assertEquals(FieldRole.PASSWORD, FieldDetector.roleOf(FieldNode(0, hintText = "Password")))
    }

    // ── Frames of other sites ──

    @Test fun fieldsOfAnotherFrameAreNeverCombined() {
        val nodes = listOf(
            html(0, "text", "name" to "username", domain = "shop.example"),
            html(1, "password", focused = true, domain = "pay.other.example"),
        )
        val form = FieldDetector.detect(nodes)!!
        assertNull(form.username)
        assertEquals(1, form.password?.token)
        assertEquals("pay.other.example", form.webDomain)
    }

    @Test fun nothingToDetect() {
        assertNull(FieldDetector.detect(emptyList()))
        assertNull(FieldDetector.detect(listOf(FieldNode(0, inputType = text, idEntry = "comment_box"))))
        assertNotNull(FieldDetector.detect(listOf(FieldNode(0, inputType = textPassword))))
    }
}
