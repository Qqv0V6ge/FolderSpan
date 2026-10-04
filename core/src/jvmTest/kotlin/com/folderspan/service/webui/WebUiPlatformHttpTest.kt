package com.folderspan.service.webui

import com.folderspan.service.http.server.linkshare.*
import com.folderspan.settings.RuntimeScopedSettings
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import java.nio.file.Files
import kotlin.test.*

class WebUiPlatformHttpTest {
    @Test
    fun fileRangesDirectoryBatchesAndSessionBoundaries(): Unit = runBlocking {
        val settings = MapSettings()
        SettingsUtils.init(settings)
        val credentials = WebUiCredentialStore(settings)
        val secret = checkNotNull(credentials.ensureInitialized().oneTimeSecret)
        val sessions = WebUiSessionStore()
        val handler = WebUiRequestHandler(credentials, sessions, WebUiSecurityPolicy { setOf("127.0.0.1") }, PlaceholderWebUiDocumentRoot())
        val json = WebUiPlatformClient.json
        suspend fun request(method: String, path: String, token: String = "", bytes: ByteArray = byteArrayOf(), version: Int = WEB_UI_PROTOCOL_VERSION): LinkShareHttpResponse = handler.handle(
            LinkShareHttpRequest.from(method, path, headers = buildMap {
                put("Host", listOf("127.0.0.1:12043"))
                put("Origin", listOf("http://127.0.0.1:12043"))
                if (token.isNotEmpty()) put(WEB_UI_SESSION_HEADER, listOf(token))
                put(WEB_UI_PROTOCOL_HEADER, listOf(version.toString()))
            }, body = LinkShareHttpRequestBody.Bytes(bytes)),
        )
        fun LinkShareHttpResponse.bytes() = (body as LinkShareHttpResponseBody.Bytes).bytes
        suspend fun login() = json.decodeFromString<WebUiLoginResponse>(request("POST", WEB_UI_LOGIN_PATH,
            bytes = json.encodeToString(WebUiLoginRequest(secret, WEB_UI_PROTOCOL_VERSION)).encodeToByteArray()).bytes().decodeToString())
        val root = Files.createTempDirectory("platform-test-").toRealPath()
        handler.start()
        try {
            assertEquals(401, request("POST", "$WEB_UI_PLATFORM_PATH/files/create").statusCode)
            assertEquals(426, request("POST", WEB_UI_LOGIN_PATH, bytes = json.encodeToString(WebUiLoginRequest(secret, 3)).encodeToByteArray()).statusCode)
            val first = login()
            val second = login()
            val token = first.sessionToken
            assertEquals(426, request("GET", WEB_UI_SESSION_PATH, token).statusCode)
            assertEquals(426, request("GET", "$WEB_UI_PLATFORM_PATH/files/roots", token, version = 3).statusCode)
            val target = root.resolve("file.bin")
            val path = encodeWebUiQuery(target.toString())
            val content = ByteArray(WEB_UI_FILE_STREAM_CHUNK_BYTES + 19) { (it % 239).toByte() }
            assertEquals(200, request("POST", "$WEB_UI_PLATFORM_PATH/files/create", token,
                json.encodeToString(WebUiPathRequest(target.toString())).encodeToByteArray()).statusCode)
            content.asList().chunked(WEB_UI_FILE_STREAM_CHUNK_BYTES).forEachIndexed { index, chunk ->
                assertEquals(200, request("PUT", "$WEB_UI_PLATFORM_PATH/files/content?path=$path&size=${content.size}&offset=${index * WEB_UI_FILE_STREAM_CHUNK_BYTES}", token, chunk.toByteArray()).statusCode)
            }
            assertContentEquals(content, Files.readAllBytes(target))
            assertContentEquals(content.copyOfRange(WEB_UI_FILE_STREAM_CHUNK_BYTES - 4, content.size),
                request("GET", "$WEB_UI_PLATFORM_PATH/files/content?path=$path&offset=${WEB_UI_FILE_STREAM_CHUNK_BYTES - 4}&length=23", token).bytes())
            assertEquals(400, request("PUT", "$WEB_UI_PLATFORM_PATH/files/content?path=$path&size=1&offset=1", token, byteArrayOf(1)).statusCode)
            repeat(130) { Files.createFile(root.resolve("entry-$it")) }
            val opened = request("POST", "$WEB_UI_PLATFORM_PATH/files/directories", token,
                json.encodeToString(WebUiPathRequest(root.toString())).encodeToByteArray())
            val handle = json.decodeFromString<WebUiHandle>(opened.bytes().decodeToString()).id
            assertTrue(request("GET", "$WEB_UI_PLATFORM_PATH/files/directories?handle=$handle", second.sessionToken).statusCode !in 200..299)
            val firstBatch = json.decodeFromString<WebUiDirectoryBatch>(request("GET", "$WEB_UI_PLATFORM_PATH/files/directories?handle=$handle", token).bytes().decodeToString())
            assertEquals(128, firstBatch.entries.size)
            assertFalse(firstBatch.finished)
            val lastBatch = json.decodeFromString<WebUiDirectoryBatch>(request("GET", "$WEB_UI_PLATFORM_PATH/files/directories?handle=$handle", token).bytes().decodeToString())
            assertEquals(3, lastBatch.entries.size)
            assertTrue(lastBatch.finished)
            val cache = java.nio.file.Path.of(checkNotNull(first.host).cache)
            assertTrue(Files.isDirectory(cache))
            val nested = Files.createDirectories(cache.resolve("nested/empty"))
            Files.writeString(nested.parent.resolve("payload.txt"), "temporary data")
            Files.createSymbolicLink(nested.parent.resolve("outside"), target)
            val disposable = Files.createDirectories(cache.resolve("discard/child"))
            Files.writeString(disposable.resolve("data.txt"), "temporary data")
            assertEquals(200, request("DELETE", "$WEB_UI_PLATFORM_PATH/files/tree?path=${encodeWebUiQuery(disposable.parent.toString())}", token).statusCode)
            assertFalse(Files.exists(disposable.parent))
            assertEquals(400, request("DELETE", "$WEB_UI_PLATFORM_PATH/files/tree?path=${encodeWebUiQuery(root.root.toString())}", token).statusCode)
            assertEquals(404, request("GET", "$WEB_UI_PLATFORM_PATH/files/info?path=${encodeWebUiQuery(root.resolve("missing").toString())}", token).statusCode)
            assertEquals(200, request("POST", WEB_UI_LOGOUT_PATH, token).statusCode)
            assertFalse(Files.exists(cache))
            assertEquals(401, request("DELETE", "$WEB_UI_PLATFORM_PATH/files?path=$path", token).statusCode)
            assertTrue(Files.exists(target))
        } finally {
            handler.stop()
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun eventRepliesOverflowExpiryAndCancellationReleaseResources(): Unit = runBlocking {
        var now = 0L
        val session = WebUiPlatformSession("session", now = { now })
        var closed = 0
        val handle = session.own(Any()) { closed++ }
        val callback = session.scope.async { session.callback(handle, "decision", "question") }
        val event = session.poll().single()
        assertTrue(event.requiresReply)
        session.reply(event.id, "answer".encodeToByteArray())
        assertEquals("answer", callback.await().decodeToString())
        assertFailsWith<IllegalArgumentException> { session.reply(event.id, byteArrayOf()) }
        now += WEB_UI_RESOURCE_LEASE_MS
        assertTrue(session.expired())
        // Overflow originating inside a session worker must not join itself.
        val worker = session.scope.async {
            repeat(WEB_UI_EVENT_LIMIT + 1) { session.emit(handle, "packet") }
        }
        runCatching { withTimeout(5_000) { worker.await() } }
        withTimeout(5_000) { session.close() }
        assertEquals(1, closed)
        assertFailsWith<IllegalStateException> { session.resource(handle) }
        session.close()
        assertEquals(1, closed)

        val cancelled = WebUiPlatformSession("cancelled")
        val waiting = cancelled.scope.async { cancelled.callback("listener", "request", "") }
        cancelled.poll()
        withTimeout(5_000) { cancelled.close() }
        assertTrue(waiting.isCancelled)
    }

    @Test
    fun browserRecordsAreTargetScopedAndClearCannotEraseOtherTargets() {
        val storage = MapSettings()
        val first = RuntimeScopedSettings(storage, "https://one.example")
        val second = RuntimeScopedSettings(storage, "https://two.example")
        first.putString("bookmark", "/first")
        first.putLong("task", 123L)
        second.putString("bookmark", "/second")
        assertEquals("/first", RuntimeScopedSettings(storage, "https://one.example").getString("bookmark", ""))
        assertEquals(setOf("bookmark", "task"), first.keys)
        first.clear()
        assertEquals(0, first.size)
        assertEquals("/second", second.getString("bookmark", ""))
    }
}
