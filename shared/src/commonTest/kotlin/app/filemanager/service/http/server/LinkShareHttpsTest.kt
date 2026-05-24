package app.filemanager.service.http.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkShareHttpsTest {
    @Test
    fun defaultHttpsPortUsesNextPort() {
        assertEquals(1205, defaultLinkShareHttpsPort(1204))
        assertEquals(65534, defaultLinkShareHttpsPort(65535))
        assertNull(defaultLinkShareHttpsPort(0))
    }

    @Test
    fun consentKeyIncludesEndpointAndFingerprint() {
        val key = buildLinkShareHttpsConsentKey(
            host = "Example.LOCAL",
            httpPort = 1204,
            httpsPort = 1205,
            tlsFingerprintSha256 = "aa:bb cc"
        )

        assertEquals("v1:example.local:1204:1205:AABBCC", key)
    }

    @Test
    fun httpsRequestOnHttpPortRedirectsToHttpsPort() {
        assertTrue(
            shouldRedirectHttpsRequestOnHttpPort(
                scheme = "https",
                requestPort = 1204,
                httpPort = 1204,
                httpsAvailable = true
            )
        )
        assertFalse(
            shouldRedirectHttpsRequestOnHttpPort(
                scheme = "http",
                requestPort = 1204,
                httpPort = 1204,
                httpsAvailable = true
            )
        )
        assertFalse(
            shouldRedirectHttpsRequestOnHttpPort(
                scheme = "https",
                requestPort = 1205,
                httpPort = 1204,
                httpsAvailable = true
            )
        )
        assertEquals(
            "https://127.0.0.1:1205/docs?download=1",
            buildHttpsPortRedirectLocation("https://127.0.0.1:1205", "/docs?download=1")
        )
    }
}
