package com.example.myiulms

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class UpdatePolicyTest {
    private val now = 1_800_000_000_000L

    @Test fun `versions compare numerically and reject malformed or prerelease names`() {
        assertTrue(isVersionNewer("v1.10.0", "1.9.9"))
        assertFalse(isVersionNewer("v1.5", "1.5.0"))
        assertFalse(isVersionNewer("1.4.9", "1.5"))
        for (bad in listOf("", "v1.5-rc1", "1.x", "1..2", "99999999999999999999")) {
            assertNull(parseVersion(bad))
            assertThrows(IOException::class.java) { isVersionNewer(bad, "1.5.0") }
        }
    }

    @Test fun `later postpones only same release for 24 hours`() {
        assertTrue(isUpdatePostponed("v1.5.0", "1.5", now, now + UPDATE_POSTPONE_INTERVAL - 1))
        assertFalse(isUpdatePostponed("v1.5.1", "v1.5.0", now, now + 1000))
        assertFalse(isUpdatePostponed("v1.5.0", "v1.5.0", now, now + UPDATE_POSTPONE_INTERVAL))
        assertFalse(isUpdatePostponed("v1.5.0", "v1.5.0", now, now - 1))
    }

    @Test fun `automatic results are silent unless an eligible update exists`() {
        val latest = LatestAppRelease("1.6.0", "https://example.invalid")
        assertTrue(updateResultState(false, "1.5.0", latest, false) is UpdateCheckState.Available)
        assertNull(updateResultState(false, "1.5.0", latest, true))
        assertNull(updateResultState(false, "1.6.0", latest, false))
        assertTrue(updateResultState(true, "1.5.0", latest, true) is UpdateCheckState.Available)
        assertTrue(updateResultState(true, "1.6.0", latest, false) is UpdateCheckState.UpToDate)
    }

    @Test fun `success cooldown and failure retry are separate and handle clock shifts`() {
        assertTrue(updateCheckDue(now, 0, 0))
        assertFalse(updateCheckDue(now, now - 1, 0))
        assertTrue(updateCheckDue(now, now - UPDATE_SUCCESS_INTERVAL, 0))
        assertFalse(updateCheckDue(now, 0, now + UPDATE_RETRY_INITIAL))
        assertTrue(updateCheckDue(now, now + 1000, now + 9L * 24 * 60 * 60 * 1000))
        assertEquals(now + UPDATE_RETRY_INITIAL, updateRetryAt(now, 1, null))
        assertEquals(now + 2 * UPDATE_RETRY_INITIAL, updateRetryAt(now, 2, null))
        assertEquals(now + UPDATE_SUCCESS_INTERVAL, updateRetryAt(now, 30, null))
        assertEquals(now + UPDATE_SUCCESS_INTERVAL, updateRetryAt(now, 1, now + UPDATE_SUCCESS_INTERVAL))
    }

    @Test fun `legacy attempt migration keeps a short burst guard but never six hour cooldown`() {
        assertEquals(now + UPDATE_RETRY_INITIAL - 1000, legacyUpdateRetryAt(now - 1000, now))
        assertNull(legacyUpdateRetryAt(now - UPDATE_RETRY_INITIAL, now))
        assertNull(legacyUpdateRetryAt(now + 1, now))
        assertNull(legacyUpdateRetryAt(0, now))
    }

    @Test fun `rate limit recognizes 429 and evidence based 403 but not ordinary 403`() {
        assertNull(rateLimitRetryAt(403, "15", null, null, now))
        assertEquals(now + 3600000, rateLimitRetryAt(429, null, null, null, now))
        assertEquals(now + 120000, rateLimitRetryAt(403, "0", "120", null, now))
        assertEquals(now + 200000, rateLimitRetryAt(403, "0", null, ((now + 200000) / 1000).toString(), now))
    }

    @Test fun `release parsing validates URL version and only shows an unambiguous uploaded APK size`() {
        fun body(assets: String) = """{"tag_name":"v1.5.0","html_url":"https://github.com/Muhammmad-Ashhad-Ansari/MyIULMS/releases/tag/v1.5.0","body":null,"assets":$assets}"""
        val asset = """{"name":"MyIULMS-v1.5.0.apk","state":"uploaded","size":12000000}"""
        assertEquals(12_000_000L, parseRelease(body("[$asset]")).apkSizeBytes)
        assertEquals("", parseRelease(body("[$asset]")).notes)
        assertNull(parseRelease(body("[]")).apkSizeBytes)
        assertNull(parseRelease(body("[$asset,$asset]")).apkSizeBytes)
        assertNull(parseRelease(body("[${asset.replace("12000000", "0")}]")).apkSizeBytes)
        assertNull(parseRelease(body("[${asset.replace("uploaded", "new")}]")).apkSizeBytes)
        assertNull(parseRelease(body("[${asset.replace("12000000", "\"12000000\"")}]")).apkSizeBytes)
        assertNull(parseRelease(body("[${asset.replace("MyIULMS-v1.5.0.apk", "other.apk")}]")).apkSizeBytes)
        assertEquals("12.0 MB", formatApkSize(12_000_000))
        assertThrows(IOException::class.java) { parseRelease(body("[]").replace("github.com/", "example.com/")) }
    }
}
