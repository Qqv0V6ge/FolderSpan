package com.folderspan.utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ShareNetworkUtilsSecurityTest {
    @Test
    fun oldHttpAndCredentialUrlFormatsAreRejected() {
        assertNull(parseShareNetworkLink("http://192.0.2.10:12040/?pwd=s3cr%26t"))
        assertNull(parseShareNetworkLink("https://192.0.2.10:12040/?pwd=s3cr%26t"))
        assertNull(parseShareNetworkLink("https://user:secret@example.test"))
    }

    @Test
    fun currentHttpsAddressUsesExplicitOrDefaultPort() {
        val parsed = assertNotNull(parseShareNetworkLink("https://example.test", 12040))

        assertEquals("https://example.test:12040", parsed.baseUrl)
    }

    @Test
    fun missingSchemeAndNonRootPathAreRejected() {
        assertNull(parseShareNetworkLink("example.test:12040"))
        assertNull(parseShareNetworkLink("https://example.test/share"))
    }

    @Test
    fun malformedAuthoritiesAndPortsAreRejected() {
        assertNull(parseShareNetworkLink("https://example.test:invalid", 12040))
        assertNull(parseShareNetworkLink("https://example.test:0"))
        assertNull(parseShareNetworkLink("https://example.test:65536"))
        assertNull(parseShareNetworkLink("https://[::1"))
        assertNull(parseShareNetworkLink("https://::1"))
        assertNull(parseShareNetworkLink("https://example.test", 0))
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
