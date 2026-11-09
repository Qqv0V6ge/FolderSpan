package com.folderspan.service.webui

import com.folderspan.data.main.network.NetworkDriveExtras
import com.folderspan.data.main.network.StorageContentLocationReference
import com.folderspan.service.http.server.linkshare.*
import com.folderspan.service.network.*
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*

class WebUiStorageContentPlatformTest {
    private class Fixture {
        val directory = Files.createTempDirectory("password-platform-test")
        val settings = MapSettings()
        val store = TestStorageContentVaultStore()
        val contexts = mutableListOf<StorageContentHostContext>()
        val sessions = mutableListOf<WebUiPlatformSession>()
        val config = NetworkConnectionConfig("FTP", "fixture.invalid", "alice", "protocol-login")
        fun session(token: String, now: () -> Long = { 0 }) =
            WebUiPlatformSession(token, now).also(sessions::add)
        suspend fun request(session: WebUiPlatformSession, operation: String, input: WebUiStorageContentRequest,
            scheme: String = "http", host: String = "127.0.0.1", peer: String = "127.0.0.1"): LinkShareHttpResponse =
            storageContentPlatformRequest(LinkShareHttpRequest.from("POST",
                "$WEB_UI_PLATFORM_PATH/storage/content/$operation", remoteHost = peer, scheme = scheme, host = host,
                body = LinkShareHttpRequestBody.Bytes(platformJson.encodeToString(input).encodeToByteArray())),
                session, createContext = {
                    StorageContentHostContext(StorageContentKeyStore(settings), settings, directory,
                        providerFactory = { store.provider() }).also(contexts::add)
                }, resolveTask = { _, reference -> reference.hashCode().toLong() })
        suspend fun open(session: WebUiPlatformSession): WebUiStorageContentRequest = WebUiStorageContentRequest(
            platformJson.decodeFromString<WebUiHandle>(request(session, "open", WebUiStorageContentRequest("")).bytes().decodeToString()).id,
            config)
        suspend fun close() {
            sessions.forEach { it.close() }
            directory.toFile().deleteRecursively()
        }
    }

    @Test
    fun passwordLocationIsRemotePortableButItsUnlockIsSessionOwned(): Unit = runBlocking {
        val fixture = Fixture()
        val first = fixture.session("first")
        val second = fixture.session("second")
        val password = "content password with spaces "
        try {
            val firstInput = fixture.open(first)
            val inspected = platformJson.decodeFromString<StorageContentLocationStatus>(
                fixture.request(first, "inspect", firstInput).bytes().decodeToString())
            assertTrue(inspected.available && inspected.writable)
            assertNull(inspected.reference)
            assertEquals(0, fixture.store.writes)
            val created = fixture.request(first, "setup-password", firstInput.copy(password = password))
            assertEquals(200, created.statusCode)
            val reference = platformJson.decodeFromString<StorageContentLocationReference>(created.bytes().decodeToString())
            val configured = fixture.config.copy(extras = NetworkDriveExtras(contentEncryption = reference))
            val base = firstInput.copy(config = configured)
            assertTrue(fixture.request(first, "status", base).status().unlocked)
            assertFalse(created.bytes().decodeToString().contains(password))
            assertEquals(setOf("formatVersion", "enabled", "root", "vaultId"),
                platformJson.parseToJsonElement(created.bytes().decodeToString()).let { it as kotlinx.serialization.json.JsonObject }.keys)
            assertFails { fixture.request(second, "status", base) }
            val other = fixture.open(second).copy(config = configured)
            val seen = platformJson.decodeFromString<StorageContentLocationStatus>(
                fixture.request(second, "inspect", other).bytes().decodeToString())
            assertEquals(reference.vaultId, seen.reference?.vaultId)
            assertFalse(fixture.request(second, "status", other).status().unlocked)
            val unchanged = fixture.store.snapshot()
            val wrong = fixture.request(second, "unlock-password", other.copy(password = "wrong"))
            assertEquals(400, wrong.statusCode)
            val error = platformJson.decodeFromString<WebUiJsonError>(wrong.bytes().decodeToString())
            assertEquals(STORAGE_CONTENT_ERROR_PREFIX + StorageContentErrorCode.UnlockFailed.name, error.code)
            assertFalse(error.error.contains("wrong"))
            assertEquals(unchanged, fixture.store.snapshot())
            assertEquals(200, fixture.request(second, "unlock-password", other.copy(password = password)).statusCode)
            assertTrue(fixture.request(second, "status", other).status().unlocked)
            assertEquals(200, fixture.request(second, "lock", other).statusCode)
            assertFalse(fixture.request(second, "status", other).status().unlocked)
            assertEquals(400, fixture.request(second, "unlock", other).statusCode)
        } finally { fixture.close() }
    }

    @Test
    fun plaintextRemotePasswordOperationsAreRejectedBeforeBodyParsingAndNeverWrite(): Unit = runBlocking {
        val fixture = Fixture()
        val session = fixture.session("secure-channel")
        try {
            for (operation in listOf("setup-password", "unlock-password")) {
                for ((host, peer) in listOf(
                    "remote.example" to "192.0.2.10", "127.0.0.1" to "192.0.2.10",
                    "localhost.example" to "127.0.0.1", "127.1" to "127.0.0.1",
                )) {
                    val failure = assertFails {
                        storageContentPlatformRequest(LinkShareHttpRequest.from("POST",
                            "$WEB_UI_PLATFORM_PATH/storage/content/$operation", host = host, remoteHost = peer,
                            body = LinkShareHttpRequestBody.Bytes("{invalid private input".encodeToByteArray())), session)
                    }
                    assertEquals("Content passwords require HTTPS or a local Runtime", failure.message)
                }
            }
            val queryFailure = assertFails {
                storageContentPlatformRequest(LinkShareHttpRequest.from("POST",
                    "$WEB_UI_PLATFORM_PATH/storage/content/setup-password?password=private",
                    remoteHost = "127.0.0.1",
                    body = LinkShareHttpRequestBody.Bytes(byteArrayOf())), session)
            }
            assertEquals("Content passwords must use the request body", queryFailure.message)
            assertEquals(0, fixture.store.writes)
            val input = fixture.open(session)
            assertEquals(200, fixture.request(session, "setup-password", input.copy(password = "https content password"),
                scheme = "https", host = "remote.example", peer = "192.0.2.10").statusCode)
        } finally { fixture.close() }
    }

    @Test
    fun malformedRequestsDoNotExposePasswordInputAndRecoveryEndpointsAreUnavailable(): Unit = runBlocking {
        val fixture = Fixture()
        val session = fixture.session("malformed")
        val secret = "CONTENT_PASSWORD_MUST_NOT_APPEAR"
        try {
            val failure = assertFails {
                storageContentPlatformRequest(LinkShareHttpRequest.from("POST",
                    "$WEB_UI_PLATFORM_PATH/storage/content/setup-password", remoteHost = "127.0.0.1",
                    body = LinkShareHttpRequestBody.Bytes(("invalid JSON: " + secret).encodeToByteArray())), session)
            }
            assertEquals("Invalid content encryption request", failure.message)
            assertNull(failure.cause)
            assertFalse(failure.toString().contains(secret))
            val input = fixture.open(session).copy(password = secret)
            assertFalse(input.toString().contains(secret))
            val wrongOperation = assertFails { fixture.request(session, "status", input) }
            assertEquals("Content password is not valid for this operation", wrongOperation.message)
            assertFalse(wrongOperation.toString().contains(secret))
            for (operation in listOf("create", "export", "verify", "import")) {
                val result = fixture.request(session, operation, input)
                assertEquals(400, result.statusCode)
                assertFalse(result.bytes().decodeToString().contains(secret))
            }
            assertEquals(0, fixture.store.writes)
        } finally { fixture.close() }
    }

    @Test
    fun expiredLeaseDeletesOnlyOwnedPlaintextAndReconnectRequiresPasswordAgain(): Unit = runBlocking {
        var now = 0L
        val fixture = Fixture()
        val session = fixture.session("lease") { now }
        val next = fixture.session("reconnected") { now }
        try {
            val initial = fixture.open(session)
            val created = fixture.request(session, "setup-password", initial.copy(password = "lease content password"))
            val reference = platformJson.decodeFromString<StorageContentLocationReference>(created.bytes().decodeToString())
            val configured = fixture.config.copy(extras = fixture.config.extras.copy(contentEncryption = reference))
            val base = initial.copy(config = configured)
            val context = fixture.contexts.last()
            val staged = fixture.request(session, "stage", base.copy(taskKey = 73, entryId = "plain",
                taskReference = UUID.randomUUID().toString()))
            val stage = java.nio.file.Path.of(platformJson.decodeFromString<String>(staged.bytes().decodeToString()))
            Files.writeString(stage, "session-owned plaintext")
            val unrelated = Files.writeString(fixture.directory.resolve("unrelated"), "keep")
            session.touchLease()
            now += WEB_UI_RESOURCE_LEASE_MS - 1
            assertFalse(session.expired())
            now++
            assertTrue(session.expired())
            session.close()
            assertFalse(Files.exists(stage))
            assertTrue(Files.exists(unrelated))
            assertFalse(context.status(configured).getOrThrow().unlocked)
            assertFails { fixture.request(session, "status", base) }
            assertFails { fixture.request(next, "status", base) }
            val reopened = fixture.open(next).copy(config = configured)
            assertFalse(fixture.request(next, "status", reopened).status().unlocked)
            assertEquals(200, fixture.request(next, "unlock-password", reopened.copy(password = "lease content password")).statusCode)
            assertTrue(fixture.request(next, "status", reopened).status().unlocked)
        } finally { fixture.close() }
    }

    @Test
    fun taskReferencesAndStagesCannotCrossContexts(): Unit = runBlocking {
        val fixture = Fixture()
        val first = fixture.session("first-tasks")
        val second = fixture.session("second-tasks")
        try {
            val base = fixture.open(first)
            val task = base.copy(taskKey = 73, entryId = "entry", taskReference = UUID.randomUUID().toString())
            fixture.request(first, "stage", task)
            assertFails { fixture.request(first, "prepare", task.copy(stagedPath = "/not-owned")) }
            assertFails { fixture.request(first, "cleanup", task.copy(taskReference = UUID.randomUUID().toString())) }
            assertFails { fixture.request(second, "cleanup", task) }
            val other = fixture.open(second)
            fixture.request(second, "stage", task.copy(handle = other.handle, taskReference = UUID.randomUUID().toString()))
            assertFails { fixture.request(second, "cleanup", task.copy(handle = other.handle)) }
        } finally { fixture.close() }
    }

}

private fun LinkShareHttpResponse.bytes() = (body as LinkShareHttpResponseBody.Bytes).bytes
private fun LinkShareHttpResponse.status() = platformJson.decodeFromString<StorageContentStatus>(bytes().decodeToString())
