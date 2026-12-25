package com.phonedeck.app

import com.phonedeck.app.data.transport.MutualAuthCrypto
import com.phonedeck.app.data.transport.PairingUriParser
import com.phonedeck.app.data.transport.PinnedTlsConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityHardeningTest {
    @Test
    fun mutualAuthProofsAreDeterministicAndDomainSeparated() {
        val secret = "pd_0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val sNonce = "aaaa".repeat(16)
        val cNonce = "bbbb".repeat(16)

        val client1 = MutualAuthCrypto.computeClientProof(secret, sNonce, cNonce, "pixel-1")
        val client2 = MutualAuthCrypto.computeClientProof(secret, sNonce, cNonce, "pixel-1")
        val server = MutualAuthCrypto.computeServerProof(secret, sNonce, cNonce, "pixel-1")
        val differentNonce = MutualAuthCrypto.computeClientProof(secret, "cccc".repeat(16), cNonce, "pixel-1")

        assertEquals(64, client1.length)
        assertEquals(client1, client2)
        assertNotEquals(client1, server)
        assertNotEquals(client1, differentNonce)
        assertTrue(MutualAuthCrypto.constantTimeEquals(client1, client2))
        assertFalse(MutualAuthCrypto.constantTimeEquals(client1, server))
    }

    @Test
    fun pinnedTlsRejectsMismatchedFingerprintAndAllowsExactMatch() {
        val expected = "a1b2c3d4".repeat(8)
        val wrong = "f1e2d3c4".repeat(8)

        assertTrue(PinnedTlsConfig.verifyLeafFingerprint(expected, expected))
        assertTrue(PinnedTlsConfig.verifyLeafFingerprint(expected.uppercase(), expected))
        assertFalse(PinnedTlsConfig.verifyLeafFingerprint(wrong, expected))
        assertTrue(PinnedTlsConfig.verifyLeafFingerprint(expected, null))
    }

    @Test
    fun pairingUriParserExtractsValidSha256FingerprintAndDropsMalformed() {
        val fp = "0123456789abcdef".repeat(4)
        val parsed = PairingUriParser.parse("phonedeck://192.168.1.12:7742?pin=482910&fp=$fp")
        assertNotNull(parsed)
        assertEquals("192.168.1.12", parsed?.host)
        assertEquals(7742, parsed?.port)
        assertEquals("482910", parsed?.pin)
        assertEquals(fp, parsed?.certFingerprint)

        val badFp = PairingUriParser.parse("phonedeck://192.168.1.12:7742?pin=482910&fp=not-a-hash")
        assertNotNull(badFp)
        assertNull(badFp?.certFingerprint)
    }
}
