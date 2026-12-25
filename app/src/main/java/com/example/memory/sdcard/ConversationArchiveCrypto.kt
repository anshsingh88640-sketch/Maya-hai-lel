package com.example.memory.sdcard

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware/OS-backed AES-256-GCM Encryption & SHA-256 Integrity Utility
 * for Maya's SD Card Permanent Conversation Memory Module.
 *
 * Security invariants:
 * - Zero hardcoded encryption keys.
 * - Uses AndroidKeyStore key `maya_sdcard_memory_aes_v1` (non-exportable).
 * - Prepends a fresh random 12-byte GCM IV to every encrypted payload.
 */
object ConversationArchiveCrypto {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "maya_sdcard_memory_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_BITS = 128

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    fun encryptBytes(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        return ByteArray(1 + iv.size + ct.size).also { out ->
            out[0] = iv.size.toByte()
            System.arraycopy(iv, 0, out, 1, iv.size)
            System.arraycopy(ct, 0, out, 1 + iv.size, ct.size)
        }
    }

    fun decryptBytes(envelope: ByteArray): ByteArray {
        require(envelope.size > GCM_IV_LENGTH + 1) { "Encrypted archive envelope is truncated." }
        val ivLen = envelope[0].toInt() and 0xFF
        require(ivLen in 12..16 && envelope.size > 1 + ivLen) { "Invalid GCM IV length." }
        val iv = envelope.copyOfRange(1, 1 + ivLen)
        val ct = envelope.copyOfRange(1 + ivLen, envelope.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ct)
    }

    fun encryptTextToBase64(plainText: String): String =
        Base64.getEncoder().encodeToString(encryptBytes(plainText.toByteArray(Charsets.UTF_8)))

    fun decryptTextFromBase64(b64: String): String =
        String(decryptBytes(Base64.getDecoder().decode(b64.trim())), Charsets.UTF_8)

    fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))
}
