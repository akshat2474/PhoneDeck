package com.phonedeck.app.data.transport

import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.X509TrustManager
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.TlsVersion

/**
 * Pure mutual challenge-response HMAC-SHA256 helpers matching Mac `AuthManager` byte-for-byte.
 */
object MutualAuthCrypto {
    private val secureRandom = SecureRandom()

    fun generateNonce(byteCount: Int = 32): String {
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun computeClientProof(
        secret: String,
        serverNonce: String,
        clientNonce: String,
        deviceId: String
    ): String = hmacSha256Hex(secret, "client|$serverNonce|$clientNonce|$deviceId")

    fun computeServerProof(
        secret: String,
        serverNonce: String,
        clientNonce: String,
        deviceId: String
    ): String = hmacSha256Hex(secret, "server|$serverNonce|$clientNonce|$deviceId")

    fun constantTimeEquals(a: String, b: String): Boolean {
        val ab = a.toByteArray(Charsets.UTF_8)
        val bb = b.toByteArray(Charsets.UTF_8)
        if (ab.size != bb.size) return false
        var diff = 0
        for (i in ab.indices) {
            diff = diff or (ab[i].toInt() xor bb[i].toInt())
        }
        return diff == 0
    }

    private fun hmacSha256Hex(secret: String, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

/**
 * Leaf-certificate SHA-256 pinning for PhoneDeck's local TLS 1.3 (`wss://`) connections.
 * - When `expectedFingerprintHex` is provided (from saved device or QR `fp=`), any mismatch fails closed.
 * - During first-time manual PIN pairing without QR `fp=`, records the observed leaf cert SHA-256 so it
 *   is permanently pinned to `SavedMacDevice` once authentication succeeds.
 */
object PinnedTlsConfig {
    fun sha256Fingerprint(cert: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyLeafFingerprint(
        observedHex: String,
        expectedFingerprintHex: String?
    ): Boolean {
        val expected = expectedFingerprintHex?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return true
        return MutualAuthCrypto.constantTimeEquals(observedHex.lowercase(), expected)
    }

    fun buildPinnedClient(
        baseClient: OkHttpClient,
        expectedFingerprintHex: String?,
        onObservedFingerprint: (String) -> Unit
    ): OkHttpClient {
        val expected = expectedFingerprintHex?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Server presented no TLS certificate")
                val observed = sha256Fingerprint(leaf)
                if (!verifyLeafFingerprint(observed, expected)) {
                    throw CertificateException("Mac TLS certificate mismatch (possible MITM)")
                }
                onObservedFingerprint(observed)
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), SecureRandom())
        }

        val hostnameVerifier = HostnameVerifier { _, session ->
            val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
                ?: return@HostnameVerifier false
            val observed = sha256Fingerprint(leaf)
            val ok = verifyLeafFingerprint(observed, expected)
            if (ok) onObservedFingerprint(observed)
            ok
        }

        val tlsSpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
            .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
            .build()

        return baseClient.newBuilder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier(hostnameVerifier)
            .connectionSpecs(listOf(tlsSpec))
            .build()
    }
}
