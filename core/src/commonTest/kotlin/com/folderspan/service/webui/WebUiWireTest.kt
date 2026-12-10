package com.folderspan.service.webui

import com.folderspan.ui.state.file.DownloadConflictMode

import kotlin.test.*
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class WebUiWireTest {
    @Test
    fun binaryBodyRoundTripsWithoutJsonExpansion() {
        val body = ByteArray(WEB_UI_WIRE_BODY_LIMIT) { (it % 251).toByte() }
        val header = WebUiWireHeader("request", 91, "POST", "$WEB_UI_PLATFORM_PATH/devices/transport?handle=x&operation=control")
        val encoded = WebUiWire.encode(WebUiWirePacket(header, body))
        val result = WebUiWire.decode(encoded)
        assertEquals(header, result.header)
        assertContentEquals(body, result.body)
        assertTrue(encoded.size < body.size + 1024)
    }

    @Test
    fun malformedAndOversizedMessagesAreRejectedBeforeDispatch() {
        assertFailsWith<IllegalArgumentException> { WebUiWire.decode(byteArrayOf(0, 0, 0, 1)) }
        assertFailsWith<IllegalArgumentException> { WebUiWire.decode(byteArrayOf(-1, -1, -1, -1, 0)) }
        assertFailsWith<IllegalArgumentException> { WebUiWire.encode(WebUiWirePacket(WebUiWireHeader("reply"), ByteArray(WEB_UI_WIRE_BODY_LIMIT + 1))) }
        assertFailsWith<IllegalArgumentException> { WebUiWire.encode(WebUiWirePacket(WebUiWireHeader("request", path = "x".repeat(WEB_UI_WIRE_HEADER_LIMIT)))) }
    }

    @Test
    fun downloadCapabilityIsOptionalInManagementV1() {
        val oldHost = """{"separator":"/","home":"/","cache":"/cache","app":"/app","roots":[]}"""
        val newHost = oldHost.dropLast(1) + ""","downloadManager":{"version":1,"destinations":["local","network"]}}"""
        assertNull(WebUiPlatformClient.json.decodeFromString<WebUiHostInfo>(oldHost).downloadManager)
        assertEquals(
            WebUiDownloadCapability(version = 1, destinations = listOf("local", "network")),
            WebUiPlatformClient.json.decodeFromString<WebUiHostInfo>(newHost).downloadManager,
        )
        val relayHost = oldHost.dropLast(1) + ""","downloadManager":{"version":1,"destinations":["device"],"deviceRelay":true}}"""
        assertEquals(
            WebUiDownloadCapability(version = 1, destinations = listOf("device"), deviceRelay = true),
            WebUiPlatformClient.json.decodeFromString<WebUiHostInfo>(relayHost).downloadManager,
        )
        val optionsHost = newHost.replace("\"version\":1", "\"version\":1,\"requestOptions\":true")
        assertTrue(WebUiPlatformClient.json.decodeFromString<WebUiHostInfo>(optionsHost).downloadManager!!.requestOptions)
        val cloudHost = newHost.replace("\"version\":1", "\"version\":1,\"cloudDestinations\":true")
        assertTrue(WebUiPlatformClient.json.decodeFromString<WebUiHostInfo>(cloudHost).downloadManager!!.cloudDestinations)
    }

    @Test
    fun downloadAdmissionUsesTheRustWireSchema() {
        val input = WebUiDownloadAdmission(
            "request-id", WebUiDownloadTarget(WebUiDownloadEndpoint("local"), "/downloads", "archive.zip"),
            WebUiDownloadSource("https://example.com/download?token=secret", cookie = "secret-cookie"), false,
        )
        val json = WebUiPlatformClient.json
        val encoded = json.parseToJsonElement(json.encodeToString(WebUiDownloadAdmission.serializer(), input)).jsonObject
        assertEquals(setOf("requestId", "target", "source", "startImmediately"), encoded.keys)
        assertTrue(encoded.getValue("source").jsonObject.keys.none { it in setOf("connections", "headers") })
        val advanced = WebUiDownloadSource("https://example.com/download", connections = 8, headers = mapOf("X-Token" to "secret"))
        val advancedWire = json.parseToJsonElement(json.encodeToString(WebUiDownloadSource.serializer(), advanced)).jsonObject
        assertEquals("8", advancedWire.getValue("connections").jsonPrimitive.content)
        assertEquals("secret", advancedWire.getValue("headers").jsonObject.getValue("X-Token").jsonPrimitive.content)
        assertFalse(advanced.toString().contains("secret"))
        val overwriting = input.copy(conflictMode = DownloadConflictMode.Overwrite)
        val policy = json.parseToJsonElement(json.encodeToString(WebUiDownloadAdmission.serializer(), overwriting)).jsonObject
        assertEquals("overwrite", policy.getValue("conflictMode").jsonPrimitive.content)
        assertEquals(
            """{"keepBoth":false,"overwrite":true}""",
            json.encodeToString(WebUiDownloadDestinationRequest.serializer(), WebUiDownloadDestinationRequest(false, overwrite = true)),
        )
        val target = encoded.getValue("target").jsonObject
        assertEquals(setOf("endpoint", "directory", "file_name"), target.keys)
        assertEquals(setOf("kind"), target.getValue("endpoint").jsonObject.keys)
        assertFalse(input.toString().contains("secret"))
        val remote = input.copy(
            target = input.target.copy(endpoint = WebUiDownloadEndpoint("network", "network-identity")),
            destinationHandle = "runtime-session-handle",
        )
        val encodedRemote =
            json.parseToJsonElement(json.encodeToString(WebUiDownloadAdmission.serializer(), remote)).jsonObject
        assertEquals("runtime-session-handle", encodedRemote.getValue("destinationHandle").jsonPrimitive.content)
        val cloudEndpoint = remote.target.endpoint.copy(directoryId = "cloud-folder-id")
        assertEquals(cloudEndpoint, json.decodeFromString<WebUiDownloadEndpoint>(json.encodeToString(WebUiDownloadEndpoint.serializer(), cloudEndpoint)))
        assertEquals(
            "network-identity",
            encodedRemote.getValue("target").jsonObject.getValue("endpoint").jsonObject.getValue("id").jsonPrimitive.content,
        )
        val resume = json.encodeToString(
            WebUiDownloadDestinationRequest.serializer(),
            WebUiDownloadDestinationRequest(keepBoth = false, destinationHandle = "new-session-handle"),
        )
        assertEquals("""{"keepBoth":false,"destinationHandle":"new-session-handle"}""", resume)
        val page = json.decodeFromString<WebUiDownloadPage>(
            """{"tasks":[{"id":"0123456789abcdef0123456789abcdef",
                "target":{"endpoint":{"kind":"local"},"directory":"/downloads","file_name":"archive.zip"},
                "progress":{"state":"needs_destination","size":12},"confirmedBytes":12,"totalBytes":12,
                "destinationIssue":"name_conflict","confirmedSegments":2}],"nextAfter":null}""",
        )
        assertNull(page.nextAfter)
        assertEquals("needs_destination", page.tasks.single().progress.state)
        assertEquals("name_conflict", page.tasks.single().destinationIssue)
        assertEquals(12L, page.tasks.single().confirmedBytes)
    }

    @Test
    fun bodyRoutesStayOutsideManagementConnection() {
        assertFalse(isWebUiCommandRoute("PUT", "$WEB_UI_PLATFORM_PATH/files/content?path=x"))
        assertFalse(isWebUiCommandRoute("POST", "$WEB_UI_PLATFORM_PATH/files/append?path=x"))
        assertFalse(isWebUiCommandRoute("GET", "$WEB_UI_PLATFORM_PATH/http/download?handle=x"))
        assertFalse(isWebUiCommandRoute("GET", "$WEB_UI_PLATFORM_PATH/networks/downloads?handle=x"))
        assertFalse(isWebUiCommandRoute("GET", "$WEB_UI_PLATFORM_PATH/../login"))
        assertFalse(isWebUiCommandRoute("GET", "https://foreign.example/api/web-ui/platform/files"))
        assertTrue(isWebUiCommandRoute("POST", "$WEB_UI_PLATFORM_PATH/files/create"))
        assertTrue(isWebUiCommandRoute("POST", "$WEB_UI_PLATFORM_PATH/compression"))
        val relay = "$WEB_UI_PLATFORM_PATH/devices/download-relay"
        assertTrue(isWebUiCommandRoute("POST", relay))
        assertTrue(isWebUiCommandRoute("GET", "$relay?handle=relay&operation=read"))
        assertTrue(isWebUiCommandRoute("PUT", "$relay?handle=relay&operation=write"))
        assertTrue(isWebUiCommandRoute("GET", "$relay?handle=relay&operation=bind"))
        assertTrue(isWebUiCommandRoute("DELETE", "$relay?handle=relay"))
    }
}
