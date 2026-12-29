package com.folderspan.service.mcp.http

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpHttpSessionStoreTest {
    @Test
    fun onlyOneSseStreamCanAttachToASession() = runTest {
        val store = McpHttpSessionStore(nowMillis = { 1_000L })
        val session = store.create("token")

        assertTrue(store.attachSse(session.id, "token"))
        assertFalse(store.attachSse(session.id, "token"))
        store.detachSse(session.id, "token")
        assertTrue(store.attachSse(session.id, "token"))
        assertFalse(store.attachSse(session.id, "other"))
    }

    @Test
    fun removingOrExpiringSessionsReleasesEvenUnstartedStreams() = runTest {
        var now = 1_000L
        val store = McpHttpSessionStore { now }
        val sessions = List(McpHttpRequestHandler.MAX_CONCURRENT_SSE_STREAMS) {
            store.create("token").also { assertTrue(store.attachSse(it.id, "token")) }
        }
        val next = store.create("token")
        assertFailsWith<McpHttpCapacityException> { store.attachSse(next.id, "token") }
        assertTrue(store.remove(sessions.first().id, "token"))
        assertTrue(store.attachSse(next.id, "token"))
        now += McpHttpSessionStore.SESSION_IDLE_TIMEOUT_MS + 1
        assertFalse(store.contains(next.id, "token"))
        assertTrue(store.attachSse(store.create("token").id, "token"))
    }
}
