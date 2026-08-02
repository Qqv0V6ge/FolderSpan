package com.folderspan.utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShareNetworkUtilsSecurityTest {
    @Test
    fun legacyHttpPasswordUrlMigratesToHttpsAndSecretField() {
        val parsed = assertNotNull(
            parseShareNetworkLink("http://192.0.2.10:12040/?pwd=s3cr%26t")
        )

        assertEquals("https://192.0.2.10:12040", parsed.baseUrl)
        assertEquals("s3cr&t", parsed.password)
        assertFalse(parsed.requiresUserReview)
    }

    @Test
    fun missingSchemeDefaultsToHttps() {
        val parsed = assertNotNull(parseShareNetworkLink("example.test:12040"))

        assertEquals("https://example.test:12040", parsed.baseUrl)
        assertEquals(null, parsed.password)
        assertFalse(parsed.requiresUserReview)
    }

    @Test
    fun duplicateCredentialAndUserInfoAreMarkedForReviewAndStripped() {
        val duplicate = assertNotNull(
            parseShareNetworkLink("https://example.test?pwd=one&pwd=two")
        )
        val userInfo = assertNotNull(
            parseShareNetworkLink("https://user:secret@example.test/path")
        )

        assertEquals("https://example.test", duplicate.baseUrl)
        assertEquals("one", duplicate.password)
        assertTrue(duplicate.requiresUserReview)
        assertEquals("https://example.test", userInfo.baseUrl)
        assertTrue(userInfo.requiresUserReview)
    }

    @Test
    fun webDavBaseUrlRejectsCleartextCredentialsEndpoint() {
        assertNull(parseWebDavBaseUrl("http://dav.example.test/files"))
        assertEquals(
            "https://dav.example.test/files",
            assertNotNull(parseWebDavBaseUrl("https://dav.example.test/files")).normalizedBaseUrl,
        )
    }
}
