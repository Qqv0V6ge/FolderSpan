package com.folderspan.di

import com.folderspan.plugin.PluginApiException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PluginSystemServiceHostBridgeTest {
    @Test
    fun onlySupportedDestinationsCanReachAnAvailableHost() = runTest {
        val opened = mutableListOf<String>()
        val bridge = PluginSystemServiceHostBridge(openTarget = { target ->
            opened += target
            target != "tasks"
        })
        suspend fun open(target: String) = bridge.call("org.example", "system.open", buildJsonObject {
            put("target", target)
        }).jsonObject.getValue("status").jsonPrimitive.content

        assertEquals("handedOff", open("settings"))
        assertEquals("handedOff", open("plugins"))
        assertEquals("unsupported", open("tasks"))
        assertEquals("unsupported", open("file:///private"))
        assertEquals(listOf("settings", "plugins", "tasks"), opened)
    }

    @Test
    fun progressFallsBackToExplicitUnsupportedWhenNotifierIsUnavailable() = runTest {
        val result = PluginSystemServiceHostBridge().call("org.example", "ui.progress", buildJsonObject {
            put("id", "job")
            put("title", "Job")
            put("body", "Working")
        })
        assertEquals("unsupported", result.jsonObject.getValue("status").jsonPrimitive.content)
    }

    @Test
    fun unimplementedPlatformServicesFailClosed() = runTest {
        val result = PluginSystemServiceHostBridge().call(
            "org.example",
            "media.scan",
            buildJsonObject { put("formats", "qr") },
        )
        assertEquals("unsupported", result.jsonObject.getValue("status").jsonPrimitive.content)
    }

    @Test
    fun navigationCloseIsBoundToTheCallingPluginAndPage() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val bridge = PluginSystemServiceHostBridge(closePluginPage = { plugin, page ->
            calls += plugin to page
            plugin == "org.example" && page == "main"
        })
        val closed = bridge.call("org.example", "navigation.requestClose", buildJsonObject { put("pageId", "main") })
        assertEquals("closed", closed.jsonObject.getValue("status").jsonPrimitive.content)
        val rejected = bridge.call("org.other", "navigation.requestClose", buildJsonObject { put("pageId", "main") })
        assertEquals("unsupported", rejected.jsonObject.getValue("status").jsonPrimitive.content)
        assertEquals(listOf("org.example" to "main", "org.other" to "main"), calls)
        assertFalse(calls.any { it.first == "org.example" && it.second != "main" })
    }

    @Test
    fun deviceActionGatewayKeepsIdentityAndActionSetAtTheHostBoundary() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val bridge = PluginSystemServiceHostBridge(deviceActions = PluginDeviceActionGateway { device, action ->
            calls += device to action
            if (device != "device:peer-1") throw PluginApiException("not_connected", "Device changed")
            if (action !in setOf("status", "disconnect")) throw PluginApiException("unsupported", "Action changed")
            buildJsonObject { put("status", action); put("device", device) }
        })
        val status = bridge.call("org.example", "devices.action", buildJsonObject {
            put("device", "device:peer-1")
            put("action", "status")
        })
        assertEquals("status", status.jsonObject.getValue("status").jsonPrimitive.content)
        val changed = runCatching {
            bridge.call("org.example", "devices.action", buildJsonObject {
                put("device", "device:peer-2")
                put("action", "status")
            })
        }.exceptionOrNull()
        assertEquals("not_connected", (changed as PluginApiException).code)
        assertEquals(listOf("device:peer-1" to "status", "device:peer-2" to "status"), calls)
    }

}
