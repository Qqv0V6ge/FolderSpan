package com.folderspan.service.mcp.tools

import com.folderspan.service.http.server.HttpShareFileServerInterface
import com.folderspan.service.http.server.ListenerActivity
import com.folderspan.service.http.server.ManagedShareListener
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpAccessPolicy
import com.folderspan.service.mcp.auth.McpAccessRule
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.http.McpHttpServiceStatus
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.settings.SettingsState
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpServiceToolsTest {
    private val loopback = InetAddress.getLoopbackAddress()
    private inner class TestServer : HttpShareFileServerInterface {
        var socket: ServerSocket? = null
        override suspend fun start(port: Int) {
            socket = ServerSocket(port, 8, loopback)
        }
        override suspend fun stop() { socket?.close() }
        override fun isRunning() = socket?.isClosed == false
    }

    private lateinit var traffic: ListenerActivity
    private val settings = SettingsState(createInMemorySettings())
    private val device = ManagedShareListener { tracker, _ ->
        traffic = tracker
        TestServer()
    }
    private val link = ManagedShareListener { _, _ -> TestServer() }
    private val access = McpServiceAccess(settings, FileShareState(), device, link) {
        McpHttpServiceStatus(true, true, 52137, errorMessage = "must-not-leak")
    }
    private val caller = McpTokenPrincipal("id", "client",
        setOf(McpTokenScope.ServicesRead, McpTokenScope.ServicesControl),
        McpAccessPolicy(listOf(
            McpAccessRule("services.read", "device", McpAccessDecision.Allow),
            McpAccessRule("services.control", "device.stop", McpAccessDecision.Allow),
            McpAccessRule("services.control", "device.configure", McpAccessDecision.Allow),
        )),
    )

    private fun freePort() = ServerSocket(0, 8, loopback).use { it.localPort }

    private suspend fun request(action: String, port: Int? = null, id: String = "device") = buildJsonObject {
        put("id", id)
        put("action", action)
        put("requestId", "request-1")
        put("expectedVersion", access.describe(id).getValue("version"))
        if (port != null) put("port", port)
    }

    @Test
    fun occupiedReplacementPortLeavesBothOriginalListenersAvailable() = runTest {
        val original = freePort()
        settings.setFileSharePort(original)
        device.start(original)
        try {
            link.start(freePort())
            val occupied = checkNotNull(link.state().port)
            val args = request("configure", occupied)
            access.authorize(caller, args)
            assertEquals("conflict", assertFailsWith<McpAutomationException> { access.control(args) }.code)
            assertEquals(original, settings.fileSharePort.value)
            assertEquals(original, device.state().port)
            assertEquals(occupied, link.state().port)
            Socket(loopback, original).use { assertTrue(it.isConnected) }
            Socket(loopback, occupied).use { assertTrue(it.isConnected) }
            val replacement = freePort()
            access.control(request("configure", replacement))
            assertEquals(replacement, settings.fileSharePort.value)
            assertEquals(replacement, device.state().port)
            assertTrue(link.isRunning())
        } finally {
            device.stop()
            link.stop()
        }
    }

    @Test
    fun stoppingActiveWorkRequiresConfirmationAndRechecksTheExactImpact() = runTest {
        device.start(freePort())
        try {
            val first = traffic.track {
                val args = request("stop")
                assertEquals("approval_required", assertFailsWith<McpAutomationException> {
                    access.authorize(caller, args)
                }.code)
                assertEquals(JsonPrimitive(1), access.describe("device")["activeRequests"])
                assertTrue(device.isRunning())
                args
            }
            traffic.track {
                assertEquals("conflict", assertFailsWith<McpAutomationException> { access.control(first) }.code)
                val reviewed = request("stop")
                access.authorize(caller, reviewed, approved = true)
                access.control(reviewed)
            }
            assertFalse(device.isRunning())
        } finally {
            device.stop()
        }
    }

    @Test
    fun distinctActionAndMcpSelfControlAreDenied() = runTest {
        for (args in listOf(request("restart"), request("stop", id = "mcp"))) {
            assertEquals("permission_denied", assertFailsWith<McpAutomationException> {
                access.authorize(caller, args, approved = true)
            }.code)
        }
        val status = access.describe("mcp")
        assertEquals(JsonPrimitive(true), status["readOnly"])
        assertFalse("must-not-leak" in status.toString())
    }
}
