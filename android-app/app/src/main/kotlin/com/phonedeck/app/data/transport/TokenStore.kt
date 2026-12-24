package com.phonedeck.app.data.transport

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores pairing metadata and encrypts the persistent HMAC token using Android Keystore AES-GCM.
 */
class TokenStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    val deviceId: String = prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString(KEY_DEVICE_ID, it).apply()
    }

    var lastHost: String
        get() = prefs.getString(KEY_HOST, USB_LOOPBACK_HOST) ?: USB_LOOPBACK_HOST
        set(value) {
            prefs.edit().putString(KEY_HOST, value).apply()
        }

    var lastPort: Int
        get() = prefs.getInt(KEY_PORT, DEFAULT_PORT)
        set(value) {
            prefs.edit().putInt(KEY_PORT, value).apply()
        }

    fun readToken(): String? {
        val encrypted = prefs.getString(KEY_TOKEN_ENC, null)
        if (!encrypted.isNullOrEmpty()) {
            return decrypt(encrypted)
        }
        // One-time transparent migration from legacy plaintext preference.
        val legacy = prefs.getString(KEY_TOKEN_LEGACY, null)
        if (!legacy.isNullOrEmpty()) {
            saveToken(legacy)
            prefs.edit().remove(KEY_TOKEN_LEGACY).apply()
            return legacy
        }
        return null
    }

    fun saveToken(token: String) {
        val cipherText = encrypt(token)
        if (cipherText != null) {
            prefs.edit()
                .putString(KEY_TOKEN_ENC, cipherText)
                .remove(KEY_TOKEN_LEGACY)
                .apply()
        } else {
            prefs.edit().putString(KEY_TOKEN_LEGACY, token).apply()
        }
    }

    fun saveConnection(host: String, port: Int, token: String) {
        lastHost = host
        lastPort = port
        saveToken(token)
    }

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey) ?: run {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            generator.init(spec)
            generator.generateKey()
        }
    }.getOrNull()

    private fun encrypt(plainText: String): String? = runCatching {
        val key = getOrCreateKey() ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrNull()

    private fun decrypt(encoded: String): String? = runCatching {
        val key = getOrCreateKey() ?: return null
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size < 2) return null
        val ivLen = combined[0].toInt() and 0xFF
        if (combined.size <= 1 + ivLen) return null
        val iv = combined.copyOfRange(1, 1 + ivLen)
        val payload = combined.copyOfRange(1 + ivLen, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        String(cipher.doFinal(payload), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        const val PREFS_NAME = "phonedeck_prefs"
        const val USB_LOOPBACK_HOST = "127.0.0.1"
        const val DEFAULT_PORT = 7742
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "phonedeck_hmac_token_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_HOST = "last_host"
        private const val KEY_PORT = "last_port"
        private const val KEY_TOKEN_ENC = "hmac_token_enc"
        private const val KEY_TOKEN_LEGACY = "hmac_token"
        private const val KEY_DEVICE_ID = "device_id"
    }
}
