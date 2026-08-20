package com.folderspan.routes

import com.folderspan.service.data.DISCOVERY_PING_HEADER
import com.folderspan.service.http.FILE_SHARE_ACCESS_KEY_HEADER
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RawHttpDeviceApiCorsTest {
    @Test
    fun preflightEchoesPrivateOriginAndPrivateNetworkWhenRequested() = runBlocking {
        val origin = "http://192.168.1.20:8080"
        val response = RawHttpApiDispatcher().dispatch(
            deviceApiPreflightRequest(origin = origin, privateNetwork = true),
        )

        assertEquals(204, response.statusCode)
        assertEquals(origin, response.headers["Access-Control-Allow-Origin"])
        assertEquals("true", response.headers["Access-Control-Allow-Private-Network"])
        assertContains(response.headers.getValue("Vary"), "Origin")
        assertContains(response.headers.getValue("Access-Control-Allow-Headers"), FILE_SHARE_ACCESS_KEY_HEADER)
        assertContains(response.headers.getValue("Access-Control-Allow-Headers"), DISCOVERY_PING_HEADER)
    }

    @Test
    fun preflightAllowsLocalhostWithoutWildcard() = runBlocking {
        val origin = "http://localhost:8080"
        val response = RawHttpApiDispatcher().dispatch(
            deviceApiPreflightRequest(origin = origin, privateNetwork = true),
        )

        assertEquals(204, response.statusCode)
        assertEquals(origin, response.headers["Access-Control-Allow-Origin"])
        assertEquals("true", response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun preflightRejectsPublicOrigin() = runBlocking {
        val response = RawHttpApiDispatcher().dispatch(
            deviceApiPreflightRequest(origin = "https://example.com", privateNetwork = true),
        )

        assertEquals(403, response.statusCode)
        assertNull(response.headers["Access-Control-Allow-Origin"])
        assertNull(response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun nativeRequestWithoutOriginHasNoAllowOrigin() = runBlocking {
        val response = RawHttpApiDispatcher().dispatch(
            RawHttpRequest(method = "POST", path = "/unknown"),
        )

        assertEquals(404, response.statusCode)
        assertNull(response.headers["Access-Control-Allow-Origin"])
        assertNull(response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun privateOriginEchoedOnDeviceApiErrorResponse() = runBlocking {
        val origin = "https://10.0.0.122:8080"
        val response = RawHttpApiDispatcher().dispatch(
            RawHttpRequest(
                method = "POST",
                path = "/unknown",
                headers = mapOf("origin" to origin),
            ),
        )

        assertEquals(404, response.statusCode)
        assertEquals(origin, response.headers["Access-Control-Allow-Origin"])
        assertNull(response.headers["Access-Control-Allow-Private-Network"])
    }

    @Test
    fun publicOriginCannotCallDeviceApi() = runBlocking {
        val response = RawHttpApiDispatcher().dispatch(
            RawHttpRequest(
                method = "POST",
                path = "/ping",
                headers = mapOf(
                    "origin" to "https://example.com",
                    "access-control-request-private-network" to "true",
                ),
            ),
        )

        assertEquals(403, response.statusCode)
        assertNull(response.headers["Access-Control-Allow-Origin"])
        assertNull(response.headers["Access-Control-Allow-Private-Network"])
    }

    private fun deviceApiPreflightRequest(
        origin: String,
        path: String = "/ping",
        privateNetwork: Boolean = false,
    ): RawHttpRequest {
        return RawHttpRequest(
            method = "OPTIONS",
            path = path,
            headers = buildMap {
                put("origin", origin)
                put("access-control-request-method", "POST")
                put("access-control-request-headers", "content-type, $DISCOVERY_PING_HEADER")
                if (privateNetwork) {
                    put("access-control-request-private-network", "true")
                }
            },
        )
    }
}
