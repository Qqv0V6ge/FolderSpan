package app.filemanager.signaling

import app.filemanager.service.data.SocketDevice
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface SignalingConnection {
    val device: SocketDevice
    suspend fun send(text: String)
    suspend fun close(reason: String)
}

internal data class JoinResult(
    val peers: List<SocketDevice>,
    val broadcastTargets: List<SignalingConnection>,
    val kicked: SignalingConnection?
)

internal data class LeaveResult(
    val removed: SocketDevice?,
    val broadcastTargets: List<SignalingConnection>
)

internal sealed class JoinOutcome {
    data class Accepted(val result: JoinResult) : JoinOutcome()
    data class Rejected(val code: String, val message: String) : JoinOutcome()
}

internal class SignalingRoomManager(private val limits: LimitsConfig) {
    private val rooms: MutableMap<String, Room> = mutableMapOf()
    private val mutex = Mutex()

    suspend fun join(roomId: String, connection: SignalingConnection): JoinOutcome {
        val now = nowMs()
        var kicked: SignalingConnection? = null
        val result = mutex.withLock {
            val room = rooms.getOrPut(roomId) { Room(roomId) }
            val existing = room.members[connection.device.id]
            if (existing == null && room.members.size >= limits.roomMaxMembers) {
                return JoinOutcome.Rejected("ROOM_FULL", "Room is full")
            }
            if (existing != null) {
                kicked = existing
            }
            room.members[connection.device.id] = connection
            room.lastActivityMs = now
            val peers = room.members.values
                .filter { it.device.id != connection.device.id }
                .map { it.device }
            val targets = room.members.values
                .filter { it.device.id != connection.device.id }
            JoinOutcome.Accepted(
                JoinResult(
                    peers = peers,
                    broadcastTargets = targets,
                    kicked = kicked
                )
            )
        }
        return result
    }

    suspend fun leave(roomId: String, deviceId: String): LeaveResult {
        return mutex.withLock {
            val room = rooms[roomId] ?: return@withLock LeaveResult(null, emptyList())
            val removed = room.members.remove(deviceId)?.device
            room.lastActivityMs = nowMs()
            LeaveResult(removed = removed, broadcastTargets = room.members.values.toList())
        }
    }

    suspend fun getConnection(roomId: String, deviceId: String): SignalingConnection? {
        return mutex.withLock {
            rooms[roomId]?.members?.get(deviceId)
        }
    }

    suspend fun touchRoom(roomId: String) {
        mutex.withLock {
            rooms[roomId]?.lastActivityMs = nowMs()
        }
    }

    suspend fun removeIdleRooms(idleTimeoutMs: Long): Int {
        if (idleTimeoutMs <= 0) return 0
        val now = nowMs()
        return mutex.withLock {
            val idleRooms = rooms.values
                .filter { it.members.isEmpty() && now - it.lastActivityMs >= idleTimeoutMs }
                .map { it.id }
            idleRooms.forEach { rooms.remove(it) }
            idleRooms.size
        }
    }

    private data class Room(
        val id: String,
        val members: MutableMap<String, SignalingConnection> = mutableMapOf(),
        var lastActivityMs: Long = nowMs()
    )
}

private fun nowMs(): Long = System.currentTimeMillis()
