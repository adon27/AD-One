package com.adone.app.core

import com.adone.app.feature.authenticator.domain.OtpFileParse
import com.adone.app.feature.authenticator.domain.OtpImport
import com.adone.app.feature.authenticator.domain.QrParse
import com.adone.app.feature.knowledge.domain.Markdown
import com.adone.app.feature.receipts.domain.ReceiptParser
import com.adone.app.feature.upi.domain.UpiQr
import com.adone.app.feature.vault.domain.ImportParse
import com.adone.app.feature.vault.domain.VaultImport
import com.adone.app.feature.weather.domain.ForecastCache
import com.adone.app.feature.weather.domain.Parsed
import com.adone.app.feature.weather.domain.WeatherParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parsers that read files, QR codes and network answers must return a result for anything at all
 * (P2SEC-04, P2SEC-05): deeply nested JSON, nothing, noise, and text that stops in the middle.
 */
class HostileInputTest {
    private val deepObjects = "{\"a\":".repeat(100_000)
    private val deepArrays = "[".repeat(100_000)
    private val deepInsideItems = "{\"items\":" + "[".repeat(100_000)

    private fun noise(seed: Long, size: Int): String =
        String(ByteArray(size).also(java.util.Random(seed)::nextBytes), Charsets.ISO_8859_1)

    private fun noLeak(message: String) {
        for (leak in listOf("Exception", "StackOverflow", "OutOfMemory", "org.json", "java.", "com.adone")) {
            assertFalse("\"$message\" leaks \"$leak\"", message.contains(leak))
        }
    }

    // ── vault import ──

    private fun vaultRejects(text: String): String {
        val parsed = VaultImport.parse(text)
        assertTrue("expected Unrecognised, got ${parsed.javaClass.simpleName}", parsed is ImportParse.Unrecognised)
        return (parsed as ImportParse.Unrecognised).message.also(::noLeak)
    }

    @Test fun vaultImportRejectsDeeplyNestedJson() {
        vaultRejects(deepObjects)
        vaultRejects(deepArrays)
        vaultRejects(deepInsideItems)
        vaultRejects("﻿  $deepObjects")   // byte-order mark and leading spaces do not get it past the check
    }

    @Test fun vaultImportRejectsEmptyAndTruncatedFiles() {
        vaultRejects("")
        vaultRejects("   \n\t ")
        vaultRejects("{")
        vaultRejects("{\"items\":[{\"type\":1,\"name\":\"Example\",\"login\":{\"username\":\"u\",\"pass")
        vaultRejects("{\"encrypted\":false,\"items\":")
    }

    @Test fun vaultImportSurvivesNoise() {
        for (seed in 1L..40L) VaultImport.parse(noise(seed, 4_000))
        for (seed in 1L..10L) VaultImport.parse("{" + noise(seed, 2_000))
        VaultImport.parse("\"".repeat(50_000))
        VaultImport.parse(",".repeat(50_000))
        VaultImport.parse("a,b\n" + "\"x".repeat(20_000))
    }

    @Test fun vaultImportStillReadsAnOrdinaryExport() {
        val parsed = VaultImport.parse("""{"encrypted":false,"items":[{"type":1,"name":"Example","login":{"username":"alice","password":"s3cret"}}]}""")
        assertTrue(parsed is ImportParse.Parsed)
        assertEquals(1, (parsed as ImportParse.Parsed).batch.items.size)
    }

    @Test fun vaultImportRefusesMoreItemsThanItCanStore() {
        val items = (0..VaultImport.MAX_ITEMS).joinToString(",") { """{"type":1,"name":"n$it","login":{"username":"u$it","password":"p$it"}}""" }
        val message = vaultRejects("""{"items":[$items]}""")
        assertTrue(message, message.contains(VaultImport.MAX_ITEMS.toString()))
    }

    // ── authenticator import ──

    private fun otpRejects(text: String): String {
        val parsed = OtpImport.parseFile(text)
        assertTrue("expected Unrecognised, got ${parsed.javaClass.simpleName}", parsed is OtpFileParse.Unrecognised)
        return (parsed as OtpFileParse.Unrecognised).message.also(::noLeak)
    }

    @Test fun authenticatorImportRejectsDeeplyNestedJson() {
        otpRejects(deepObjects)
        otpRejects(deepArrays)
        otpRejects("{\"services\":" + "[".repeat(100_000))
        otpRejects("{\"db\":" + "{\"entries\":[".repeat(50_000))
    }

    @Test fun authenticatorImportRejectsEmptyAndTruncatedFiles() {
        otpRejects("")
        otpRejects(" \n ")
        otpRejects("{")
        otpRejects("{\"services\":[{\"name\":\"Example\",\"secret\":\"JBSWY3DPEHPK3PXP\",\"otp\":{\"tokenType\":\"TO")
    }

    @Test fun authenticatorImportSurvivesNoise() {
        for (seed in 1L..40L) OtpImport.parseFile(noise(seed, 4_000))
        for (seed in 1L..10L) OtpImport.parseFile("{" + noise(seed, 2_000))
        for (seed in 1L..40L) assertTrue(OtpImport.parseQr(noise(seed, 600)) is QrParse.Problem)
        assertTrue(OtpImport.parseQr("") is QrParse.Problem)
        // Starts like the real things, then turns to noise: a result either way, never a throw.
        for (seed in 1L..20L) {
            OtpImport.parseQr("otpauth://totp/" + noise(seed, 300))
            OtpImport.parseQr("otpauth-migration://offline?data=" + noise(seed, 300))
        }
    }

    @Test fun authenticatorImportRefusesMoreAccountsThanItCanStore() {
        fun lines(n: Int) = (1..n).joinToString("\n") { "otpauth://totp/Acme$it:user$it?secret=JBSWY3DPEHPK3PXP&issuer=Acme$it" }
        val atLimit = OtpImport.parseFile(lines(OtpImport.MAX_ACCOUNTS))
        assertTrue(atLimit is OtpFileParse.Parsed)
        assertEquals(OtpImport.MAX_ACCOUNTS, (atLimit as OtpFileParse.Parsed).batch.accounts.size)
        val message = otpRejects(lines(OtpImport.MAX_ACCOUNTS + 1))
        assertTrue(message, message.contains(OtpImport.MAX_ACCOUNTS.toString()))
    }

    // ── weather answers and cache ──

    @Test fun weatherParserRejectsHostileAnswers() {
        for (text in listOf(deepObjects, deepArrays, "", "{", "{\"current\":{\"temperature_2m\":", noise(3, 4_000))) {
            assertTrue(WeatherParser.parseForecast(text, 0L) is Parsed.Failed)
            assertTrue(WeatherParser.parseGeocoding(text) is Parsed.Failed)
        }
        noLeak((WeatherParser.parseForecast(deepObjects, 0L) as Parsed.Failed).reason)
    }

    @Test fun weatherCacheIgnoresDamagedFiles() {
        assertNull(ForecastCache.unwrap(""))
        assertNull(ForecastCache.unwrap("{"))
        assertNull(ForecastCache.unwrap(deepObjects))
        assertNull(ForecastCache.unwrap("""{"fetchedAt":"soon","body":7}"""))
        assertNull(ForecastCache.unwrap(noise(5, 2_000)))
    }

    // ── other text that arrives from outside ──

    @Test fun markdownPreviewNeverThrowsAndStaysFast() {
        val started = System.nanoTime()
        Markdown.parse("[".repeat(50_000))
        Markdown.parse("[a](".repeat(12_000))
        Markdown.parse("**_*`".repeat(10_000))
        Markdown.parse("- [ ] ".repeat(8_000))
        Markdown.parse("```")
        Markdown.parse("")
        for (seed in 1L..20L) Markdown.parse(noise(seed, 5_000))
        // Generous: the point is that a note full of brackets no longer takes time quadratic in its length.
        assertTrue((System.nanoTime() - started) / 1_000_000 < 20_000)
    }

    @Test fun upiQrNeverThrows() {
        UpiQr.parse(null)
        UpiQr.parse("")
        UpiQr.parse("upi://pay?" + "pa=".repeat(1_000))
        UpiQr.parse("upi://pay?pa=%&pn=%%%&am=1e999")
        for (seed in 1L..40L) UpiQr.parse(noise(seed, 500))
        for (seed in 1L..40L) UpiQr.parse("upi://pay?" + noise(seed, 300))
    }

    @Test fun receiptParserNeverThrows() {
        ReceiptParser.parse(emptyList(), 0L)
        ReceiptParser.parse(listOf("[".repeat(100_000)), 0L)
        ReceiptParser.parse(List(5_000) { "1 x 9999999999999999999999.99 = -0.00" }, 0L)
        for (seed in 1L..20L) ReceiptParser.parseText(noise(seed, 5_000), 0L)
    }
}
