package com.folderspan.service.webrtc

import com.folderspan.security.SecurityBoundaryException
import com.folderspan.service.webrtc.signaling.HttpWebRtcDiscoveryClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HttpWebRtcDiscoveryClientBudgetTest {
    @Test
    fun responseBudgetAcceptsExactLengthAndRejectsOneByteOver() = runBlocking {
        val exactClient = HttpWebRtcDiscoveryClient(
            client = HttpClient(
                MockEngine {
                    respond(
                        content = ByteReadChannel("{}"),
                        status = HttpStatusCode.OK,
                        headers = headersOf(),
                    )
                },
            ),
            maxResponseBytes = 2L,
        )

        val accepted = exactClient.discoverHost("https://example.test")

        assertTrue(accepted.isSuccess)
        assertEquals(null, accepted.getOrNull())

        val oversizedClient = HttpWebRtcDiscoveryClient(
            client = HttpClient(
                MockEngine {
                    respond(
                        content = ByteReadChannel("[0]"),
                        status = HttpStatusCode.OK,
                        headers = headersOf(),
                    )
                },
            ),
            maxResponseBytes = 2L,
        )

        val rejected = oversizedClient.discoverHost("https://example.test")

        assertTrue(rejected.isFailure)
        assertIs<SecurityBoundaryException>(rejected.exceptionOrNull())
        Unit
    }
}
