package com.avi.mikud.domain.security

import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based encryption for backup files: PBKDF2-SHA256 (200k) -> AES-256-GCM.
 * File layout: magic "MKD1" | salt(16) | iv(12) | ciphertext+tag.
 */
object BackupCrypto {
    private val MAGIC = "MKD1".toByteArray()

    fun encrypt(plain: ByteArray, password: String): ByteArray {
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val iv = ByteArray(12).also(rnd::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        val ct = c.doFinal(plain)
        return ByteBuffer.allocate(4 + 16 + 12 + ct.size).put(MAGIC).put(salt).put(iv).put(ct).array()
    }

    /** Throws on a wrong password or a corrupted file. */
    fun decrypt(data: ByteArray, password: String): ByteArray {
        require(data.size > 32 && data.copyOfRange(0, 4).contentEquals(MAGIC)) { "Not a Mikud backup" }
        val salt = data.copyOfRange(4, 20)
        val iv = data.copyOfRange(20, 32)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
        return c.doFinal(data, 32, data.size - 32)
    }

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, 200_000, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }
}
