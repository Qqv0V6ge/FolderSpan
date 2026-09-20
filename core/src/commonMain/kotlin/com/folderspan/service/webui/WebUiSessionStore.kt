package com.folderspan.service.webui

import korlibs.crypto.SecureRandom
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock

data class WebUiSession(
    val id: String,
    val createdAt: Long,
    var lastAccessAt: Long,
    var currentPath: String,
    var protocol: String = "Local",
    var sourceId: String = "",
    var selectedPaths: List<String> = emptyList(),
)

class WebUiSessionCapacityException : RuntimeException("session capacity reached")

class WebUiSessionStore(
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val randomBytes: (Int) -> ByteArray = { size -> ByteArray(size).also(SecureRandom::nextBytes) },
    private val idleTimeoutMs: Long = WEB_UI_SESSION_IDLE_TIMEOUT_MS,
    private val maxSessions: Int = WEB_UI_MAX_SESSIONS,
) {
    private val mutex = Mutex()
    private val sessions = LinkedHashMap<String, WebUiSession>()
    private val pages = LinkedHashMap<String, Pair<String, WebUiSession>>()
    private val activeTokens = MutableStateFlow<Set<String>>(emptySet())
    internal val activeSessions = activeTokens.asStateFlow()

    private fun newId(): String = randomBytes(16).joinToString("") { byte ->
        (byte.toInt() and 0xff).toString(16).padStart(2, '0')
    }

    suspend fun create(currentPath: String): WebUiSession = mutex.withLock {
        evictExpiredLocked(nowMillis())
        if (sessions.size >= maxSessions) {
            throw WebUiSessionCapacityException()
        }
        val session = WebUiSession(
            id = newId(),
            createdAt = nowMillis(),
            lastAccessAt = nowMillis(),
            currentPath = currentPath,
        )
        sessions[session.id] = session
        activeTokens.value = sessions.keys.toSet()
        session
    }

    /** A token authenticates the owner; navigation belongs to one browser page. */
    internal suspend fun openPage(token: String, pageId: String): WebUiSession? = mutex.withLock {
        evictExpiredLocked(nowMillis())
        val owner = sessions[token] ?: return@withLock null
        if (pageId.isNotBlank()) {
            val existing = pages[pageId] ?: return@withLock null
            return@withLock existing.second.takeIf { existing.first == token }
        }
        if (pages.values.count { it.first == token } >= 4) throw WebUiSessionCapacityException()
        owner.copy(id = newId(), selectedPaths = emptyList()).also { pages[it.id] = token to it }
    }

    suspend fun get(id: String?, touch: Boolean = true): WebUiSession? = mutex.withLock {
        if (id.isNullOrBlank()) return@withLock null
        evictExpiredLocked(nowMillis())
        val session = sessions[id] ?: return@withLock null
        if (touch) session.lastAccessAt = nowMillis()
        session
    }

    suspend fun remove(id: String?): Boolean = mutex.withLock {
        if (id.isNullOrBlank()) return@withLock false
        val removed = sessions.remove(id) != null
        pages.entries.removeAll { it.value.first == id }
        activeTokens.value = sessions.keys.toSet()
        removed
    }

    suspend fun clear() = mutex.withLock {
        sessions.clear()
        pages.clear()
        activeTokens.value = emptySet()
    }

    suspend fun snapshot(): List<WebUiSession> = mutex.withLock { sessions.values.toList() }

    private fun evictExpiredLocked(now: Long) {
        val expired = sessions.filterValues { session -> now - session.lastAccessAt >= idleTimeoutMs }.keys
        expired.forEach(sessions::remove)
        if (expired.isNotEmpty()) {
            pages.entries.removeAll { it.value.first in expired }
            activeTokens.value = sessions.keys.toSet()
        }
    }
}
