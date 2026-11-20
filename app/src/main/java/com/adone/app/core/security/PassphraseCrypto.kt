package com.adone.app.core.security

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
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
 * File layout: MAGIC(6) | salt(16) | iv(12) | AES-256-GCM(gzip(plaintext)); the header is bound as AAD.
 */
object PassphraseCrypto {
    private val MAGIC = "ADONE1".toByteArray(Charsets.US_ASCII)
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val ITERATIONS = 210_000
    const val MIN_PASSPHRASE_LENGTH = 8

    private fun deriveKey(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    fun encrypt(plain: ByteArray, passphrase: CharArray): ByteArray {
        require(passphrase.size >= MIN_PASSPHRASE_LENGTH) { "Passphrase must be at least $MIN_PASSPHRASE_LENGTH characters" }
        val random = SecureRandom()
        val salt = ByteArray(SALT_LEN).also(random::nextBytes)
        val iv = ByteArray(IV_LEN).also(random::nextBytes)
        val zipped = ByteArrayOutputStream().also { bos -> GZIPOutputStream(bos).use { it.write(plain) } }.toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
        cipher.updateAAD(MAGIC)
        return MAGIC + salt + iv + cipher.doFinal(zipped)
    }

    fun decrypt(data: ByteArray, passphrase: CharArray): ByteArray {
        val header = MAGIC.size + SALT_LEN + IV_LEN
        if (data.size < header + 16 || !data.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw NotAnAdOneFileException()
        val salt = data.copyOfRange(MAGIC.size, MAGIC.size + SALT_LEN)
        val iv = data.copyOfRange(MAGIC.size + SALT_LEN, header)
        val zipped = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, iv))
            cipher.updateAAD(MAGIC)
            cipher.doFinal(data, header, data.size - header)
        } catch (e: GeneralSecurityException) {
            throw WrongPassphraseException()
        }
        return GZIPInputStream(ByteArrayInputStream(zipped)).use { it.readBytes() }
    }
}
