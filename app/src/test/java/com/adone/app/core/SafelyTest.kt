package com.adone.app.core

import com.adone.app.core.util.JsonGuard
import com.adone.app.core.util.Outcome
import com.adone.app.core.util.Safely
import com.adone.app.core.util.safely
import com.adone.app.core.util.safelyOrNull
import com.adone.app.core.util.userMessage
import kotlinx.coroutines.CancellationException
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException

class SafelyTest {

    // ── JSON nesting scan ──

    @Test fun depthOfOrdinaryJson() {
        assertEquals(0, JsonGuard.depth(""))
        assertEquals(0, JsonGuard.depth("42"))
        assertEquals(1, JsonGuard.depth("{}"))
        assertEquals(2, JsonGuard.depth("[1,[2]]"))
        assertEquals(4, JsonGuard.depth("""{"a":[1,{"b":[]}]}"""))
        // Siblings do not add up: only nesting counts.
        assertEquals(2, JsonGuard.depth("[" + "[],".repeat(5_000) + "[]]"))
    }

    @Test fun bracketsInsideStringsDoNotCount() {
        assertEquals(1, JsonGuard.depth("""{"a":"[[[[{{{{"}"""))
        assertEquals(1, JsonGuard.depth("""{"a":"\"[[[["}"""))          // escaped quote does not end the string
        assertEquals(1, JsonGuard.depth("""{"a":"\\","b":"[[["}"""))    // escaped backslash, then a real end of string
        assertEquals(1, JsonGuard.depth("{\"a\":\"" + "]".repeat(500) + "\"}"))
    }

    @Test fun nestingCannotBeHiddenFromTheScan() {
        // Each of these is read as real structure by Android's lenient parser, so the scan must see it too.
        assertEquals(4, JsonGuard.depth("{'a\"':[[[]]]}"))           // single-quoted key containing a double quote
        assertEquals(4, JsonGuard.depth("{a\"b:[[[]]]}"))            // a quote in the middle of a bare word opens nothing
        assertEquals(3, JsonGuard.depth("{/* \" */\"a\":[[]]}"))     // block comment containing a quote
        assertEquals(3, JsonGuard.depth("{// \"\n\"a\":[[]]}"))      // line comment containing a quote
        assertEquals(3, JsonGuard.depth("{# \"\n\"a\":[[]]}"))       // hash comment containing a quote
        assertTrue(JsonGuard.tooDeep("{'k\"':" + "[".repeat(1_000)))
    }

    @Test fun limitIsExactAndTheScanStopsEarly() {
        assertEquals(200, JsonGuard.depth("[".repeat(200)))
        assertFalse(JsonGuard.tooDeep("[".repeat(200)))
        assertTrue(JsonGuard.tooDeep("[".repeat(201)))
        assertEquals(201, JsonGuard.depth("[".repeat(100_000)))       // limit + 1, not the real depth
        assertTrue(JsonGuard.tooDeep("{\"a\":".repeat(100_000)))
        assertEquals(6, JsonGuard.depth("[".repeat(50), limit = 5))
    }

    @Test fun brokenTextNeverThrows() {
        assertEquals(0, JsonGuard.depth("]]]]}}}}"))                  // more closers than openers
        assertEquals(1, JsonGuard.depth("{\"unterminated"))
        assertEquals(1, JsonGuard.depth("{\"ends with a backslash\\"))
        assertEquals(1, JsonGuard.depth("{/* never closed"))
        assertEquals(1, JsonGuard.depth("{/"))
        val random = java.util.Random(7)
        repeat(200) {
            val bytes = ByteArray(random.nextInt(400)).also(random::nextBytes)
            JsonGuard.depth(String(bytes, Charsets.ISO_8859_1))
        }
    }

    // ── messages ──

    @Test fun errorsBecomePlainSentences() {
        assertEquals(Safely.TOO_LARGE, OutOfMemoryError().userMessage("x"))
        assertEquals(Safely.TOO_COMPLEX, StackOverflowError().userMessage("x"))
        assertEquals(Safely.NOT_ALLOWED, SecurityException("Permission Denial: reading com.x.Provider").userMessage("x"))
        assertEquals(Safely.MISSING, FileNotFoundException("/data/user/0/secret.json").userMessage("x"))
        assertEquals(Safely.STORAGE_FULL, IOException("write failed: ENOSPC (No space left on device)").userMessage("x"))
        assertEquals(Safely.BAD_FORMAT, JSONException("Unterminated object at character 12").userMessage("x"))
        assertEquals(Safely.BAD_FORMAT, NumberFormatException("For input string: \"abc\"").userMessage("x"))
    }

    @Test fun unknownFailuresUseTheCallersSentence() {
        assertEquals("Could not save", IOException("EIO").userMessage("Could not save"))
        assertEquals("Could not save", IllegalStateException("boom").userMessage("Could not save"))
        assertEquals(Safely.GENERIC, RuntimeException().userMessage())
    }

    @Test fun theCauseIsUsedWhenTheWrapperSaysNothing() {
        assertEquals(Safely.TOO_LARGE, RuntimeException("wrapped", OutOfMemoryError()).userMessage("x"))
        assertEquals(Safely.TOO_COMPLEX, IllegalStateException(RuntimeException(StackOverflowError())).userMessage("x"))
    }

    @Test fun messagesNeverLeakExceptionTextOrClassNames() {
        val errors = listOf(
            IllegalStateException("at com.adone.app.Foo.bar(Foo.kt:12)"), FileNotFoundException("/storage/emulated/0/private.csv"),
            IOException("java.net.SocketException: reset"), OutOfMemoryError("Failed to allocate a 92000000 byte allocation"),
            NullPointerException("Attempt to invoke virtual method"),
        )
        for (e in errors) {
            val m = e.userMessage("That did not work.")
            for (leak in listOf("com.adone", "java.", "Exception", "Error", "/storage", "Foo.kt", "allocate", "virtual method")) {
                assertFalse("\"$m\" leaks \"$leak\"", m.contains(leak))
            }
        }
    }

    // ── safely ──

    @Test fun safelyReturnsTheValue() {
        val r = safely { 6 * 7 }
        assertEquals(42, r.valueOrNull())
        assertNull(r.messageOrNull())
    }

    @Test fun safelyTurnsExceptionsAndErrorsIntoMessages() {
        val a = safely<Int>("Nope") { throw IllegalArgumentException("x") }
        assertTrue(a is Outcome.Failed)
        assertEquals("Nope", a.messageOrNull())
        assertNull(a.valueOrNull())

        val b = safely<Int>("Nope") { throw OutOfMemoryError() }
        assertEquals(Safely.TOO_LARGE, b.messageOrNull())

        val c = safely<Int>("Nope") { throw StackOverflowError() }
        assertEquals(Safely.TOO_COMPLEX, c.messageOrNull())
    }

    @Test fun safelySurvivesARealStackOverflow() {
        fun dive(n: Int): Int = dive(n + 1) + 1
        assertEquals(Safely.TOO_COMPLEX, safely { dive(0) }.messageOrNull())
        assertNull(safelyOrNull { dive(0) })
    }

    @Test fun cancellationIsAlwaysPassedOn() {
        try {
            safely<Unit> { throw CancellationException("cancelled") }
            fail("CancellationException was swallowed by safely")
        } catch (e: CancellationException) {
            // expected
        }
        try {
            safelyOrNull<Unit> { throw CancellationException("cancelled") }
            fail("CancellationException was swallowed by safelyOrNull")
        } catch (e: CancellationException) {
            // expected
        }
    }

    @Test fun safelyOrNull() {
        assertEquals("ok", safelyOrNull { "ok" })
        assertNull(safelyOrNull<String> { throw IOException("x") })
        assertNull(safelyOrNull<String> { throw OutOfMemoryError() })
    }
}
