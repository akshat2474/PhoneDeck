package com.phonedeck.app.data.transport

import java.net.URI

data class PairingTarget(
    val host: String,
    val port: Int,
    val pin: String?,
    val certFingerprint: String? = null
)

/**
 * Pure parser for PhoneDeck QR / deep-link URIs (`phonedeck://host:port?pin=XXXXXX&fp=<sha256>`).
 */
object PairingUriParser {
    fun parse(raw: String?): PairingTarget? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("phonedeck", ignoreCase = true)) return null
        val host = uri.host?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val port = if (uri.port in 1..65535) uri.port else TokenStore.DEFAULT_PORT
        val pin = extractQueryParam(uri.rawQuery, "pin")
            ?.filter(Char::isDigit)
            ?.takeIf { it.length == 6 }
        val fp = extractQueryParam(uri.rawQuery, "fp")
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
        return PairingTarget(host = host, port = port, pin = pin, certFingerprint = fp)
    }

    private fun extractQueryParam(rawQuery: String?, name: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        return rawQuery.split("&")
            .map { it.split("=", limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == name }
            ?.get(1)
    }
}
