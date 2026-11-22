package com.adone.app.feature.ittools

import com.adone.app.feature.ittools.domain.Codecs
import com.adone.app.feature.ittools.domain.HashAlgo
import com.adone.app.feature.ittools.domain.HashTools
import com.adone.app.feature.ittools.domain.JNode
import com.adone.app.feature.ittools.domain.JsonError
import com.adone.app.feature.ittools.domain.JsonTool
import com.adone.app.feature.ittools.domain.JsonTree
import com.adone.app.feature.ittools.domain.JwtTool
import com.adone.app.feature.ittools.domain.PassphraseOptions
import com.adone.app.feature.ittools.domain.PasswordGen
import com.adone.app.feature.ittools.domain.PasswordOptions
import com.adone.app.feature.ittools.domain.QrPayloads
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.time.ZoneOffset
import kotlin.math.ln

class ItCodecDomainTest {
    // ── hashes ──

    private val abc256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test fun hashesTheEmptyString() {
        val h = HashTools.hashText("")
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", h[HashAlgo.MD5])
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", h[HashAlgo.SHA1])
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", h[HashAlgo.SHA256])
        assertEquals("cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e", h[HashAlgo.SHA512])
        assertEquals("00000000", h[HashAlgo.CRC32])
    }

    @Test fun hashesAbc() {
        val h = HashTools.hashText("abc")
        assertEquals("900150983cd24fb0d6963f7d28e17f72", h[HashAlgo.MD5])
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", h[HashAlgo.SHA1])
        assertEquals(abc256, h[HashAlgo.SHA256])
        assertEquals("ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f", h[HashAlgo.SHA512])
        assertEquals("352441c2", h[HashAlgo.CRC32])
        assertEquals(HashAlgo.entries.toList(), h.keys.toList())
        assertEquals("414fa339", HashTools.hashText("The quick brown fox jumps over the lazy dog")[HashAlgo.CRC32])
    }

    @Test fun streamedHashEqualsInMemoryHashAndReportsProgress() {
        val data = ByteArray(1_000_003) { (it * 31).toByte() }
        var last = 0L
        var calls = 0
        val streamed = HashTools.hashStream(ByteArrayInputStream(data)) { last = it; calls++ }
        assertEquals(HashTools.hashBytes(data), streamed)
        assertEquals(data.size.toLong(), last)
        assertTrue(calls >= 1)
    }

    @Test fun streamedHashStopsWhenTheCallerCancels() {
        class Stop : RuntimeException()
        try {
            HashTools.hashStream(ByteArrayInputStream(ByteArray(2_000_000))) { throw Stop() }
            fail("the exception from onProgress must end the read")
        } catch (e: Stop) { /* expected */ }
    }

    @Test fun hmacSha256KnownVector() {
        assertEquals(
            "f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8",
            HashTools.hmacSha256("key".toByteArray(), "The quick brown fox jumps over the lazy dog".toByteArray()),
        )
        // RFC 4231 test case 2.
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", HashTools.hmacSha256("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray()))
        // An empty key is allowed.
        assertEquals("b613679a0814d9ec772f95d778c35fc5ff1697c493715653c6c712144292c5ad", HashTools.hmacSha256(ByteArray(0), ByteArray(0)))
    }

    @Test fun comparesAgainstAPastedHash() {
        val h = HashTools.hashText("abc")
        fun match(s: String) = (HashTools.compare(s, h) as? HashTools.Verdict.Match)?.algo
        assertEquals(HashAlgo.SHA256, match(abc256))
        assertEquals(HashAlgo.SHA256, match("  " + abc256.uppercase().chunked(8).joinToString(" ") + "\n"))
        assertEquals(HashAlgo.SHA256, match("sha256:$abc256"))
        assertEquals(HashAlgo.SHA256, match("$abc256  ubuntu-24.04.iso"))
        assertEquals(HashAlgo.SHA256, match("$abc256 *ubuntu-24.04.iso"))
        assertEquals(HashAlgo.SHA256, match("SHA256 (ubuntu.iso) = $abc256"))
        assertEquals(HashAlgo.MD5, match("90:01:50:98:3C:D2:4F:B0:D6:96:3F:7D:28:E1:7F:72"))
        assertEquals(HashAlgo.CRC32, match("0x352441C2"))
        assertEquals(HashAlgo.SHA256, (HashTools.compare(abc256.replace('b', 'c'), h) as HashTools.Verdict.Mismatch).algo)
        assertNull((HashTools.compare("12345", h) as HashTools.Verdict.Mismatch).algo)
        assertTrue(HashTools.compare("   ", h) is HashTools.Verdict.Empty)
    }

    // ── Base64, URL, hex ──

    @Test fun base64RoundTripsInEveryVariant() {
        val text = "héllo wörld ✓"
        assertEquals("aMOpbGxvIHfDtnJsZCDinJM=", Codecs.base64Encode(text.toByteArray()))
        assertEquals("aMOpbGxvIHfDtnJsZCDinJM", Codecs.base64Encode(text.toByteArray(), padding = false))
        val odd = byteArrayOf(0xFB.toByte(), 0xFF.toByte(), 0xFE.toByte())
        assertEquals("+//+", Codecs.base64Encode(odd))
        assertEquals("-__-", Codecs.base64Encode(odd, urlSafe = true))
        assertEquals("YQ==", Codecs.base64Encode("a".toByteArray()))
        assertEquals("YQ", Codecs.base64Encode("a".toByteArray(), urlSafe = true, padding = false))
        for (s in listOf("aMOpbGxvIHfDtnJsZCDinJM=", "aMOpbGxvIHfDtnJsZCDinJM", "aMOp\nbGxv IHfDtnJs\r\nZCDinJM=")) assertEquals(text, String(Codecs.base64Decode(s)!!, Charsets.UTF_8))
        assertArrayEquals(odd, Codecs.base64Decode("+//+"))
        assertArrayEquals(odd, Codecs.base64Decode("-__-"))
        assertArrayEquals("a".toByteArray(), Codecs.base64Decode("YQ"))
        assertArrayEquals("a".toByteArray(), Codecs.base64Decode("YQ=="))
        val random = ByteArray(1000).also { java.util.Random(7).nextBytes(it) }
        for (url in listOf(false, true)) for (pad in listOf(false, true)) assertArrayEquals(random, Codecs.base64Decode(Codecs.base64Encode(random, url, pad)))
    }

    @Test fun base64RejectsInvalidInput() {
        for (bad in listOf("", "   ", "Y", "YQ=x", "YQ===", "a+b-", "!!!!", "YQ=", "abc def*", "=YQ=")) assertNull(bad, Codecs.base64Decode(bad))
    }

    @Test fun detectsTheBase64Variant() {
        assertEquals(Codecs.Base64Shape(urlSafe = true, padded = true), Codecs.base64Shape("-__-"))
        assertEquals(Codecs.Base64Shape(urlSafe = false, padded = true), Codecs.base64Shape("+//+"))
        assertEquals(Codecs.Base64Shape(urlSafe = false, padded = false), Codecs.base64Shape("YQ"))
        assertEquals(Codecs.Base64Shape(urlSafe = false, padded = true), Codecs.base64Shape("YQ=="))
        assertNull(Codecs.base64Shape("hello world!"))
    }

    @Test fun decodedBytesAreOnlyShownAsTextWhenTheyAreText() {
        assertEquals("✓", Codecs.utf8OrNull(byteArrayOf(0xE2.toByte(), 0x9C.toByte(), 0x93.toByte())))
        assertNull(Codecs.utf8OrNull(byteArrayOf(0xFF.toByte(), 0xFE.toByte())))
        assertNull(Codecs.utf8OrNull(byteArrayOf(0xE2.toByte(), 0x9C.toByte())))
        assertEquals("", Codecs.utf8OrNull(ByteArray(0)))
    }

    @Test fun hexRoundTrip() {
        assertEquals("48656c6c6f", Codecs.hexEncode("Hello".toByteArray()))
        assertEquals("48 65 6C 6C 6F", Codecs.hexEncode("Hello".toByteArray(), " ", upper = true))
        for (s in listOf("48656c6c6f", "48 65 6C 6c 6F", "48:65:6c:6c:6f", "0x48,0x65,0x6c,0x6c,0x6f", "48656c\n6c6f")) assertEquals(s, "Hello", String(Codecs.hexDecode(s)!!))
        for (bad in listOf("", "4", "486", "zz", "48 6g")) assertNull(bad, Codecs.hexDecode(bad))
        val all = ByteArray(256) { it.toByte() }
        assertArrayEquals(all, Codecs.hexDecode(Codecs.hexEncode(all)))
    }

    @Test fun hexDumpLayout() {
        val dump = Codecs.hexDump(byteArrayOf(0x41, 0x42, 0x00))
        assertEquals("000000  41 42 00 " + " ".repeat(41) + "AB.\n", dump)
        val two = Codecs.hexDump(ByteArray(17) { 0x61 })
        assertEquals("000000  61 61 61 61 61 61 61 61  61 61 61 61 61 61 61 61  aaaaaaaaaaaaaaaa\n000010  61 " + " ".repeat(47) + "a\n", two)
        assertTrue(Codecs.hexDump(ByteArray(100), maxBytes = 32).endsWith("… 68 more bytes not shown\n"))
    }

    @Test fun urlEncodingRoundTrip() {
        assertEquals("a%20b%26c%3Dd%2F%C3%A9", Codecs.urlEncode("a b&c=d/é"))
        assertEquals("a+b%26c%3Dd%2F%C3%A9", Codecs.urlEncode("a b&c=d/é", formStyle = true))
        assertEquals("Az09-._~", Codecs.urlEncode("Az09-._~"))
        assertEquals("a b&c=d/é", Codecs.urlDecode("a%20b%26c%3Dd%2F%C3%A9"))
        assertEquals("a b", Codecs.urlDecode("a+b", plusIsSpace = true))
        assertEquals("a+b", Codecs.urlDecode("a+b"))
        assertEquals("✓ é", Codecs.urlDecode("%E2%9C%93 é"))
        assertEquals("😀", Codecs.urlDecode(Codecs.urlEncode("😀")))
        assertEquals("%F0%9F%98%80", Codecs.urlEncode("😀"))
        for (bad in listOf("%4", "%", "%zz", "abc%2", "%FF", "%C3")) assertNull(bad, Codecs.urlDecode(bad))
    }

    // ── JSON ──

    @Test fun formattingKeepsKeyOrderAndNumberText() {
        val src = """{"b":1.0,"a":1e3,"n":12345678901234567890,"z":-0.5E+10,"s":"x\u00e9\/","t":true,"u":null}"""
        val node = JsonTool.parse(src)
        assertEquals(src, JsonTool.minify(node))
        assertEquals(
            "{\n  \"b\": 1.0,\n  \"a\": 1e3,\n  \"n\": 12345678901234567890,\n  \"z\": -0.5E+10,\n  \"s\": \"x\\u00e9\\/\",\n  \"t\": true,\n  \"u\": null\n}",
            JsonTool.pretty(node, "  "),
        )
        assertEquals("""{"a":1e3,"b":1.0,"n":12345678901234567890,"s":"x\u00e9\/","t":true,"u":null,"z":-0.5E+10}""", JsonTool.minify(JsonTool.sortKeys(node)))
        assertEquals("xé/", ((node as JNode.Obj).get("s") as JNode.Str).value)
    }

    @Test fun prettyPrintsNestingWithTabsAndFourSpaces() {
        val node = JsonTool.parse("""{"a":[],"b":{},"c":[1,{"d":null}]}""")
        assertEquals("{\n\t\"a\": [],\n\t\"b\": {},\n\t\"c\": [\n\t\t1,\n\t\t{\n\t\t\t\"d\": null\n\t\t}\n\t]\n}", JsonTool.pretty(node, "\t"))
        assertEquals("[\n    1,\n    2\n]", JsonTool.pretty(JsonTool.parse(" [1 , 2] "), "    "))
        assertEquals("[1,2]", JsonTool.minify(JsonTool.parse("\uFEFF[\n1,\t2\r\n]")))
        assertEquals("42", JsonTool.pretty(JsonTool.parse("42")))
    }

    private fun error(text: String): JsonError = try { JsonTool.parse(text); throw AssertionError("should not parse: $text") } catch (e: JsonError) { e }

    @Test fun reportsLineAndColumnOfTheFirstError() {
        error("""{"a":1,}""").let { assertEquals(1, it.line); assertEquals(8, it.column); assertEquals(7, it.offset); assertEquals("Trailing comma before '}'", it.reason) }
        error("{\n  \"a\": 1\n  \"b\": 2\n}").let { assertEquals(3, it.line); assertEquals(3, it.column); assertEquals("Expected ',' or '}'", it.reason) }
        error("[1, 2").let { assertEquals(1, it.line); assertEquals(6, it.column); assertTrue(it.reason, it.reason.startsWith("Array is never closed")) }
        error("""{"a":01}""").let { assertEquals(7, it.column); assertEquals("Numbers cannot start with 0", it.reason) }
        error("").let { assertEquals(1, it.line); assertEquals(1, it.column) }
        error("\"abc").let { assertEquals(1, it.column); assertEquals("String is never closed", it.reason) }
        error("""{"a":1} x""").let { assertEquals(9, it.column); assertEquals("Unexpected text after the end of the document", it.reason) }
        error("[1,\n 2,\n tru]").let { assertEquals(3, it.line); assertEquals(2, it.column) }
        error("{'a':1}").let { assertEquals(2, it.column) }
        error("[\"a\nb\"]").let { assertEquals(1, it.line); assertEquals(4, it.column); assertEquals("Line break inside a string", it.reason) }
        assertEquals("Trailing comma before '}' at line 1, column 8", error("""{"a":1,}""").message)
        for (bad in listOf("-", "1.", "1e", "+1", ".5", "nul", "[1 2]", "{\"a\" 1}", "{\"a\":}", "[,]", "\"\\q\"", "\"\\u12g4\"", "{1:2}")) assertNotNull(bad, JsonTool.validate(bad))
        for (good in listOf("0", "-0", "1.5e-3", "\"\"", "[]", "{}", " null ", "[[[]]]", "\"\\ud83d\\ude00\"")) assertNull(good, JsonTool.validate(good))
    }

    @Test fun refusesDeepNestingAndOversizedInput() {
        assertNull(JsonTool.validate("[".repeat(200) + "]".repeat(200)))
        val tooDeep = error("[".repeat(201) + "]".repeat(201))
        assertEquals("Nested more than 200 levels deep", tooDeep.reason)
        assertEquals(201, tooDeep.column)
        // A hostile document: a hundred thousand brackets must be refused at level 200, long before the stack is at risk.
        assertEquals("Nested more than 200 levels deep", error("[".repeat(100_000)).reason)
        assertEquals("Nested more than 200 levels deep", error("{\"a\":".repeat(100_000)).reason)
        assertEquals("Larger than 5 MB", error(" ".repeat(JsonTool.MAX_CHARS + 1)).reason)
    }

    @Test fun lenientModeReadsWhatPeoplePaste() {
        val node = JsonTool.parse("{a:1, 'b':'x', /* c */ \"d\":[1,2,], // e\n}", lenient = true)
        assertEquals("""{"a":1,"b":"x","d":[1,2]}""", JsonTool.minify(node))
        assertNotNull(JsonTool.validate("{a:1}"))
        try { JsonTool.parse("/* never closed", lenient = true); fail() } catch (e: JsonError) { assertEquals("Comment is never closed", e.reason) }
    }

    @Test fun escapesAndUnescapesStrings() {
        assertEquals("\"a\\\"b\\\\c\\n\\t\\u0001é\"", JsonTool.quote("a\"b\\c\n\t\u0001é"))
        assertEquals("a\nb", JsonTool.unquote("\"a\\nb\""))
        assertEquals("aA\t/", JsonTool.unquote("a\\u0041\\t\\/"))
        assertEquals("plain", JsonTool.unquote("plain"))
        assertNull(JsonTool.unquote("bad\\q"))
        assertNull(JsonTool.unquote("un\"escaped"))
        val odd = "tab\t quote\" back\\ nl\n uni✓ \u0000"
        assertEquals(odd, JsonTool.unquote(JsonTool.quote(odd)))
    }

    @Test fun extractsByPath() {
        val root = JsonTool.parse("""{"a":{"b":[{"c":42},{"c":"x"}]},"k.e y":true,"":1}""")
        assertEquals("42", (JsonTool.extract(root, "a.b[0].c") as JNode.Num).text)
        assertEquals("x", (JsonTool.extract(root, "$.a.b[1].c") as JNode.Str).value)
        assertEquals("x", (JsonTool.extract(root, "a.b[-1].c") as JNode.Str).value)
        assertEquals(true, (JsonTool.extract(root, "[\"k.e y\"]") as JNode.Bool).value)
        assertEquals(true, (JsonTool.extract(root, "$['k.e y']") as JNode.Bool).value)
        assertEquals("""[{"c":42},{"c":"x"}]""", JsonTool.minify(JsonTool.extract(root, "a.b")!!))
        assertTrue(JsonTool.extract(root, "") === root)
        assertTrue(JsonTool.extract(root, "$") === root)
        for (bad in listOf("a.x", "a.b[5]", "a..b", "a.b[x]", "a.b[0", "a.b.c", "a.", "[\"k.e y\"")) assertNull(bad, JsonTool.extract(root, bad))
    }

    @Test fun buildsOnlyTheVisibleTreeRows() {
        val root = JsonTool.parse("""{"a":1,"b":[1,"two"],"c":{}}""")
        assertEquals(listOf("$"), JsonTree.rows(root, emptySet()).map { it.path })
        val top = JsonTree.rows(root, setOf("$"))
        assertEquals(listOf("$", "$.a", "$.b", "$.c"), top.map { it.path })
        assertEquals(listOf("{ 3 keys }", "1", "[ 2 items ]", "{}"), top.map { it.preview })
        assertEquals(listOf(true, false, true, false), top.map { it.expandable })
        assertEquals(listOf(true, false, false, false), top.map { it.expanded })
        val open = JsonTree.rows(root, setOf("$", "$.b"))
        assertEquals(listOf("$", "$.a", "$.b", "$.b[0]", "$.b[1]", "$.c"), open.map { it.path })
        assertEquals(listOf(0, 1, 1, 2, 2, 1), open.map { it.depth })
        assertEquals("\"two\"", open[4].preview)
        assertEquals(setOf("$", "$.b"), JsonTree.pathsTo(root, 2))
        assertEquals(setOf("$"), JsonTree.pathsTo(root, 1))
        val big = JsonTool.parse("[" + (1..10_000).joinToString(",") + "]")
        assertEquals(JsonTree.MAX_ROWS, JsonTree.rows(big, setOf("$")).size)
    }

    // ── JWT ──

    private val jwtIo = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkpvaG4gRG9lIiwiaWF0IjoxNTE2MjM5MDIyfQ.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"

    private fun b64(s: String) = Codecs.base64Encode(s.toByteArray(), urlSafe = true, padding = false)
    private fun ok(token: String) = (JwtTool.decode(token) as JwtTool.Decoded.Ok).parts
    private fun bad(token: String) = (JwtTool.decode(token) as JwtTool.Decoded.Error).message

    @Test fun decodesTheReferenceToken() {
        val p = ok(jwtIo)
        assertEquals("HS256", p.alg)
        assertEquals("""{"alg":"HS256","typ":"JWT"}""", JsonTool.minify(p.header))
        assertEquals("""{"sub":"1234567890","name":"John Doe","iat":1516239022}""", JsonTool.minify(p.payload!!))
        assertEquals(32, p.signature.size)
        assertEquals(jwtIo.substringBeforeLast('.'), p.signingInput)
        assertEquals("HS256", ok("Bearer $jwtIo\n").alg)
    }

    @Test fun verifiesHs256WithTheKnownSecret() {
        val p = ok(jwtIo)
        assertEquals(true, JwtTool.verifyHmac(p, "your-256-bit-secret".toByteArray()))
        assertEquals(false, JwtTool.verifyHmac(p, "your-256-bit-secreT".toByteArray()))
        assertEquals(false, JwtTool.verifyHmac(p, ByteArray(0)))
        val parts = jwtIo.split('.')
        val forged = parts[0] + "." + b64("""{"sub":"1234567890","name":"John Doe","admin":true,"iat":1516239022}""") + "." + parts[2]
        assertEquals(false, JwtTool.verifyHmac(ok(forged), "your-256-bit-secret".toByteArray()))
    }

    @Test fun verifiesHs384AndHs512() {
        for ((alg, mac) in listOf("HS384" to "HmacSHA384", "HS512" to "HmacSHA512")) {
            val input = b64("""{"alg":"$alg"}""") + "." + b64("""{"sub":"a"}""")
            val sig = javax.crypto.Mac.getInstance(mac).apply { init(javax.crypto.spec.SecretKeySpec("s3cret".toByteArray(), mac)) }.doFinal(input.toByteArray())
            val p = ok(input + "." + Codecs.base64Encode(sig, urlSafe = true, padding = false))
            assertEquals(alg, true, JwtTool.verifyHmac(p, "s3cret".toByteArray()))
            assertEquals(alg, false, JwtTool.verifyHmac(p, "other".toByteArray()))
        }
    }

    @Test fun explainsTimeClaims() {
        assertEquals("45 s", JwtTool.span(45))
        assertEquals("59 min", JwtTool.span(3599))
        assertEquals("expired 3 h ago", JwtTool.relative("exp", 1000, 1000 + 3 * 3600 + 59))
        assertEquals("expired 0 s ago", JwtTool.relative("exp", 1000, 1000))
        assertEquals("valid for 2 d", JwtTool.relative("exp", 1000 + 2 * 86_400 + 5, 1000))
        assertEquals("not valid for another 5 min", JwtTool.relative("nbf", 1300, 1000))
        assertEquals("valid since 1 h ago", JwtTool.relative("nbf", 1000, 4600))
        assertEquals("10 min ago", JwtTool.relative("iat", 1000, 1600))
        val rows = JwtTool.claims(ok(jwtIo), 1516239022L + 3 * 3600, ZoneOffset.UTC)
        assertEquals(listOf("sub", "name", "iat"), rows.map { it.name })
        assertEquals("1234567890", rows[0].value)
        assertEquals("18 Jan 2018, 01:30:22 Z · 3 h ago", rows[2].value)
        assertEquals("Issued at", rows[2].meaning)
        assertTrue(rows[0].meaning.startsWith("Subject"))
    }

    @Test fun warnsAboutUnsignedExpiredAndSelfDescribingTokens() {
        val none = ok(b64("""{"alg":"none"}""") + "." + b64("""{"sub":"a","exp":1000}""") + ".")
        assertEquals(0, none.signature.size)
        assertNull(JwtTool.verifyHmac(none, "x".toByteArray()))
        val w = JwtTool.warnings(none, 2000)
        assertTrue(w.toString(), w.any { it.contains("NOT signed") })
        assertTrue(w.toString(), w.contains("The token has expired."))
        assertFalse(JwtTool.warnings(none, 500).contains("The token has expired."))
        val hs = JwtTool.warnings(ok(jwtIo), 1516239022)
        assertTrue(hs.toString(), hs.any { it.startsWith("HS256 is a shared-secret signature") })
        assertTrue(hs.toString(), hs.any { it.startsWith("No exp claim") })
        val jku = ok(b64("""{"alg":"RS256","jku":"https://evil.example/keys"}""") + "." + b64("""{"exp":99999999999999,"nbf":5000}""") + ".AAAA")
        val jw = JwtTool.warnings(jku, 2000)
        assertTrue(jw.toString(), jw.any { it.contains("\"jku\"") })
        assertTrue(jw.toString(), jw.any { it.contains("milliseconds") })
        assertTrue(jw.toString(), jw.any { it.contains("not valid yet") })
    }

    @Test fun explainsWhatIsNotAToken() {
        assertTrue(bad("").startsWith("Paste a token"))
        assertTrue(bad("abc").contains("three parts"))
        assertTrue(bad("a.b").contains("this has 2"))
        assertTrue(bad("a.b.c.d.e").contains("encrypted token"))
        assertTrue(bad("!!!.e30.sig").contains("header"))
        assertTrue(bad(b64("[1]") + ".e30.sig").contains("JSON object"))
        assertTrue(bad(b64("""{"alg":"HS256"}""") + ".****.sig").contains("payload"))
        assertTrue(bad("x".repeat(JwtTool.MAX_CHARS + 1)).contains("too long"))
        // A payload that is text but not JSON is still shown.
        val text = ok(b64("""{"alg":"HS256"}""") + "." + b64("just text") + ".AAAA")
        assertNull(text.payload)
        assertEquals("just text", text.payloadText)
    }

    private fun pem(label: String, der: ByteArray) = "-----BEGIN $label-----\n" + java.util.Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) + "\n-----END $label-----\n"
    private fun valid(token: String, key: String) = (JwtTool.verifyPublicKey(ok(token), key) as JwtTool.KeyCheck.Result).valid

    @Test fun verifiesRsaSignaturesWithAPastedPublicKey() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val input = b64("""{"alg":"RS256","typ":"JWT"}""") + "." + b64("""{"sub":"rsa"}""")
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(pair.private); update(input.toByteArray()); sign() }
        val token = input + "." + Codecs.base64Encode(sig, urlSafe = true, padding = false)
        val spki = pem("PUBLIC KEY", pair.public.encoded)
        assertTrue(valid(token, spki))
        assertEquals("RSA key, 2048 bits", (JwtTool.verifyPublicKey(ok(token), spki) as JwtTool.KeyCheck.Result).keyInfo)
        // The same key in the older PKCS#1 wrapping: SubjectPublicKeyInfo of a 2048-bit key has a fixed 24-byte header.
        assertTrue(valid(token, pem("RSA PUBLIC KEY", pair.public.encoded.copyOfRange(24, pair.public.encoded.size))))
        val forged = b64("""{"alg":"RS256","typ":"JWT"}""") + "." + b64("""{"sub":"root"}""") + "." + token.substringAfterLast('.')
        assertFalse(valid(forged, spki))
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertFalse(valid(token, pem("PUBLIC KEY", other.public.encoded)))
        assertTrue(JwtTool.verifyPublicKey(ok(token), "not a key") is JwtTool.KeyCheck.Problem)
        assertTrue(JwtTool.verifyPublicKey(ok(jwtIo), spki) is JwtTool.KeyCheck.Problem)

        val psInput = b64("""{"alg":"PS256"}""") + "." + b64("""{"sub":"pss"}""")
        val psSig = Signature.getInstance("RSASSA-PSS").run {
            setParameter(PSSParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec("SHA-256"), 32, 1))
            initSign(pair.private); update(psInput.toByteArray()); sign()
        }
        assertTrue(valid(psInput + "." + Codecs.base64Encode(psSig, urlSafe = true, padding = false), spki))
    }

    @Test fun verifiesEcSignaturesWithAPastedPublicKey() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val input = b64("""{"alg":"ES256"}""") + "." + b64("""{"sub":"ec"}""")
        // JWT carries R || S, which the JDK calls the P1363 format.
        val raw = Signature.getInstance("SHA256withECDSAinP1363Format").run { initSign(pair.private); update(input.toByteArray()); sign() }
        assertEquals(64, raw.size)
        val token = input + "." + Codecs.base64Encode(raw, urlSafe = true, padding = false)
        val key = pem("PUBLIC KEY", pair.public.encoded)
        assertTrue(valid(token, key))
        assertEquals("EC key, 256 bits", (JwtTool.verifyPublicKey(ok(token), key) as JwtTool.KeyCheck.Result).keyInfo)
        val tampered = raw.clone().also { it[10] = (it[10] + 1).toByte() }
        assertFalse(valid(input + "." + Codecs.base64Encode(tampered, urlSafe = true, padding = false), key))
        // An RSA token checked with an EC key is a mismatch, not "invalid".
        assertTrue(JwtTool.verifyPublicKey(ok(b64("""{"alg":"RS256"}""") + ".e30.AAAA"), key) is JwtTool.KeyCheck.Problem)
        assertArrayEquals(byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x01, 0x02, 0x01, 0x02), JwtTool.ecRawToDer(byteArrayOf(0x01, 0x02)))
        assertArrayEquals(byteArrayOf(0x30, 0x08, 0x02, 0x02, 0x00, 0x80.toByte(), 0x02, 0x02, 0x00, 0xFF.toByte()), JwtTool.ecRawToDer(byteArrayOf(0x80.toByte(), 0xFF.toByte())))
        assertNull(JwtTool.ecRawToDer(ByteArray(3)))
    }

    // ── passwords ──

    @Test fun everyChosenClassAppearsWhenRequired() {
        val rnd = SecureRandom()
        repeat(300) {
            val p = PasswordGen.random(PasswordOptions(length = 8), rnd)!!
            assertEquals(8, p.length)
            assertTrue(p, p.any { it in PasswordGen.LOWER })
            assertTrue(p, p.any { it in PasswordGen.UPPER })
            assertTrue(p, p.any { it in PasswordGen.DIGITS })
            assertTrue(p, p.any { it in PasswordGen.SYMBOLS })
            assertTrue(p, p.all { it in PasswordGen.LOWER + PasswordGen.UPPER + PasswordGen.DIGITS + PasswordGen.SYMBOLS })
        }
    }

    @Test fun respectsClassAndLookAlikeChoices() {
        val rnd = SecureRandom()
        repeat(100) {
            val digits = PasswordGen.random(PasswordOptions(length = 12, lower = false, upper = false, symbols = false), rnd)!!
            assertTrue(digits, digits.length == 12 && digits.all { it.isDigit() })
            val clean = PasswordGen.random(PasswordOptions(length = 64, excludeLookAlikes = true), rnd)!!
            assertTrue(clean, clean.none { it in PasswordGen.LOOK_ALIKES })
            val letters = PasswordGen.random(PasswordOptions(length = 16, digits = false, symbols = false, requireEach = false), rnd)!!
            assertTrue(letters, letters.all { it in PasswordGen.LOWER || it in PasswordGen.UPPER })
        }
        assertNull(PasswordGen.random(PasswordOptions(lower = false, upper = false, digits = false, symbols = false)))
        assertEquals(PasswordGen.MIN_LENGTH, PasswordGen.random(PasswordOptions(length = 2))!!.length)
        assertEquals(PasswordGen.MAX_LENGTH, PasswordGen.random(PasswordOptions(length = 5000))!!.length)
        assertTrue("two passwords must differ", PasswordGen.random(PasswordOptions(length = 32)) != PasswordGen.random(PasswordOptions(length = 32)))
    }

    private fun log2(x: Double) = ln(x) / ln(2.0)

    @Test fun entropyMaths() {
        assertEquals(32, PasswordGen.SYMBOLS.length)
        assertEquals(10 * log2(26.0), PasswordGen.entropyRandom(PasswordOptions(length = 10, upper = false, digits = false, symbols = false)), 1e-9)
        assertEquals(47.004, PasswordGen.entropyRandom(PasswordOptions(length = 10, upper = false, digits = false, symbols = false)), 0.001)
        assertEquals(20 * log2(94.0), PasswordGen.entropyRandom(PasswordOptions(length = 20)), 1e-9)
        assertEquals(131.09, PasswordGen.entropyRandom(PasswordOptions(length = 20)), 0.01)
        assertEquals(20 * log2(84.0), PasswordGen.entropyRandom(PasswordOptions(length = 20, excludeLookAlikes = true)), 1e-9)
        assertEquals(0.0, PasswordGen.entropyRandom(PasswordOptions(lower = false, upper = false, digits = false, symbols = false)), 0.0)
        assertEquals(55.0, PasswordGen.entropyPassphrase(2048, PassphraseOptions(words = 5)), 1e-9)
        assertEquals(55.0 + log2(50.0), PasswordGen.entropyPassphrase(2048, PassphraseOptions(words = 5, addNumber = true)), 1e-9)
        assertEquals(6 * log2(10.0), PasswordGen.entropyPin(6), 1e-9)
        assertEquals(listOf("Weak", "Fair", "Good", "Strong", "Very strong"), listOf(20.0, 45.0, 70.0, 100.0, 140.0).map { PasswordGen.strength(it).label })
        assertEquals(1f, PasswordGen.strength(500.0).fraction, 0f)
        assertEquals(0.5f, PasswordGen.strength(64.0).fraction, 0.0001f)
    }

    @Test fun passphrasesAndPins() {
        // Letters only, like the real list: "waaa", "waab", ...
        val words = List(2048) { i -> "w" + ('a' + i / 676) + ('a' + i / 26 % 26) + ('a' + i % 26) }
        val rnd = SecureRandom()
        repeat(100) {
            val p = PasswordGen.passphrase(words, PassphraseOptions(words = 6, separator = "."), rnd)!!
            assertEquals(6, p.split('.').size)
            assertTrue(p, p.split('.').all { it in words })
            val cap = PasswordGen.passphrase(words, PassphraseOptions(words = 4, separator = " ", capitalise = true, addNumber = true), rnd)!!
            assertEquals(4, cap.split(' ').size)
            assertTrue(cap, cap.split(' ').all { it[0] == 'W' })
            assertEquals(cap, 1, cap.count { it.isDigit() })
            val pin = PasswordGen.pin(6, rnd)
            assertTrue(pin, pin.length == 6 && pin.all { it.isDigit() })
        }
        assertEquals(3, PasswordGen.passphrase(words, PassphraseOptions(words = 1))!!.split('-').size)
        assertNull(PasswordGen.passphrase(emptyList(), PassphraseOptions()))
        assertEquals(4, PasswordGen.pin(1).length)
        assertEquals(12, PasswordGen.pin(99).length)
        assertEquals(listOf("alpha", "beta"), PasswordGen.parseWords("alpha\n  beta \nAlpha\nab\nx-ray\nalpha\n\n"))
    }

    @Test fun bundledWordListIsLargeEnough() {
        val file = File("src/main/assets/ittools/words.txt")
        assumeTrue(file.exists())
        val words = PasswordGen.parseWords(file.readText())
        assertTrue("words: ${words.size}", words.size >= 2048)
        assertEquals(words.size, words.toSet().size)
        assertTrue(PasswordGen.entropyPassphrase(words.size, PassphraseOptions(words = 5)) >= 55.0)
    }

    // ── QR payloads ──

    @Test fun wifiPayloadEscapesSpecialCharacters() {
        assertEquals("WIFI:T:WPA;S:Home;P:secret123;;", QrPayloads.wifi("Home", "secret123"))
        assertEquals("WIFI:T:WPA;S:My\\;Net;P:p\\:a\\\\ss\\,\\\"w\\\";;", QrPayloads.wifi("My;Net", "p:a\\ss,\"w\""))
        assertEquals("WIFI:T:nopass;S:Cafe;;", QrPayloads.wifi("Cafe", "ignored", "nopass"))
        assertEquals("WIFI:T:WEP;S:x;P:y;H:true;;", QrPayloads.wifi("x", "y", "WEP", hidden = true))
        assertNull(QrPayloads.wifi("", "x"))
        assertNull(QrPayloads.wifi("x", ""))
        assertEquals("a\\\\b\\;c\\,d\\:e\\\"f", QrPayloads.wifiEscape("a\\b;c,d:e\"f"))
    }

    @Test fun vcardPayload() {
        assertEquals(
            "BEGIN:VCARD\r\nVERSION:3.0\r\nN:Lovelace;Ada;;;\r\nFN:Ada Lovelace\r\nORG:Analytical\\; Engines\\, Ltd\r\nTEL;TYPE=CELL:+44 20 1234\r\nEMAIL:ada@example.com\r\nNOTE:line one\\nline two\r\nEND:VCARD\r\n",
            QrPayloads.vcard(QrPayloads.Contact("Ada", "Lovelace", "Analytical; Engines, Ltd", phone = "+44 20 1234", email = "ada@example.com", note = "line one\nline two")),
        )
        assertEquals("BEGIN:VCARD\r\nVERSION:3.0\r\nN:;;;;\r\nFN:Acme\r\nORG:Acme\r\nEND:VCARD\r\n", QrPayloads.vcard(QrPayloads.Contact(organisation = "Acme")))
        assertNull(QrPayloads.vcard(QrPayloads.Contact(phone = "123")))
    }

    @Test fun otherPayloads() {
        assertEquals("https://example.com", QrPayloads.url(" example.com "))
        assertEquals("http://x.y/z", QrPayloads.url("http://x.y/z"))
        assertNull(QrPayloads.url("a b"))
        assertEquals("mailto:a@b.com?subject=Hi%20there&body=x%26y", QrPayloads.email("a@b.com", "Hi there", "x&y"))
        assertEquals("mailto:a@b.com", QrPayloads.email("a@b.com"))
        assertNull(QrPayloads.email("nobody"))
        assertEquals("SMSTO:+919876543210:Hello", QrPayloads.sms("+91 98765 43210", "Hello"))
        assertEquals("tel:0225550100", QrPayloads.phone("(022) 555-0100"))
        assertNull(QrPayloads.phone("call me"))
        assertEquals("geo:12.9716,77.5946", QrPayloads.geo("12.9716", " 77.5946"))
        assertNull(QrPayloads.geo("91", "0"))
        assertNull(QrPayloads.geo("x", "0"))
        assertEquals("upi://pay?pa=name@bank&pn=A%20B&am=150.50&cu=INR&tn=Rent%20May", QrPayloads.upi("name@bank", "A B", "150.50", "Rent May"))
        assertEquals("upi://pay?pa=shop.1@okbank&cu=INR", QrPayloads.upi("shop.1@okbank", ""))
        assertNull(QrPayloads.upi("bad", "x"))
        assertNull(QrPayloads.upi("a@b", "x"))
        assertNull(QrPayloads.upi("name@bank", "x", "1.234"))
        assertEquals(2953, QrPayloads.CAPACITY["L"])
    }
}
