package com.adone.app.feature.upi

import com.adone.app.core.database.entity.UpiStatus
import com.adone.app.feature.upi.domain.UpiCodec
import com.adone.app.feature.upi.domain.UpiLink
import com.adone.app.feature.upi.domain.UpiParseResult
import com.adone.app.feature.upi.domain.UpiQr
import com.adone.app.feature.upi.domain.UpiResponse
import com.adone.app.feature.upi.domain.UpiRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpiDomainTest {
    private fun ok(text: String): UpiParseResult.Ok {
        val r = UpiQr.parse(text)
        assertTrue("expected Ok but was $r", r is UpiParseResult.Ok)
        return r as UpiParseResult.Ok
    }

    private fun error(text: String?): String {
        val r = UpiQr.parse(text)
        assertTrue("expected Error but was $r", r is UpiParseResult.Error)
        return (r as UpiParseResult.Error).message
    }

    // ── QR parsing ──

    @Test fun parsesFullMerchantQr() {
        val r = ok("upi://pay?pa=shop@okaxis&pn=Sri%20Krishna%20Stores&am=125.50&tn=Bill%20431&tr=INV431&mc=5411&cu=INR")
        assertEquals("shop@okaxis", r.request.payeeVpa)
        assertEquals("Sri Krishna Stores", r.request.payeeName)
        assertEquals(12550L, r.request.amountMinor)
        assertEquals("Bill 431", r.request.note)
        assertEquals("INV431", r.request.txnRef)
        assertEquals("5411", r.request.merchantCode)
        assertTrue(r.amountFixed)
        assertTrue(r.hasPayeeName)
        assertFalse(r.amountUnreadable)
    }

    @Test fun parsesMinimalQrWithOnlyPayee() {
        val r = ok("upi://pay?pa=ravi.kumar-1@ybl")
        assertEquals("ravi.kumar-1@ybl", r.request.payeeVpa)
        assertEquals("", r.request.payeeName)
        assertNull(r.request.amountMinor)
        assertFalse(r.amountFixed)
        assertFalse(r.hasPayeeName)
    }

    @Test fun schemeActionAndKeysAreCaseInsensitive() {
        val r = ok("UPI://PAY?PA=shop@upi&PN=Tea+Stall&AM=10&CU=inr")
        assertEquals("shop@upi", r.request.payeeVpa)
        assertEquals("Tea Stall", r.request.payeeName)
        assertEquals(1000L, r.request.amountMinor)
    }

    @Test fun percentDecodesUtf8AndEncodedAtSign() {
        val r = ok("upi://pay?pa=cafe%40oksbi&pn=Caf%C3%A9%20%26%20Co&tn=%E0%A4%9A%E0%A4%BE%E0%A4%AF")
        assertEquals("cafe@oksbi", r.request.payeeVpa)
        assertEquals("Café & Co", r.request.payeeName)
        assertEquals("चाय", r.request.note)
    }

    @Test fun malformedPercentEscapeIsKeptLiterally() {
        assertEquals("100% sure", UpiCodec.decode("100%25%20sure"))
        assertEquals("50%", UpiCodec.decode("50%"))
        assertEquals("a%zzb", UpiCodec.decode("a%zzb"))
    }

    @Test fun unknownParametersAreIgnoredAndFirstDuplicateWins() {
        val r = ok("upi://pay?mode=02&purpose=00&pa=a@b1&pa=evil@bad&sign=XYZ&orgid=159761&pn=A")
        assertEquals("a@b1", r.request.payeeVpa)
        assertEquals("A", r.request.payeeName)
    }

    @Test fun amountFormats() {
        assertEquals(100L, UpiQr.parseAmount("1"))
        assertEquals(150L, UpiQr.parseAmount("1.5"))
        assertEquals(199L, UpiQr.parseAmount("1.99"))
        assertEquals(100L, UpiQr.parseAmount("1."))
        assertEquals(50L, UpiQr.parseAmount(".5"))
        assertEquals(10000000L, UpiQr.parseAmount("100000.00"))
        assertNull(UpiQr.parseAmount("1.999"))
        assertNull(UpiQr.parseAmount("1,000"))
        assertNull(UpiQr.parseAmount("-5"))
        assertNull(UpiQr.parseAmount("abc"))
        assertNull(UpiQr.parseAmount(""))
        assertNull(UpiQr.parseAmount("0"))
        assertNull(UpiQr.parseAmount("0.00"))
    }

    @Test fun unreadableAmountIsFlaggedNotTrusted() {
        val r = ok("upi://pay?pa=a@upi&am=12.345")
        assertNull(r.request.amountMinor)
        assertFalse(r.amountFixed)
        assertTrue(r.amountUnreadable)
    }

    @Test fun zeroAmountMeansPayerDecides() {
        val r = ok("upi://pay?pa=a@upi&am=0.00")
        assertNull(r.request.amountMinor)
        assertFalse(r.amountUnreadable)
    }

    @Test fun rejectsMissingOrInvalidPayee() {
        assertTrue(error("upi://pay?pn=Nobody&am=10").contains("no payee UPI ID"))
        assertTrue(error("upi://pay?pa=not-a-vpa").contains("not valid"))
        assertTrue(error("upi://pay?pa=a@b@c").contains("not valid"))
        assertTrue(error("upi://pay").contains("no payee"))
    }

    @Test fun rejectsNonUpiContentWithClearMessage() {
        assertTrue(error("https://example.com/menu").startsWith(UpiQr.NOT_UPI))
        assertTrue(error("WIFI:S:Home;T:WPA;P:secret;;").startsWith(UpiQr.NOT_UPI))
        assertTrue(error("just some text").startsWith(UpiQr.NOT_UPI))
        assertTrue(error("upix://pay?pa=a@b1").startsWith(UpiQr.NOT_UPI))
    }

    @Test fun emptyAndNullInputAreErrors() {
        assertTrue(error("").isNotEmpty())
        assertTrue(error("   ").isNotEmpty())
        assertTrue(error(null).isNotEmpty())
    }

    @Test fun rejectsNonPaymentUpiLinks() {
        assertTrue(error("upi://mandate?pa=a@upi&am=10").contains("mandate"))
        assertTrue(error("upi://").contains("incomplete"))
    }

    @Test fun rejectsForeignCurrency() {
        assertTrue(error("upi://pay?pa=a@upi&am=10&cu=USD").contains("INR"))
    }

    @Test fun vpaValidation() {
        assertTrue(UpiQr.isValidVpa("name@okhdfcbank"))
        assertTrue(UpiQr.isValidVpa("9876543210@paytm"))
        assertTrue(UpiQr.isValidVpa("a.b_c-d@ybl"))
        assertTrue(UpiQr.isValidVpa("  name@upi  "))
        assertFalse(UpiQr.isValidVpa("name"))
        assertFalse(UpiQr.isValidVpa("@upi"))
        assertFalse(UpiQr.isValidVpa("name@"))
        assertFalse(UpiQr.isValidVpa("na me@upi"))
        assertFalse(UpiQr.isValidVpa("name@9bank"))
        assertFalse(UpiQr.isValidVpa("name@bank.com"))
        assertFalse(UpiQr.isValidVpa(""))
    }

    @Test fun controlCharactersAndLongValuesAreSanitised() {
        val r = ok("upi://pay?pa=a@upi&pn=Good%0AShop%00&tn=" + "x".repeat(200))
        assertEquals("Good Shop", r.request.payeeName)
        assertEquals(50, r.request.note.length)
    }

    @Test fun invalidMerchantCodeIsDropped() {
        assertEquals("", ok("upi://pay?pa=a@upi&mc=0000").request.merchantCode)
        assertEquals("", ok("upi://pay?pa=a@upi&mc=54A1").request.merchantCode)
    }

    // ── Bharat QR / EMV ──

    private fun tlv(tag: String, value: String) = tag + value.length.toString().padStart(2, '0') + value

    @Test fun bharatQrWithEmbeddedUpiLinkIsParsed() {
        val link = "upi://pay?pa=store@icici&pn=Big%20Store&mc=5411"
        val payload = tlv("00", "01") + tlv("01", "11") + tlv("26", tlv("00", "A000000524") + tlv("01", link)) +
            tlv("52", "5411") + tlv("53", "356") + tlv("58", "IN") + tlv("59", "BIG STORE") + tlv("60", "PUNE") + tlv("63", "A1B2")
        val r = ok(payload)
        assertEquals("store@icici", r.request.payeeVpa)
        assertEquals("Big Store", r.request.payeeName)
        assertEquals("5411", r.request.merchantCode)
    }

    @Test fun bharatQrWithoutUpiIsNotUpi() {
        val payload = tlv("00", "01") + tlv("01", "11") + tlv("02", "4403847800202706") + tlv("52", "5411") +
            tlv("53", "356") + tlv("58", "IN") + tlv("59", "BIG STORE") + tlv("60", "PUNE") + tlv("63", "A1B2")
        assertTrue(error(payload).startsWith(UpiQr.NOT_UPI))
    }

    @Test fun damagedEmvStillFindsLinkAndDropsCrc() {
        val r = ok("000201010211269900upi://pay?pa=store@icici&pn=Store6304A1B2")
        assertEquals("store@icici", r.request.payeeVpa)
        assertEquals("Store", r.request.payeeName)
    }

    // ── Outgoing link ──

    @Test fun buildsLinkWithAllParameters() {
        val uri = UpiLink.build("shop@okaxis", "Sri Krishna Stores", 125050, "Bill #431 & tea", "AD123", "5411")
        assertEquals("upi://pay?pa=shop@okaxis&pn=Sri%20Krishna%20Stores&mc=5411&tr=AD123&tn=Bill%20%23431%20%26%20tea&am=1250.50&cu=INR", uri)
    }

    @Test fun buildsLinkWithOnlyParametersThatHaveValues() {
        assertEquals("upi://pay?pa=a@upi&tr=R1&am=1.00&cu=INR", UpiLink.build("a@upi", "", 100, "  ", "R1"))
    }

    @Test fun amountAlwaysHasTwoDecimals() {
        assertEquals("0.05", UpiLink.formatAmount(5))
        assertEquals("10.00", UpiLink.formatAmount(1000))
        assertEquals("100000.00", UpiLink.formatAmount(UpiRules.MAX_MINOR))
        assertEquals("1234.50", UpiLink.formatAmount(123450))
    }

    @Test fun builtLinkRoundTripsThroughTheParser() {
        val uri = UpiLink.build("cafe@oksbi", "Café & Co = 100%", 9999, "चाय + snacks", "ADREF1")
        val r = ok(uri)
        assertEquals("cafe@oksbi", r.request.payeeVpa)
        assertEquals("Café & Co = 100%", r.request.payeeName)
        assertEquals(9999L, r.request.amountMinor)
        assertEquals("चाय + snacks", r.request.note)
        assertEquals("ADREF1", r.request.txnRef)
    }

    @Test fun encodeEscapesReservedCharacters() {
        assertEquals("a%26b%3Dc%3Fd%23e%2Bf%40g", UpiCodec.encode("a&b=c?d#e+f@g"))
        assertEquals("a@b", UpiCodec.encode("a@b", keepAt = true))
    }

    @Test fun txnRefIsFreshAlphanumericAndShort() {
        val a = UpiLink.newTxnRef(1_795_000_000_000L, java.util.Random(1))
        val b = UpiLink.newTxnRef(1_795_000_000_000L, java.util.Random(2))
        assertNotEquals(a, b)
        assertTrue(a.length in 12..35)
        assertTrue(a.all { it in 'A'..'Z' || it in '0'..'9' })
        assertTrue(a.startsWith("AD"))
    }

    // ── Response from the UPI app ──

    @Test fun successResponse() {
        val o = UpiResponse.parse("txnId=AXI123456&responseCode=00&Status=SUCCESS&txnRef=AD1&ApprovalRefNo=998877", "AD1")
        assertEquals(UpiStatus.SUCCESS, o.status)
        assertEquals("AXI123456", o.txnId)
        assertEquals("00", o.responseCode)
        assertEquals("998877", o.approvalRef)
        assertEquals("AD1", o.txnRef)
    }

    @Test fun responseKeysAnyCaseAnyOrder() {
        assertEquals(UpiStatus.SUCCESS, UpiResponse.parse("STATUS=success&TXNREF=ad1&TxnId=T9", "AD1").status)
        assertEquals("T9", UpiResponse.parse("STATUS=success&TXNREF=ad1&TxnId=T9", "AD1").txnId)
    }

    @Test fun failureResponse() {
        assertEquals(UpiStatus.FAILED, UpiResponse.parse("txnId=&responseCode=ZM&Status=FAILURE&txnRef=AD1", "AD1").status)
        assertEquals(UpiStatus.FAILED, UpiResponse.parse("Status=Failed").status)
    }

    @Test fun submittedOrMissingStatusIsUnconfirmed() {
        assertEquals(UpiStatus.UNCONFIRMED, UpiResponse.parse("txnId=T1&Status=SUBMITTED&txnRef=AD1", "AD1").status)
        assertEquals(UpiStatus.UNCONFIRMED, UpiResponse.parse("txnId=T1&responseCode=00", "AD1").status)
        assertEquals(UpiStatus.UNCONFIRMED, UpiResponse.parse("Status=", "AD1").status)
    }

    @Test fun noResponseIsUnconfirmed() {
        assertEquals(UpiStatus.UNCONFIRMED, UpiResponse.parse(null).status)
        assertEquals(UpiStatus.UNCONFIRMED, UpiResponse.parse("").status)
        assertEquals(UpiStatus.UNCONFIRMED, UpiResponse.parse("&&&==&").status)
        assertEquals(UpiStatus.UNCONFIRMED, UpiResponse.parse("garbage").status)
    }

    @Test fun successForADifferentReferenceIsNotTrusted() {
        assertEquals(UpiStatus.UNCONFIRMED, UpiResponse.parse("Status=SUCCESS&txnRef=OTHER", "AD1").status)
        // A bare "SUCCESS" with no reference could come from any app answering the intent: the user is asked instead.
        assertEquals(UpiStatus.UNCONFIRMED, UpiResponse.parse("Status=SUCCESS", "AD1").status)
        // Our own reference echoed back (any case) is trusted.
        assertEquals(UpiStatus.SUCCESS, UpiResponse.parse("Status=SUCCESS&txnRef=ad1", "AD1").status)
    }

    @Test fun nullAndUndefinedValuesBecomeEmpty() {
        val o = UpiResponse.parse("txnId=undefined&responseCode=null&Status=SUCCESS")
        assertEquals("", o.txnId)
        assertEquals("", o.responseCode)
    }

    @Test fun extrasAreJoinedIntoAResponse() {
        val joined = UpiResponse.fromExtras(mapOf("Status" to "SUCCESS", "txnId" to "A B", "txnRef" to null, "responseCode" to ""))
        val o = UpiResponse.parse(joined)
        assertEquals(UpiStatus.SUCCESS, o.status)
        assertEquals("A B", o.txnId)
    }

    // ── Validation ──

    @Test fun validFormHasNoErrors() {
        assertTrue(UpiRules.validate("shop@okaxis", "Shop", "1,250.50", "Groceries").ok)
        assertTrue(UpiRules.validate("shop@okaxis", "", "100000", "").ok)
    }

    @Test fun amountBoundaries() {
        assertNotNull(UpiRules.validateAmount(""))
        assertNotNull(UpiRules.validateAmount("0"))
        assertNotNull(UpiRules.validateAmount("0.00"))
        assertNull(UpiRules.validateAmount("0.01"))
        assertNull(UpiRules.validateAmount("100000.00"))
        assertNotNull(UpiRules.validateAmount("100000.01"))
        assertNotNull(UpiRules.validateAmount("abc"))
        assertNotNull(UpiRules.validateAmount("1.234"))
    }

    @Test fun noteAndVpaAreValidated() {
        val e = UpiRules.validate("bad", "n".repeat(81), "10", "x".repeat(51))
        assertNotNull(e.vpa)
        assertNotNull(e.name)
        assertNull(e.amount)
        assertNotNull(e.note)
        assertFalse(e.ok)
        assertNull(UpiRules.validate("a@upi", "", "10", "x".repeat(50)).note)
        assertNotNull(UpiRules.validateVpa(""))
    }

    @Test fun statusLabelsNeverSayConfirmed() {
        UpiStatus.all.forEach { assertFalse(UpiRules.statusLabel(it).contains("confirmed", ignoreCase = true) && it == UpiStatus.SUCCESS) }
        assertEquals("Reported paid", UpiRules.statusLabel(UpiStatus.SUCCESS))
        assertEquals("No result received", UpiRules.statusLabel(UpiStatus.INITIATED))
    }
}
