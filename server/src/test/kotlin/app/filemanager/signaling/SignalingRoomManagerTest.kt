package app.filemanager.signaling

import app.filemanager.data.main.device.DeviceType
import app.filemanager.service.data.ConnectType
import app.filemanager.service.data.SocketDevice
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SignalingRoomManagerTest {
    private val limits = LimitsConfig(
        roomMaxMembers = 2,
        roomIdleTimeoutMs = 60_000,
        messageMaxBytes = 1024,
        rateLimitPerSecond = 10
    )

    @Test
    fun joinLeaveAndDuplicate() = runBlocking {
        val manager = SignalingRoomManager(limits)
        val roomId = "room"
        val connectionA = TestConnection(device("a"))
        val connectionB = TestConnection(device("b"))

        val first = manager.join(roomId, connectionA) as JoinOutcome.Accepted
        assertEquals(0, first.result.peers.size)
        assertEquals(0, first.result.broadcastTargets.size)

        val second = manager.join(roomId, connectionB) as JoinOutcome.Accepted
        assertEquals(listOf("a"), second.result.peers.map { it.id })
        assertEquals(listOf("a"), second.result.broadcastTargets.map { it.device.id })

        val duplicate = manager.join(roomId, TestConnection(device("b"))) as JoinOutcome.Accepted
        assertSame(connectionB, duplicate.result.kicked)
        assertEquals(listOf("a"), duplicate.result.broadcastTargets.map { it.device.id })

        val leave = manager.leave(roomId, "a")
        assertEquals("a", leave.removed?.id)
        assertEquals(listOf("b"), leave.broadcastTargets.map { it.device.id })
    }

    @Test
    fun rejectWhenRoomFull() = runBlocking {
        val manager = SignalingRoomManager(
            limits.copy(roomMaxMembers = 1)
        )
        val roomId = "room"
        val connectionA = TestConnection(device("a"))
        val connectionB = TestConnection(device("b"))

        val first = manager.join(roomId, connectionA)
        assertTrue(first is JoinOutcome.Accepted)

        val second = manager.join(roomId, connectionB)
        assertTrue(second is JoinOutcome.Rejected)
        assertEquals("ROOM_FULL", second.code)
    }
}

private class TestConnection(override val device: SocketDevice) : SignalingConnection {
    val sent = mutableListOf<String>()
    var closedReason: String? = null

    override suspend fun send(text: String) {
        sent.add(text)
    }

    override suspend fun close(reason: String) {
        closedReason = reason
    }
}

private fun device(id: String): SocketDevice {
    return SocketDevice(
        id = id,
        name = "device-$id",
        pathSeparator = "/",
        host = "127.0.0.1",
        port = 0,
        type = DeviceType.JVM,
        connectType = ConnectType.New
    )
}
