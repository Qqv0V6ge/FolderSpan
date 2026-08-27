package com.folderspan.ui.state.main

import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.session.DeviceSessionClientManager
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DevicePresenceMonitorTest {
    @Test
    fun connectedSessionDevicesAreNotReportedStale() = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        var captured: io.ktor.client.request.HttpRequestData? = null
        val engine = MockEngine { request ->
            captured = request
            respond(
                content = ByteReadChannel.Empty,
                status = HttpStatusCode.OK,
            )
        }
        val reported = mutableListOf<Set<String>>()
        val device = SocketDevice(
            id = "session-alive",
            name = "Remote",
            pathSeparator = "/",
            host = "203.0.113.10",
            port = 12040,
            httpsPort = 12040,
            type = DeviceType.JVM,
            tlsFingerprintSha256 = "a".repeat(64),
        ).apply {
            sessionClient = DeviceSessionClientManager()
        }
        val monitor = DevicePresenceMonitor(
            scope = scope,
            client = HttpClient(engine),
            config = DevicePresenceMonitor.Config(staleAfterMs = 1L),
            getProbeTargets = { listOf(device) },
            onStale = reported::add,
        )
        monitor.markSeen(device.id, atMs = 0L)

        monitor.prune()

        assertEquals(emptyList(), reported)
        assertNull(captured)
        scope.cancel()
    }
}
