@file:OptIn(ExperimentalTime::class)

package app.filemanager.ui.state.main

import androidx.compose.runtime.mutableStateListOf
import app.filemanager.data.main.webrtc.WebRtcRoomInput
import app.filemanager.data.main.webrtc.WebRtcRoomProfile
import app.filemanager.data.main.webrtc.WebRtcRoomSource
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.WebRtcRoom
import app.filemanager.utils.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

class WebRtcRoomState(
    private val database: FileManagerDatabase
) {
    val rooms = mutableStateListOf<WebRtcRoomProfile>()

    private var hasLoaded = false

    suspend fun loadPersisted() {
        if (hasLoaded) return
        hasLoaded = true
        refreshRooms()
    }

    suspend fun refreshRooms() {
        val persisted = try {
            withContext(Dispatchers.Default) {
                database.webRtcRoomQueries.selectAll().executeAsListAwait().map { item -> item.toProfile() }
            }
        } catch (e: Exception) {
            LogKit.w("加载 WebRTC 房间失败: ${e.message}")
            emptyList()
        }

        rooms.clear()
        rooms.addAll(persisted)
    }

    fun findRoomById(id: Long): WebRtcRoomProfile? {
        return rooms.firstOrNull { item -> item.id == id }
    }

    suspend fun addRoom(input: WebRtcRoomInput): Long? {
        ensureLoaded()
        val normalized = input.normalized()
        if (!normalized.canSave()) return null

        val timestamp = Clock.System.now().toEpochMilliseconds()
        val sortOrder = (rooms.maxOfOrNull { item -> item.sortOrder } ?: -1L) + 1L
        val insertedId = insertRoomInternal(
            input = normalized,
            sortOrder = sortOrder,
            createdAt = timestamp,
            updatedAt = timestamp
        ) ?: return null
        refreshRooms()
        SyncSnapshotChangeNotifier.onWebRtcConfigurationChanged()
        return insertedId
    }

    suspend fun updateRoom(id: Long, input: WebRtcRoomInput): Boolean {
        ensureLoaded()
        val normalized = input.normalized()
        if (!normalized.canSave()) return false

        return try {
            withContext(Dispatchers.Default) {
                database.webRtcRoomQueries.updateById(
                    name = normalized.name,
                    wssUrl = normalized.wssUrl,
                    roomId = normalized.roomId,
                    stunUrl = normalized.stunUrl,
                    turnUrl = normalized.turnUrl,
                    turnUsername = normalized.turnUsername,
                    turnPassword = encodePassword(normalized.turnPassword),
                    source = normalized.source.name,
                    updatedAt = Clock.System.now().toEpochMilliseconds(),
                    id = id
                ).awaitDatabaseReady()
            }
            refreshRooms()
            SyncSnapshotChangeNotifier.onWebRtcConfigurationChanged()
            true
        } catch (e: Exception) {
            LogKit.w("更新 WebRTC 房间失败: ${e.message}")
            false
        }
    }

    suspend fun togglePinned(id: Long): Boolean {
        ensureLoaded()
        val room = findRoomById(id) ?: return false

        return setPinned(listOf(id), pinned = !room.pinned) > 0
    }

    suspend fun deleteRoom(id: Long): Boolean {
        ensureLoaded()
        return deleteRooms(listOf(id)) > 0
    }

    suspend fun setPinned(ids: Collection<Long>, pinned: Boolean): Int {
        ensureLoaded()
        val targetIds = ids.toSet()
        if (targetIds.isEmpty()) return 0

        val targetRooms = rooms.filter { item ->
            item.id in targetIds && item.pinned != pinned
        }
        if (targetRooms.isEmpty()) return 0

        return try {
            val updatedAt = Clock.System.now().toEpochMilliseconds()
            withContext(Dispatchers.Default) {
                targetRooms.forEach { room ->
                    database.webRtcRoomQueries.updatePinnedById(
                        pinned = if (pinned) 1L else 0L,
                        updatedAt = updatedAt,
                        id = room.id
                    ).awaitDatabaseReady()
                }
            }
            refreshRooms()
            SyncSnapshotChangeNotifier.onWebRtcConfigurationChanged()
            targetRooms.size
        } catch (e: Exception) {
            LogKit.w("批量更新 WebRTC 房间置顶状态失败: ${e.message}")
            0
        }
    }

    suspend fun deleteRooms(ids: Collection<Long>): Int {
        ensureLoaded()
        val targetIds = ids.toSet()
        if (targetIds.isEmpty()) return 0

        val existingIds = rooms.asSequence()
            .map { item -> item.id }
            .filter { id -> id in targetIds }
            .toList()
        if (existingIds.isEmpty()) return 0

        return try {
            withContext(Dispatchers.Default) {
                existingIds.forEach { id ->
                    database.webRtcRoomQueries.deleteById(id).awaitDatabaseReady()
                }
            }
            rooms.removeAll { item -> item.id in targetIds }
            SyncSnapshotChangeNotifier.onWebRtcConfigurationChanged()
            existingIds.size
        } catch (e: Exception) {
            LogKit.w("批量删除 WebRTC 房间失败: ${e.message}")
            0
        }
    }

    private suspend fun ensureLoaded() {
        if (!hasLoaded) {
            loadPersisted()
        }
    }

    private suspend fun insertRoomInternal(
        input: WebRtcRoomInput,
        sortOrder: Long,
        createdAt: Long,
        updatedAt: Long,
        validateBeforeSave: Boolean = true
    ): Long? {
        if (validateBeforeSave && !input.canSave()) {
            return null
        }

        return try {
            withContext(Dispatchers.Default) {
                database.webRtcRoomQueries.insert(
                    name = input.name,
                    wssUrl = input.wssUrl,
                    roomId = input.roomId,
                    stunUrl = input.stunUrl,
                    turnUrl = input.turnUrl,
                    turnUsername = input.turnUsername,
                    turnPassword = encodePassword(input.turnPassword),
                    source = input.source.name,
                    pinned = 0L,
                    sortOrder = sortOrder,
                    createdAt = createdAt,
                    updatedAt = updatedAt
                ).awaitDatabaseReady()
                database.webRtcRoomQueries.lastInsertRowId().executeAsOneAwait()
            }
        } catch (e: Exception) {
            LogKit.w("保存 WebRTC 房间失败: ${e.message}")
            null
        }
    }

    private fun WebRtcRoom.toProfile(): WebRtcRoomProfile {
        return WebRtcRoomProfile(
            id = id,
            name = name,
            wssUrl = wssUrl,
            roomId = roomId,
            stunUrl = stunUrl,
            turnUrl = turnUrl,
            turnUsername = turnUsername,
            turnPassword = decodePassword(turnPassword),
            source = WebRtcRoomSource.valueOf(source),
            pinned = pinned != 0L,
            sortOrder = sortOrder,
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }

    private fun encodePassword(password: String): String {
        if (password.isBlank()) return ""
        return SymmetricCrypto.encrypt(password)
    }

    private fun decodePassword(password: String): String {
        if (password.isBlank()) return ""
        return runCatching { SymmetricCrypto.decrypt(password) }.getOrElse { password }
    }
}
