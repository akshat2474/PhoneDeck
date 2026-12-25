package com.phonedeck.app.data.transport

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SavedMacDevice(
    val id: String,
    val hostName: String,
    val chipName: String = "Apple Silicon",
    val lanHost: String? = null,
    val port: Int = TokenStore.DEFAULT_PORT,
    val lastTransport: String = "USB",
    val lastConnectedAtMs: Long = 0L,
    val encryptedToken: String = "",
    val certFingerprint: String? = null,
    val thumbnailPath: String? = null,
    val thumbnailUpdatedAtMs: Long = 0L,
    val lastActiveApp: String? = null,
    val lastBatteryPct: Int? = null
)

data class ResolvedEndpoint(
    val host: String,
    val port: Int,
    val fromBonjour: Boolean
)

/**
 * Pure, testable helpers for saved Mac deduplication, recency sorting, and USB -> LAN resolution.
 */
object SavedDeviceRegistry {
    const val LEGACY_MIGRATED_ID = "__legacy_migrated__"

    fun normalizeId(hostName: String, fallbackHost: String): String {
        val trimmed = hostName.trim()
        val key = if (trimmed.isNotEmpty()) trimmed else fallbackHost.trim()
        return key.lowercase(Locale.ROOT)
    }

    fun sanitizeLanHost(candidate: String?): String? {
        val trimmed = candidate?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed == TokenStore.USB_LOOPBACK_HOST || trimmed.equals("localhost", ignoreCase = true)) {
            return null
        }
        return trimmed
    }

    fun upsert(existing: List<SavedMacDevice>, incoming: SavedMacDevice): List<SavedMacDevice> {
        val incomingLan = sanitizeLanHost(incoming.lanHost)
        val matched = existing.firstOrNull { item ->
            item.id == incoming.id ||
                item.id == LEGACY_MIGRATED_ID ||
                (incomingLan != null && sanitizeLanHost(item.lanHost) == incomingLan && item.hostName == item.lanHost)
        }
        val merged = incoming.copy(
            lanHost = incomingLan ?: sanitizeLanHost(matched?.lanHost),
            encryptedToken = incoming.encryptedToken.ifEmpty { matched?.encryptedToken.orEmpty() },
            certFingerprint = incoming.certFingerprint?.takeIf { it.isNotBlank() } ?: matched?.certFingerprint,
            thumbnailPath = incoming.thumbnailPath ?: matched?.thumbnailPath,
            thumbnailUpdatedAtMs = if (incoming.thumbnailUpdatedAtMs > 0L) {
                incoming.thumbnailUpdatedAtMs
            } else {
                matched?.thumbnailUpdatedAtMs ?: 0L
            },
            lastActiveApp = incoming.lastActiveApp ?: matched?.lastActiveApp,
            lastBatteryPct = incoming.lastBatteryPct ?: matched?.lastBatteryPct
        )
        val retained = existing.filterNot { item ->
            item.id == incoming.id ||
                item.id == LEGACY_MIGRATED_ID ||
                (matched != null && item.id == matched.id)
        }
        return (listOf(merged) + retained).sortedByDescending { it.lastConnectedAtMs }
    }

    fun resolveLanCandidate(
        device: SavedMacDevice,
        discovered: List<DiscoveredMac>
    ): ResolvedEndpoint? {
        val liveByName = discovered.firstOrNull { mac ->
            mac.name.equals(device.hostName, ignoreCase = true)
        }
        if (liveByName != null) {
            return ResolvedEndpoint(host = liveByName.host, port = liveByName.port, fromBonjour = true)
        }

        val savedLan = sanitizeLanHost(device.lanHost)
        val liveByHost = if (savedLan != null) {
            discovered.firstOrNull { it.host == savedLan }
        } else {
            null
        }
        if (liveByHost != null) {
            return ResolvedEndpoint(host = liveByHost.host, port = liveByHost.port, fromBonjour = true)
        }

        if (savedLan != null) {
            return ResolvedEndpoint(host = savedLan, port = device.port, fromBonjour = false)
        }

        if (device.id == LEGACY_MIGRATED_ID && discovered.size == 1) {
            val only = discovered.first()
            return ResolvedEndpoint(host = only.host, port = only.port, fromBonjour = true)
        }
        return null
    }

    fun isLiveOnLan(device: SavedMacDevice, discovered: List<DiscoveredMac>): Boolean {
        val savedLan = sanitizeLanHost(device.lanHost)
        return discovered.any { mac ->
            mac.name.equals(device.hostName, ignoreCase = true) ||
                (savedLan != null && mac.host == savedLan)
        }
    }

    fun nearbyUnsaved(
        saved: List<SavedMacDevice>,
        discovered: List<DiscoveredMac>
    ): List<DiscoveredMac> = discovered.filter { mac ->
        saved.none { existing ->
            existing.hostName.equals(mac.name, ignoreCase = true) ||
                sanitizeLanHost(existing.lanHost) == mac.host
        }
    }
}

/**
 * Stores pairing metadata, a deduplicated multi-Mac saved device list, and encrypts
 * each Mac's persistent HMAC token using Android Keystore AES-GCM.
 */
class TokenStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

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

    fun listSavedDevices(): List<SavedMacDevice> {
        val raw = prefs.getString(KEY_SAVED_DEVICES, null)
        if (!raw.isNullOrBlank()) {
            val decoded = runCatching { json.decodeFromString<List<SavedMacDevice>>(raw) }.getOrNull()
            if (decoded != null) {
                return decoded.sortedByDescending { it.lastConnectedAtMs }
            }
        }
        return migrateLegacyDeviceIfPresent()
    }

    fun upsertSavedDevice(
        hostName: String,
        chipName: String,
        lanHost: String?,
        port: Int,
        lastTransport: String,
        token: String,
        certFingerprint: String? = null,
        connectedAtMs: Long = System.currentTimeMillis()
    ): List<SavedMacDevice> {
        val id = SavedDeviceRegistry.normalizeId(hostName, lanHost ?: lastHost)
        val encrypted = if (token.isNotEmpty()) (encrypt(token) ?: "") else ""
        val incoming = SavedMacDevice(
            id = id,
            hostName = hostName.trim().ifEmpty { lanHost ?: "Mac" },
            chipName = chipName.trim().ifEmpty { "Apple Silicon" },
            lanHost = SavedDeviceRegistry.sanitizeLanHost(lanHost),
            port = port,
            lastTransport = lastTransport,
            lastConnectedAtMs = connectedAtMs,
            encryptedToken = encrypted,
            certFingerprint = certFingerprint?.takeIf { it.isNotBlank() }
        )
        val updated = SavedDeviceRegistry.upsert(listSavedDevices(), incoming)
        persistSavedDevices(updated)
        return updated
    }

    fun removeSavedDevice(deviceId: String): List<SavedMacDevice> {
        val current = listSavedDevices()
        current.firstOrNull { it.id == deviceId }?.thumbnailPath?.let { path ->
            runCatching { File(path).delete() }
        }
        val updated = current.filterNot { it.id == deviceId }
        persistSavedDevices(updated)
        return updated
    }

    fun saveHostThumbnail(hostName: String, jpegBase64: String, capturedAtMs: Long): List<SavedMacDevice> {
        val bytes = runCatching { Base64.decode(jpegBase64, Base64.DEFAULT) }.getOrNull() ?: return listSavedDevices()
        if (bytes.isEmpty()) return listSavedDevices()
        val id = SavedDeviceRegistry.normalizeId(hostName, lastHost)
        val previewDir = File(appContext.filesDir, "host_previews").apply { mkdirs() }
        val safeName = id.replace(Regex("[^a-z0-9_-]"), "_").ifBlank { "mac" }
        val file = File(previewDir, "$safeName.jpg")
        val wrote = runCatching { file.writeBytes(bytes) }.isSuccess
        if (!wrote) return listSavedDevices()

        val updated = listSavedDevices().map { dev ->
            if (dev.id == id || dev.hostName.equals(hostName, ignoreCase = true)) {
                dev.copy(thumbnailPath = file.absolutePath, thumbnailUpdatedAtMs = capturedAtMs)
            } else {
                dev
            }
        }
        persistSavedDevices(updated)
        return updated
    }

    fun updateLastActiveApp(hostName: String, appName: String): List<SavedMacDevice> {
        val clean = appName.trim()
        if (clean.isEmpty() || clean == "Not Connected") return listSavedDevices()
        val id = SavedDeviceRegistry.normalizeId(hostName, lastHost)
        val updated = listSavedDevices().map { dev ->
            if (dev.id == id || dev.hostName.equals(hostName, ignoreCase = true)) {
                dev.copy(lastActiveApp = clean)
            } else {
                dev
            }
        }
        persistSavedDevices(updated)
        return updated
    }

    fun updateLastBatteryPct(hostName: String, batteryPct: Int): List<SavedMacDevice> {
        val clamped = batteryPct.coerceIn(0, 100)
        val id = SavedDeviceRegistry.normalizeId(hostName, lastHost)
        val current = listSavedDevices()
        val existing = current.firstOrNull { it.id == id || it.hostName.equals(hostName, ignoreCase = true) }
        if (existing == null || existing.lastBatteryPct == clamped) return current
        val updated = current.map { dev ->
            if (dev.id == existing.id) dev.copy(lastBatteryPct = clamped) else dev
        }
        persistSavedDevices(updated)
        return updated
    }

    fun readTokenForDevice(device: SavedMacDevice): String? {
        if (device.encryptedToken.isNotBlank()) {
            decrypt(device.encryptedToken)?.let { return it }
        }
        return readToken()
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

    private fun migrateLegacyDeviceIfPresent(): List<SavedMacDevice> {
        val legacyToken = readToken() ?: return emptyList()
        val encrypted = prefs.getString(KEY_TOKEN_ENC, null) ?: encrypt(legacyToken) ?: ""
        val lan = SavedDeviceRegistry.sanitizeLanHost(lastHost)
        val migrated = SavedMacDevice(
            id = SavedDeviceRegistry.LEGACY_MIGRATED_ID,
            hostName = lan ?: "Paired Mac",
            chipName = "Apple Silicon",
            lanHost = lan,
            port = lastPort,
            lastTransport = if (lan == null) "USB" else "LAN",
            lastConnectedAtMs = System.currentTimeMillis(),
            encryptedToken = encrypted
        )
        val list = listOf(migrated)
        persistSavedDevices(list)
        return list
    }

    private fun persistSavedDevices(devices: List<SavedMacDevice>) {
        val encoded = runCatching { json.encodeToString(devices) }.getOrNull() ?: return
        prefs.edit().putString(KEY_SAVED_DEVICES, encoded).apply()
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
        private const val KEY_SAVED_DEVICES = "saved_devices_v1"
    }
}
