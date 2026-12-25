package com.phonedeck.app

import com.phonedeck.app.data.update.ReleaseUpdateParser
import com.phonedeck.app.data.update.SemVer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateParserTest {
    @Test
    fun semVerParsesAndComparesCorrectly() {
        assertEquals(SemVer(1, 0, 0), SemVer.parse("v1.0.0"))
        assertEquals(SemVer(1, 2, 0), SemVer.parse("1.2"))
        assertNull(SemVer.parse("invalid"))
        assertTrue(SemVer(1, 0, 0) < SemVer(1, 0, 1))
        assertTrue(SemVer(1, 0, 9) < SemVer(1, 0, 10))
        assertTrue(SemVer(1, 9, 9) < SemVer(2, 0, 0))
    }

    @Test
    fun parsesNewerAndroidReleaseAndSkipsUpToDate() {
        val payload = """
            {
              "tag_name": "v1.1.0",
              "html_url": "https://github.com/akshat2474/PhoneDeck/releases/tag/v1.1.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "PhoneDeck-1.1.0-android.apk",
                  "size": 3400000,
                  "browser_download_url": "https://github.com/akshat2474/PhoneDeck/releases/download/v1.1.0/PhoneDeck-1.1.0-android.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 192,
                  "browser_download_url": "https://github.com/akshat2474/PhoneDeck/releases/download/v1.1.0/SHA256SUMS.txt"
                }
              ]
            }
        """.trimIndent()

        val found = ReleaseUpdateParser.parseLatest(payload, SemVer(1, 0, 0))
        assertNotNull(found)
        assertEquals(SemVer(1, 1, 0), found?.version)
        assertEquals("PhoneDeck-1.1.0-android.apk", found?.apkName)
        assertNotNull(found?.checksumsUrl)

        assertNull(ReleaseUpdateParser.parseLatest(payload, SemVer(1, 1, 0)))
        assertNull(ReleaseUpdateParser.parseLatest(payload, SemVer(1, 2, 0)))
    }

    @Test
    fun verifiesSha256AndRejectsTampering() {
        val file = File.createTempFile("phonedeck-apk-", ".apk")
        try {
            file.writeText("phonedeck-apk-bytes")
            val digest = ReleaseUpdateParser.sha256Hex(file)
            val validSums = "$digest  PhoneDeck-1.1.0-android.apk\n"
            assertTrue(ReleaseUpdateParser.verifyDigest(file, "PhoneDeck-1.1.0-android.apk", validSums))

            val badSums = "${"0".repeat(64)}  PhoneDeck-1.1.0-android.apk\n"
            assertFalse(ReleaseUpdateParser.verifyDigest(file, "PhoneDeck-1.1.0-android.apk", badSums))
        } finally {
            file.delete()
        }
    }
}
