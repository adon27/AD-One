package com.adone.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.adone.app.feature.vault.passkey.AuthenticatorData
import com.adone.app.feature.vault.passkey.PasskeyCodec
import com.adone.app.feature.vault.passkey.PasskeyCrypto
import com.adone.app.feature.vault.passkey.PasskeyRecord
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec

/** Passkeys on a real Android runtime: the phone's own crypto provider, the manifest entry, and the system sheet. */
@RunWith(AndroidJUnit4::class)
class PasskeyDeviceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun keysMadeOnTheDeviceSignAndSurviveStorage() {
        val key = PasskeyCrypto.generate()
        val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(key.spki)) as ECPublicKey
        assertEquals(pub.w.affineX, BigInteger(1, key.x))
        assertEquals(pub.w.affineY, BigInteger(1, key.y))

        // The private key goes through the stored form before it signs, as it does in the vault.
        val stored = PasskeyCodec.encode(
            PasskeyRecord("example.com", "Example", byteArrayOf(1), "qa", "QA", PasskeyCrypto.newCredentialId(), key.pkcs8, 1L)
        )
        val back = PasskeyCodec.decodeOrNull(stored)!!
        val signed = AuthenticatorData.forAssertion("example.com") + PasskeyCrypto.sha256("client data".toByteArray())
        val signature = PasskeyCrypto.sign(back.privateKey, signed)
        assertTrue(Signature.getInstance("SHA256withECDSA").apply { initVerify(pub); update(signed) }.verify(signature))
        assertEquals(77, PasskeyCrypto.coseKey(key.x, key.y).size)
    }

    @Test fun theProviderServiceIsDeclaredForTheSystemOnly() {
        val found = context.packageManager.queryIntentServices(
            Intent("android.service.credentials.CredentialProviderService").setPackage(context.packageName), 0,
        )
        assertEquals(1, found.size)
        assertEquals("com.adone.app.feature.vault.passkey.AdOnePasskeyService", found[0].serviceInfo.name)
        assertEquals("android.permission.BIND_CREDENTIAL_PROVIDER_SERVICE", found[0].serviceInfo.permission)
    }

    /**
     * The vault card reads this to show On / Off. On the Android 14 emulator image the system service itself fails
     * with a NullPointerException (seen 2026-11-23), which is why the card has a "Check settings" state; the answer
     * is only logged here, and the test fails for anything other than an answer or that system-side failure.
     */
    @Test fun theSystemIsAskedWhetherAdOneIsAnEnabledProvider() {
        val manager = context.getSystemService(android.credentials.CredentialManager::class.java)!!
        val answer = try {
            manager.isEnabledCredentialProviderService(
                android.content.ComponentName(context, com.adone.app.feature.vault.passkey.AdOnePasskeyService::class.java)
            ).toString()
        } catch (e: NullPointerException) {
            "unknown (system service threw NullPointerException)"
        }
        Log.i("PasskeyDeviceTest", "providerEnabled=$answer")
    }

    /**
     * Asks Android for a new passkey the way an app does, so the system sheet and AD ONE's screen can be driven by
     * hand or over adb while it waits. Runs only with `-e passkeyFlow true`. The caller is AD ONE itself, which
     * example.com does not list as one of its apps, so the expected end is AD ONE refusing and the user closing it.
     */
    @Test fun systemSheetLeadsToAdOneWhichRefusesAnAppTheSiteDoesNotList() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("passkeyFlow") == "true")
        val json = """{"rp":{"id":"example.com","name":"Example"},"user":{"id":"cWEtdXNlcg","name":"qa@example.com","displayName":"QA"},""" +
            """"challenge":"AAECAwQFBgcICQoLDA0ODw","pubKeyCredParams":[{"type":"public-key","alg":-7}],"authenticatorSelection":{"residentKey":"required"}}"""
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var activity: Activity? = null
            scenario.onActivity { activity = it }
            val outcome: Any = runBlocking {
                try {
                    withTimeout(180_000) { CredentialManager.create(activity!!).createCredential(activity!!, CreatePublicKeyCredentialRequest(json)) }
                    "created"
                } catch (e: CreateCredentialException) {
                    e
                }
            }
            Log.i("PasskeyDeviceTest", "outcome=" + ((outcome as? CreateCredentialException)?.type ?: outcome))
            assertTrue("expected the user's cancel after AD ONE refused, got $outcome", outcome is CreateCredentialCancellationException)
        }
    }
}
