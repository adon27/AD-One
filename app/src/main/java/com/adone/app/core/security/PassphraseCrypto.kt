package com.adone.app.core.security

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class WrongPassphraseException : Exception("Wrong passphrase or damaged file")
class NotAnAdOneFileException : Exception("This is not an AD ONE backup file")

/**
 * Passphrase-based encryption for backups and sync snapshots (pure JVM, unit tested).
 *
 * Current format (v2):  "ADONE2" | iterations(4, big endian) | salt(16) | iv(12) | AES-256-GCM(gzip(plaintext))
 *   AAD = magic + iterations, so neither can be altered without failing authentication.
 * Legacy format (v1):   "ADONE1" | salt(16) | iv(12) | ciphertext, fixed 210 000 iterations. Still readable.
 */
object PassphraseCrypto {
    private val MAGIC_V1 = "ADONE1".toByteArray(Charsets.US_ASCII)
    private val MAGIC_V2 = "ADONE2".toByteArray(Charsets.US_ASCII)
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val ITERATIONS_V1 = 210_000

    /** OWASP 2023 recommendation for PBKDF2-HMAC-SHA256. */
    const val ITERATIONS = 600_000
    private const val MIN_ACCEPTED_ITERATIONS = 100_000
    private const val MAX_ACCEPTED_ITERATIONS = 10_000_000
    const val MIN_PASSPHRASE_LENGTH = 10

    /** Upper bound on decompressed size, so a crafted file cannot exhaust memory. */
    const val MAX_PLAINTEXT_BYTES = 256 * 1024 * 1024

    internal fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(plain: ByteArray, passphrase: CharArray, iterations: Int = ITERATIONS): ByteArray {
        require(passphrase.size >= MIN_PASSPHRASE_LENGTH) { "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters" }
        val random = SecureRandom()
        val salt = ByteArray(SALT_LEN).also(random::nextBytes)
        val iv = ByteArray(IV_LEN).also(random::nextBytes)
        val header = MAGIC_V2 + ByteBuffer.allocate(4).putInt(iterations).array()
        val zipped = ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(plain) } }.toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt, iterations), GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        return header + salt + iv + cipher.doFinal(zipped)
    }

    fun decrypt(data: ByteArray, passphrase: CharArray): ByteArray {
        if (data.size < 6) throw NotAnAdOneFileException()
        val magic = data.copyOfRange(0, 6)
        val aad: ByteArray
        val iterations: Int
        when {
            magic.contentEquals(MAGIC_V2) -> {
                if (data.size < 10) throw NotAnAdOneFileException()
                aad = data.copyOfRange(0, 10)
                iterations = ByteBuffer.wrap(data, 6, 4).int
                // Refuse absurd work factors: too low is a downgrade, too high is a denial of service.
                if (iterations !in MIN_ACCEPTED_ITERATIONS..MAX_ACCEPTED_ITERATIONS) throw NotAnAdOneFileException()
            }
            magic.contentEquals(MAGIC_V1) -> { aad = magic; iterations = ITERATIONS_V1 }
            else -> throw NotAnAdOneFileException()
        }
        val header = aad.size + SALT_LEN + IV_LEN
        if (data.size < header + 16) throw NotAnAdOneFileException()
        val salt = data.copyOfRange(aad.size, aad.size + SALT_LEN)
        val iv = data.copyOfRange(aad.size + SALT_LEN, header)
        val zipped = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt, iterations), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(data, header, data.size - header)
        } catch (e: GeneralSecurityException) {
            throw WrongPassphraseException()
        }
        return gunzipBounded(zipped)
    }

    private fun gunzipBounded(zipped: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        try {
            GZIPInputStream(ByteArrayInputStream(zipped)).use { gz ->
                while (true) {
                    val n = gz.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_PLAINTEXT_BYTES) throw IOException("Backup is too large")
                }
            }
        } catch (e: java.util.zip.ZipException) {
            throw WrongPassphraseException()
        }
        return out.toByteArray()
    }

    /** Test hook: produces a legacy v1 file so backward compatibility stays covered. */
    internal fun encryptLegacyV1(plain: ByteArray, passphrase: CharArray): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT_LEN).also(random::nextBytes)
        val iv = ByteArray(IV_LEN).also(random::nextBytes)
        val zipped = ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(plain) } }.toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt, ITERATIONS_V1), GCMParameterSpec(128, iv))
        cipher.updateAAD(MAGIC_V1)
        return MAGIC_V1 + salt + iv + cipher.doFinal(zipped)
    }
}
