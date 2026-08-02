package com.folderspan.service.http.server.linkshare

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.ui.state.main.NotificationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkShareRouteDispatcherJvmTest {
    @Test
    fun staticResourceTraversalIsRejectedBeforeDevelopmentFallback() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            val dispatcher = dispatcher(FileShareState())
            val maliciousUris = listOf(
                "/static/../shell/script.sh",
                "/static/%2e%2e/shell/script.sh",
                "/static/styles\\..\\shell\\script.sh",
                "/static/styles//shared-styles.css",
            )

            maliciousUris.forEach { uri ->
                val response = dispatcher.dispatch(
                    LinkShareHttpRequest.from(
                        method = "GET",
                        rawUri = uri,
                        scheme = "https",
                    )
                )

                assertEquals(404, response.statusCode, uri)
            }
        }
    }

    @Test
    fun plaintextRequestCannotReachLinkShareDispatchers() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            val dispatcher = dispatcher(FileShareState())
            val response = dispatcher.dispatch(
                LinkShareHttpRequest.from(
                    method = "POST",
                    rawUri = "/api/share/upload?pwd=canary-secret",
                    headers = linkShareHeadersOf(
                        "Authorization" to "Bearer canary-secret",
                        "Content-Length" to "13",
                    ),
                    scheme = "http",
                    body = LinkShareHttpRequestBody.Bytes("canary-secret".encodeToByteArray()),
                )
            )

            assertEquals(426, response.statusCode)
            assertEquals("HTTPS Required", response.bodyText())
            assertEquals(null, response.header("Location"))
            assertFalse(response.headers.any { it.name.equals("Set-Cookie", ignoreCase = true) })
            assertFalse(response.bodyText().contains("canary-secret"))
        }
    }

    @Test
    fun legacyCredentialQueryIsRejectedWithoutEchoOrRedirect() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            val dispatcher = dispatcher(FileShareState())
            val response = dispatcher.dispatch(
                LinkShareHttpRequest.from(
                    method = "GET",
                    rawUri = "/?pwd=canary-secret",
                    headers = linkShareHeadersOf("User-Agent" to USER_AGENT),
                    scheme = "https",
                )
            )

            assertEquals(400, response.statusCode)
            assertEquals("Legacy credential URL rejected", response.bodyText())
            assertEquals(null, response.header("Location"))
            assertFalse(response.headers.any { it.name.equals("Set-Cookie", ignoreCase = true) })
            assertFalse(response.bodyText().contains("canary-secret"))
        }
    }

    @Test
    fun browserHiddenFileAccessRedirectsToRoot() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withHiddenSharedFile { root, state, sessionToken ->
                val dispatcher = dispatcher(state)
                val response = dispatcher.dispatch(linkShareRequest(root, sessionToken, api = false))

                assertEquals(302, response.statusCode, response.bodyText())
                assertEquals("/", response.header("Location"))
            }
        }
    }

    @Test
    fun apiHiddenFileAccessRemainsForbidden() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withHiddenSharedFile { root, state, sessionToken ->
                val dispatcher = dispatcher(state)
                val response = dispatcher.dispatch(linkShareRequest(root, sessionToken, api = true))

                assertEquals(403, response.statusCode, response.bodyText())
                assertEquals("无权访问隐藏文件", response.bodyText())
            }
        }
    }

    @Test
    fun directHttpsCounterpartDoesNotRedirectBackToHttp() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            val state = FileShareState()
            val dispatcher = dispatcher(state).apply { configurePorts(httpPort = 1204, httpsPort = 1204) }
            val response = dispatcher.dispatch(
                LinkShareHttpRequest.from(
                    method = "GET",
                    rawUri = "/docs?download=1",
                    headers = linkShareHeadersOf("User-Agent" to USER_AGENT),
                    remoteHost = CLIENT_IP,
                    scheme = "https",
                    host = "127.0.0.1",
                    port = 1204,
                )
            )

            assertEquals(302, response.statusCode, response.bodyText())
            assertEquals("/", response.header("Location"))
        }
    }

    @Test
    fun autoApprovedRequestIsRecordedAsAuthorizedDeviceAndCanBeRejected() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withSharedDirectory { root, state ->
                state.files.add(root)
                state.updateLinkShareDefaults(allowHidden = false, allowUpload = true, files = listOf(root))
                state.updateAutoApprove(true)
                val dispatcher = dispatcher(state)

                val response = dispatcher.dispatch(rootRequest())

                assertEquals(302, response.statusCode, response.bodyText())
                assertTrue(state.pendingLinkShareDevices.isEmpty())
                assertTrue(state.authorizedLinkShareDevices.keys.any { device -> device.id == CLIENT_ID })
                assertEquals(true, state.getAuthorizedLinkShareDevice(CLIENT_ID)?.allowUpload)

                val authorizedDevice = state.authorizedLinkShareDevices.keys.first { device -> device.id == CLIENT_ID }
                assertTrue(state.rejectAuthorizedLinkShareDevice(authorizedDevice))
                assertTrue(state.rejectedLinkShareDevices.any { device -> device.id == CLIENT_ID })

                val rejectedResponse = dispatcher.dispatch(rootRequest(api = true))

                assertEquals(403, rejectedResponse.statusCode, rejectedResponse.bodyText())
            }
        }
    }

    @Test
    fun passwordAuthorizedRequestIsRecordedAsAuthorizedDevice() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withSharedDirectory { root, state ->
                state.files.add(root)
                state.updateLinkShareDefaults(allowHidden = false, files = listOf(root))
                state.updateConnectPassword(LINK_PASSWORD)
                val dispatcher = dispatcher(state)

                val response = dispatcher.dispatch(passwordAuthRequest(LINK_PASSWORD))

                assertEquals(302, response.statusCode, response.bodyText())
                assertEquals("/", response.header("Location"))
                assertTrue(state.pendingLinkShareDevices.isEmpty())
                assertTrue(state.authorizedLinkShareDevices.keys.any { device -> device.id == CLIENT_ID })
            }
        }
    }

    @Test
    fun passwordHeaderAndFormSharePerSourceAttemptBudget() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            val state = FileShareState().apply { updateConnectPassword(LINK_PASSWORD) }
            val dispatcher = dispatcher(state)
            val formAttempts = LINK_SHARE_PASSWORD_MAX_ATTEMPTS_PER_SOURCE / 2

            repeat(formAttempts) {
                assertEquals(401, dispatcher.dispatch(passwordAuthRequest("wrong-password")).statusCode)
            }
            repeat(LINK_SHARE_PASSWORD_MAX_ATTEMPTS_PER_SOURCE - formAttempts) {
                assertEquals(401, dispatcher.dispatch(passwordHeaderRequest("wrong-password")).statusCode)
            }

            val rejected = dispatcher.dispatch(passwordAuthRequest(LINK_PASSWORD))

            assertEquals(429, rejected.statusCode, rejected.bodyText())
            val retryAfterSeconds = rejected.header("Retry-After")?.toLongOrNull() ?: 0L
            assertTrue(retryAfterSeconds in 1L..60L)
            assertTrue(state.authorizedLinkShareDevices.isEmpty())
        }
    }

    @Test
    fun oversizedPasswordBodyIsRejectedBeforeAuthentication() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            val state = FileShareState().apply { updateConnectPassword(LINK_PASSWORD) }
            val body = ByteArray(64 * 1024) { 'a'.code.toByte() }
            val response = dispatcher(state).dispatch(
                LinkShareHttpRequest.from(
                    method = "POST",
                    rawUri = "/auth",
                    headers = linkShareHeadersOf(
                        "User-Agent" to USER_AGENT,
                        "Cookie" to "FolderSpanLinkShareClient=$CLIENT_ID",
                        "Content-Length" to body.size.toString(),
                    ),
                    remoteHost = CLIENT_IP,
                    scheme = "https",
                    body = LinkShareHttpRequestBody.Bytes(body),
                ),
            )

            assertEquals(413, response.statusCode, response.bodyText())
            assertTrue(state.authorizedLinkShareDevices.isEmpty())
        }
    }

    @Test
    fun maliciousPathsAndSymlinkTargetsStayOutsideAllShareSinks() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withSharedDirectory { root, state ->
                val outside = Files.createTempDirectory("link-share-outside").toFile()
                try {
                    Files.createSymbolicLink(
                        File(root.path, "escape").toPath(),
                        outside.toPath(),
                    )
                    val session = state.issueLinkShareSession(
                        clientId = CLIENT_ID,
                        fingerprint = ShareTokenFingerprint(clientIp = CLIENT_IP, userAgent = USER_AGENT),
                        allowHidden = false,
                        allowUpload = true,
                        files = listOf(root),
                    )
                    val dispatcher = dispatcher(state)

                    val traversalResponse = dispatcher.dispatch(
                        uploadCheckRequest(
                            root = root,
                            sessionToken = session.token,
                            fileName = "..%2Foutside.bin",
                        )
                    )
                    val symlinkUploadResponse = dispatcher.dispatch(
                        uploadChunkRequest(
                            root = root,
                            sessionToken = session.token,
                            fileName = "escape%2Fpwned.bin",
                            totalSize = 1,
                            start = 0,
                            chunk = byteArrayOf(1),
                        )
                    )
                    val symlinkDownloadResponse = dispatcher.dispatch(
                        sharedPathRequest(
                            root = root,
                            relativePath = "escape%2Fpwned.bin",
                            sessionToken = session.token,
                        )
                    )

                    assertTrue(
                        traversalResponse.statusCode in 400..499,
                        traversalResponse.bodyText(),
                    )
                    assertTrue(
                        symlinkUploadResponse.statusCode in 400..499,
                        symlinkUploadResponse.bodyText(),
                    )
                    assertTrue(
                        symlinkDownloadResponse.statusCode in 400..499,
                        symlinkDownloadResponse.bodyText(),
                    )
                    assertFalse(File(outside, "outside.bin").exists())
                    assertFalse(File(outside, "pwned.bin").exists())
                } finally {
                    outside.deleteRecursively()
                }
            }
        }
    }

    @Test
    fun expiredAndRevokedSessionsCannotReachSharedRoutes() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withSharedDirectory { root, state ->
                val expired = state.issueLinkShareSession(
                    clientId = CLIENT_ID,
                    fingerprint = ShareTokenFingerprint(clientIp = CLIENT_IP, userAgent = USER_AGENT),
                    allowHidden = false,
                    files = listOf(root),
                    nowMillis = 0L,
                )
                val dispatcher = dispatcher(state)

                val expiredResponse = dispatcher.dispatch(
                    sharedPathRequest(root, "", expired.token)
                )

                val active = state.issueLinkShareSession(
                    clientId = CLIENT_ID,
                    fingerprint = ShareTokenFingerprint(clientIp = CLIENT_IP, userAgent = USER_AGENT),
                    allowHidden = false,
                    files = listOf(root),
                )
                state.removeLinkShareSessionsForClient(CLIENT_ID)
                val revokedResponse = dispatcher.dispatch(
                    sharedPathRequest(root, "", active.token)
                )

                assertEquals(403, expiredResponse.statusCode, expiredResponse.bodyText())
                assertEquals(403, revokedResponse.statusCode, revokedResponse.bodyText())
            }
        }
    }

    @Test
    fun uploadCheckRequiresDeviceUploadPermissionAndAllowsOverride() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withSharedDirectory { root, state ->
                val session = state.issueLinkShareSession(
                    clientId = CLIENT_ID,
                    fingerprint = ShareTokenFingerprint(clientIp = CLIENT_IP, userAgent = USER_AGENT),
                    allowHidden = false,
                    allowUpload = false,
                    files = listOf(root),
                )
                val dispatcher = dispatcher(state)

                val deniedResponse = dispatcher.dispatch(uploadCheckRequest(root, session.token))

                assertEquals(403, deniedResponse.statusCode, deniedResponse.bodyText())
                assertEquals("未允许上传", deniedResponse.bodyText())

                val permissionResponse = dispatcher.dispatch(
                    uploadPermissionRequest(session.token),
                )
                assertEquals(202, permissionResponse.statusCode, permissionResponse.bodyText())
                assertTrue(state.approveLinkShareUploadDevice(CLIENT_ID))

                val allowedResponse = dispatcher.dispatch(uploadCheckRequest(root, session.token))

                assertEquals(200, allowedResponse.statusCode, allowedResponse.bodyText())
            }
        }
    }

    @Test
    fun uploadPermissionRequestDeduplicatesAndRespectsRejection() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withSharedDirectory { root, state ->
                val session = state.issueLinkShareSession(
                    clientId = CLIENT_ID,
                    fingerprint = ShareTokenFingerprint(clientIp = CLIENT_IP, userAgent = USER_AGENT),
                    allowHidden = false,
                    allowUpload = false,
                    files = listOf(root),
                )
                val dispatcher = dispatcher(state)

                val firstResponse = dispatcher.dispatch(uploadPermissionRequest(session.token))
                val secondResponse = dispatcher.dispatch(uploadPermissionRequest(session.token))

                assertEquals(202, firstResponse.statusCode, firstResponse.bodyText())
                assertEquals(202, secondResponse.statusCode, secondResponse.bodyText())
                assertEquals(1, state.pendingLinkShareUploadDevices.distinctBy { device -> device.id }.size)

                assertTrue(state.rejectLinkShareUploadDevice(CLIENT_ID))

                val rejectedResponse = dispatcher.dispatch(uploadPermissionRequest(session.token))

                assertEquals(403, rejectedResponse.statusCode, rejectedResponse.bodyText())
                assertEquals("上传权限请求已被拒绝", rejectedResponse.bodyText())
                assertTrue(state.pendingLinkShareUploadDevices.none { device -> device.id == CLIENT_ID })
            }
        }
    }

    @Test
    fun chunkedUploadWritesFileRanges() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withUploadSharedDirectory { root, state, sessionToken ->
                val dispatcher = dispatcher(state)
                val firstChunk = byteArrayOf(1, 2, 3)
                val secondChunk = byteArrayOf(4, 5)
                val totalSize = firstChunk.size + secondChunk.size

                val firstResponse = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = UPLOAD_FILE_NAME,
                        totalSize = totalSize,
                        start = 0,
                        chunk = firstChunk,
                    )
                )
                val secondResponse = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = UPLOAD_FILE_NAME,
                        totalSize = totalSize,
                        start = firstChunk.size.toLong(),
                        chunk = secondChunk,
                    )
                )

                assertEquals(200, firstResponse.statusCode, firstResponse.bodyText())
                assertEquals(200, secondResponse.statusCode, secondResponse.bodyText())
                assertContentEquals(
                    firstChunk + secondChunk,
                    File(root.path, UPLOAD_FILE_NAME).readBytes()
                )
            }
        }
    }

    @Test
    fun uploadSizeBudgetAcceptsExactLimitAndRejectsOneOverBeforeCreatingFile() =
        runBlocking(Dispatchers.IO) {
            withTestKoin {
                withUploadSharedDirectory { root, state, sessionToken ->
                    val dispatcher = dispatcher(
                        state = state,
                        maxDeclaredUploadBytes = 4L,
                    )
                    val acceptedName = "exact-limit.bin"
                    val rejectedName = "over-limit.bin"

                    val accepted = dispatcher.dispatch(
                        uploadChunkRequest(
                            root = root,
                            sessionToken = sessionToken,
                            fileName = acceptedName,
                            totalSize = 4,
                            start = 0L,
                            chunk = byteArrayOf(1, 2, 3, 4),
                        ),
                    )
                    val rejected = dispatcher.dispatch(
                        uploadChunkRequest(
                            root = root,
                            sessionToken = sessionToken,
                            fileName = rejectedName,
                            totalSize = 5,
                            start = 0L,
                            chunk = byteArrayOf(1),
                        ),
                    )

                    assertEquals(200, accepted.statusCode, accepted.bodyText())
                    assertContentEquals(
                        byteArrayOf(1, 2, 3, 4),
                        File(root.path, acceptedName).readBytes(),
                    )
                    assertEquals(413, rejected.statusCode, rejected.bodyText())
                    assertFalse(File(root.path, rejectedName).exists())
                }
            }
        }

    @Test
    fun uploadCancelOnlyRemovesTrackedPartialUpload() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withUploadSharedDirectory { root, state, sessionToken ->
                val dispatcher = dispatcher(state)
                val existingFile = File(root.path, "existing.bin").apply { writeBytes(byteArrayOf(9)) }

                val unrelatedCancelResponse = dispatcher.dispatch(
                    uploadCancelRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = existingFile.name,
                        totalSize = 10,
                    )
                )

                assertEquals(200, unrelatedCancelResponse.statusCode, unrelatedCancelResponse.bodyText())
                assertTrue(existingFile.exists(), "未登记的取消请求不应删除已有文件")

                val partialFileName = "partial.bin"
                val firstChunk = byteArrayOf(1, 2, 3)
                val uploadResponse = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = partialFileName,
                        totalSize = 5,
                        start = 0,
                        chunk = firstChunk,
                    )
                )
                val cancelResponse = dispatcher.dispatch(
                    uploadCancelRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = partialFileName,
                        totalSize = 5,
                    )
                )

                assertEquals(200, uploadResponse.statusCode, uploadResponse.bodyText())
                assertEquals(200, cancelResponse.statusCode, cancelResponse.bodyText())
                assertFalse(File(root.path, partialFileName).exists(), "已登记的未完成分片上传应被清理")
            }
        }
    }

    @Test
    fun noninitialRangeCannotOverwriteExistingFileWithoutOwnedUpload() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withUploadSharedDirectory { root, state, sessionToken ->
                val dispatcher = dispatcher(state)
                val existingFile = File(root.path, "existing-range.bin")
                    .apply { writeBytes(byteArrayOf(7, 7, 7)) }

                val response = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = existingFile.name,
                        totalSize = 3,
                        start = 1,
                        chunk = byteArrayOf(9, 9),
                    )
                )

                assertEquals(409, response.statusCode, response.bodyText())
                assertContentEquals(byteArrayOf(7, 7, 7), existingFile.readBytes())
            }
        }
    }

    @Test
    fun uploadContinuationAndCancelAreBoundToOwningSession() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withUploadSharedDirectory { root, state, ownerSessionToken ->
                val otherSession = state.issueLinkShareSession(
                    clientId = OTHER_CLIENT_ID,
                    fingerprint = ShareTokenFingerprint(clientIp = CLIENT_IP, userAgent = USER_AGENT),
                    allowHidden = false,
                    allowUpload = true,
                    files = listOf(root),
                )
                val dispatcher = dispatcher(state)
                val fileName = "owned-partial.bin"
                val firstChunk = byteArrayOf(1, 2, 3)
                val finalChunk = byteArrayOf(4, 5)

                val firstResponse = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = ownerSessionToken,
                        fileName = fileName,
                        totalSize = 5,
                        start = 0,
                        chunk = firstChunk,
                    )
                )
                val foreignRestart = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = otherSession.token,
                        clientId = OTHER_CLIENT_ID,
                        fileName = fileName,
                        totalSize = 5,
                        start = 0,
                        chunk = byteArrayOf(8),
                        overwrite = true,
                    )
                )
                val foreignContinuation = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = otherSession.token,
                        clientId = OTHER_CLIENT_ID,
                        fileName = fileName,
                        totalSize = 5,
                        start = firstChunk.size.toLong(),
                        chunk = finalChunk,
                    )
                )
                val foreignCancel = dispatcher.dispatch(
                    uploadCancelRequest(
                        root = root,
                        sessionToken = otherSession.token,
                        clientId = OTHER_CLIENT_ID,
                        fileName = fileName,
                        totalSize = 5,
                    )
                )

                assertEquals(200, firstResponse.statusCode, firstResponse.bodyText())
                assertEquals(409, foreignRestart.statusCode, foreignRestart.bodyText())
                assertEquals(409, foreignContinuation.statusCode, foreignContinuation.bodyText())
                assertEquals(200, foreignCancel.statusCode, foreignCancel.bodyText())
                assertFalse(File(root.path, fileName).exists())
                assertContentEquals(firstChunk, stagedUploadFile(root, UPLOAD_ID_A).readBytes())

                val ownerContinuation = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = ownerSessionToken,
                        fileName = fileName,
                        totalSize = 5,
                        start = firstChunk.size.toLong(),
                        chunk = finalChunk,
                    )
                )
                assertEquals(200, ownerContinuation.statusCode, ownerContinuation.bodyText())
                assertContentEquals(firstChunk + finalChunk, File(root.path, fileName).readBytes())
                assertFalse(stagedUploadFile(root, UPLOAD_ID_A).exists())
            }
        }
    }

    @Test
    fun replayedCancelCannotDeleteANewerUploadInTheSameSession() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withUploadSharedDirectory { root, state, sessionToken ->
                val dispatcher = dispatcher(state)
                val fileName = "cancel-replay.bin"

                val firstUpload = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = fileName,
                        totalSize = 5,
                        start = 0,
                        chunk = byteArrayOf(1, 2),
                        uploadId = UPLOAD_ID_A,
                    )
                )
                val firstCancel = dispatcher.dispatch(
                    uploadCancelRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = fileName,
                        totalSize = 5,
                        uploadId = UPLOAD_ID_A,
                    )
                )
                val secondUpload = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = fileName,
                        totalSize = 5,
                        start = 0,
                        chunk = byteArrayOf(7, 8),
                        uploadId = UPLOAD_ID_B,
                    )
                )
                val replayedCancel = dispatcher.dispatch(
                    uploadCancelRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = fileName,
                        totalSize = 5,
                        uploadId = UPLOAD_ID_A,
                    )
                )

                assertEquals(200, firstUpload.statusCode, firstUpload.bodyText())
                assertEquals(200, firstCancel.statusCode, firstCancel.bodyText())
                assertEquals(200, secondUpload.statusCode, secondUpload.bodyText())
                assertEquals(200, replayedCancel.statusCode, replayedCancel.bodyText())
                assertFalse(File(root.path, fileName).exists())
                assertContentEquals(byteArrayOf(7, 8), stagedUploadFile(root, UPLOAD_ID_B).readBytes())

                val completion = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = fileName,
                        totalSize = 5,
                        start = 2,
                        chunk = byteArrayOf(9, 10, 11),
                        uploadId = UPLOAD_ID_B,
                    )
                )
                assertEquals(200, completion.statusCode, completion.bodyText())
                assertContentEquals(byteArrayOf(7, 8, 9, 10, 11), File(root.path, fileName).readBytes())
                assertFalse(stagedUploadFile(root, UPLOAD_ID_B).exists())
            }
        }
    }

    @Test
    fun expiredUploadTransactionCannotDeleteItsPartialFile() = runBlocking(Dispatchers.IO) {
        withTestKoin {
            withUploadSharedDirectory { root, state, sessionToken ->
                var nowMs = 0L
                val dispatcher = dispatcher(state, nowMs = { nowMs })
                val fileName = "expired-partial.bin"
                val firstChunk = byteArrayOf(4, 5)

                val upload = dispatcher.dispatch(
                    uploadChunkRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = fileName,
                        totalSize = 5,
                        start = 0,
                        chunk = firstChunk,
                    )
                )
                nowMs = 31L * 60L * 1000L
                val expiredCancel = dispatcher.dispatch(
                    uploadCancelRequest(
                        root = root,
                        sessionToken = sessionToken,
                        fileName = fileName,
                        totalSize = 5,
                    )
                )

                assertEquals(200, upload.statusCode, upload.bodyText())
                assertEquals(200, expiredCancel.statusCode, expiredCancel.bodyText())
                assertFalse(File(root.path, fileName).exists())
                assertContentEquals(firstChunk, stagedUploadFile(root, UPLOAD_ID_A).readBytes())
            }
        }
    }

    private fun stagedUploadFile(root: FileSimpleInfo, uploadId: String): File =
        File(root.path, ".folderspan-download-$uploadId.part")

    private suspend fun withTestKoin(block: suspend () -> Unit) {
        stopKoin()
        startKoin {
            modules(
                module {
                    single { NotificationState() }
                }
            )
        }
        try {
            block()
        } finally {
            stopKoin()
        }
    }

    private suspend fun withSharedDirectory(
        block: suspend (root: FileSimpleInfo, state: FileShareState) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val tempRoot = Files.createTempDirectory("link-share-root").toFile()
        try {
            val root = FileSimpleInfo(
                name = tempRoot.name,
                isDirectory = true,
                isHidden = false,
                path = tempRoot.absolutePath,
                mineType = "",
                size = 0L,
                createdDate = 0L,
                updatedDate = 0L,
            )
            block(root, FileShareState())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private suspend fun withHiddenSharedFile(
        block: suspend (root: FileSimpleInfo, state: FileShareState, sessionToken: String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val tempRoot = Files.createTempDirectory("link-share-hidden-root").toFile()
        try {
            tempRoot.resolve(HIDDEN_FILE_NAME).writeText("secret")
            val root = FileSimpleInfo(
                name = tempRoot.name,
                isDirectory = true,
                isHidden = false,
                path = tempRoot.absolutePath,
                mineType = "",
                size = 0L,
                createdDate = 0L,
                updatedDate = 0L,
            )
            val state = FileShareState()
            val session = state.issueLinkShareSession(
                clientId = CLIENT_ID,
                fingerprint = ShareTokenFingerprint(clientIp = CLIENT_IP, userAgent = USER_AGENT),
                allowHidden = false,
                files = listOf(root),
            )
            block(root, state, session.token)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private suspend fun withUploadSharedDirectory(
        block: suspend (root: FileSimpleInfo, state: FileShareState, sessionToken: String) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val tempRoot = Files.createTempDirectory("link-share-upload-root").toFile()
        try {
            val root = FileSimpleInfo(
                name = tempRoot.name,
                isDirectory = true,
                isHidden = false,
                path = tempRoot.absolutePath,
                mineType = "",
                size = 0L,
                createdDate = 0L,
                updatedDate = 0L,
            )
            val state = FileShareState()
            state.updateAllowUpload(true)
            val session = state.issueLinkShareSession(
                clientId = CLIENT_ID,
                fingerprint = ShareTokenFingerprint(clientIp = CLIENT_IP, userAgent = USER_AGENT),
                allowHidden = false,
                files = listOf(root),
            )
            block(root, state, session.token)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun dispatcher(
        state: FileShareState,
        nowMs: (() -> Long)? = null,
        maxDeclaredUploadBytes: Long = NetworkSecurityDefaults.MAX_DECLARED_TRANSFER_BYTES,
    ): LinkShareRouteDispatcher {
        val fileResponder = object : LinkSharePlatformFileResponder {
            override suspend fun downloadLocalFile(
                filePath: String,
                request: LinkShareHttpRequest,
                secureDestination: com.folderspan.security.ContainedDestination?,
            ): LinkShareHttpResponse {
                return LinkShareHttpResponse.bytes(statusCode = 500)
            }
        }
        if (nowMs != null) {
            return LinkShareRouteDispatcher(
                fileShareState = state,
                platformFileResponder = fileResponder,
                nowMs = nowMs,
                maxDeclaredUploadBytes = maxDeclaredUploadBytes,
            )
        }
        return LinkShareRouteDispatcher(
            fileShareState = state,
            platformFileResponder = fileResponder,
            maxDeclaredUploadBytes = maxDeclaredUploadBytes,
        )
    }

    private fun linkShareRequest(
        root: FileSimpleInfo,
        sessionToken: String,
        api: Boolean,
    ): LinkShareHttpRequest {
        val headers = buildList {
            add("User-Agent" to USER_AGENT)
            add("X-FolderSpan-Link-Session" to sessionToken)
            add("Cookie" to "FolderSpanLinkShareClient=$CLIENT_ID; FolderSpanLinkShareSession=$sessionToken")
            if (api) add("X-API-Request" to "true")
        }
        return LinkShareHttpRequest.from(
            method = "GET",
            rawUri = "/${root.name}/$HIDDEN_FILE_NAME",
            headers = linkShareHeadersOf(*headers.toTypedArray()),
            remoteHost = CLIENT_IP,
            scheme = "https",
        )
    }

    private fun sharedPathRequest(
        root: FileSimpleInfo,
        relativePath: String,
        sessionToken: String,
    ): LinkShareHttpRequest {
        val suffix = relativePath.takeIf { item -> item.isNotBlank() }?.let { item -> "/$item" }.orEmpty()
        return LinkShareHttpRequest.from(
            method = "GET",
            rawUri = "/${root.name}$suffix",
            headers = linkShareHeadersOf(
                "User-Agent" to USER_AGENT,
                "X-FolderSpan-Link-Session" to sessionToken,
                "Cookie" to "FolderSpanLinkShareClient=$CLIENT_ID; FolderSpanLinkShareSession=$sessionToken",
                "X-API-Request" to "true",
            ),
            remoteHost = CLIENT_IP,
            scheme = "https",
        )
    }

    private fun rootRequest(
        clientId: String = CLIENT_ID,
        api: Boolean = false,
    ): LinkShareHttpRequest {
        val headers = buildList {
            add("User-Agent" to USER_AGENT)
            add("Cookie" to "FolderSpanLinkShareClient=$clientId")
            if (api) add("X-API-Request" to "true")
        }
        return LinkShareHttpRequest.from(
            method = "GET",
            rawUri = "/",
            headers = linkShareHeadersOf(*headers.toTypedArray()),
            remoteHost = CLIENT_IP,
            scheme = "https",
        )
    }

    private fun passwordAuthRequest(
        password: String,
        clientId: String = CLIENT_ID,
    ): LinkShareHttpRequest {
        val body = "pwd=$password&redirect=%2F".encodeToByteArray()
        return LinkShareHttpRequest.from(
            method = "POST",
            rawUri = "/auth",
            headers = linkShareHeadersOf(
                "User-Agent" to USER_AGENT,
                "Cookie" to "FolderSpanLinkShareClient=$clientId",
                "Content-Length" to body.size.toString(),
            ),
            remoteHost = CLIENT_IP,
            scheme = "https",
            body = LinkShareHttpRequestBody.Bytes(body),
        )
    }

    private fun passwordHeaderRequest(password: String): LinkShareHttpRequest {
        return LinkShareHttpRequest.from(
            method = "GET",
            rawUri = "/",
            headers = linkShareHeadersOf(
                "User-Agent" to USER_AGENT,
                "Cookie" to "FolderSpanLinkShareClient=$CLIENT_ID",
                LINK_SHARE_PASSWORD_HEADER to password,
                "X-API-Request" to "true",
            ),
            remoteHost = CLIENT_IP,
            scheme = "https",
        )
    }

    private fun uploadChunkRequest(
        root: FileSimpleInfo,
        sessionToken: String,
        fileName: String,
        totalSize: Int,
        start: Long,
        chunk: ByteArray,
        clientId: String = CLIENT_ID,
        overwrite: Boolean = false,
        uploadId: String = UPLOAD_ID_A,
    ): LinkShareHttpRequest {
        val endInclusive = start + chunk.size - 1
        return LinkShareHttpRequest.from(
            method = "POST",
            rawUri = "/api/share/upload?target=/${root.name}&relativePath=$fileName&type=file&size=$totalSize&overwrite=$overwrite",
            headers = linkShareHeadersOf(
                "User-Agent" to USER_AGENT,
                "X-FolderSpan-Link-Session" to sessionToken,
                "Cookie" to "FolderSpanLinkShareClient=$clientId; FolderSpanLinkShareSession=$sessionToken",
                "X-API-Request" to "true",
                LINK_SHARE_UPLOAD_ID_HEADER to uploadId,
                "Content-Length" to chunk.size.toString(),
                "Content-Range" to "bytes $start-$endInclusive/$totalSize",
            ),
            remoteHost = CLIENT_IP,
            scheme = "https",
            body = LinkShareHttpRequestBody.Bytes(chunk),
        )
    }

    private fun uploadCheckRequest(
        root: FileSimpleInfo,
        sessionToken: String,
        fileName: String = UPLOAD_FILE_NAME,
    ): LinkShareHttpRequest {
        return LinkShareHttpRequest.from(
            method = "GET",
            rawUri = "/api/share/upload-check?target=/${root.name}&relativePath=$fileName&type=file&size=0",
            headers = linkShareHeadersOf(
                "User-Agent" to USER_AGENT,
                "X-FolderSpan-Link-Session" to sessionToken,
                "Cookie" to "FolderSpanLinkShareClient=$CLIENT_ID; FolderSpanLinkShareSession=$sessionToken",
                "X-API-Request" to "true",
            ),
            remoteHost = CLIENT_IP,
            scheme = "https",
        )
    }

    private fun uploadPermissionRequest(sessionToken: String): LinkShareHttpRequest {
        return LinkShareHttpRequest.from(
            method = "POST",
            rawUri = "/api/share/upload-permission/request",
            headers = linkShareHeadersOf(
                "User-Agent" to USER_AGENT,
                "X-FolderSpan-Link-Session" to sessionToken,
                "Cookie" to "FolderSpanLinkShareClient=$CLIENT_ID; FolderSpanLinkShareSession=$sessionToken",
                "X-API-Request" to "true",
            ),
            remoteHost = CLIENT_IP,
            scheme = "https",
        )
    }

    private fun uploadCancelRequest(
        root: FileSimpleInfo,
        sessionToken: String,
        fileName: String,
        totalSize: Int,
        clientId: String = CLIENT_ID,
        uploadId: String = UPLOAD_ID_A,
    ): LinkShareHttpRequest {
        return LinkShareHttpRequest.from(
            method = "POST",
            rawUri = "/api/share/upload-cancel?target=/${root.name}&relativePath=$fileName&type=file&size=$totalSize",
            headers = linkShareHeadersOf(
                "User-Agent" to USER_AGENT,
                "X-FolderSpan-Link-Session" to sessionToken,
                "Cookie" to "FolderSpanLinkShareClient=$clientId; FolderSpanLinkShareSession=$sessionToken",
                "X-API-Request" to "true",
                LINK_SHARE_UPLOAD_ID_HEADER to uploadId,
            ),
            remoteHost = CLIENT_IP,
            scheme = "https",
        )
    }

    private fun LinkShareHttpResponse.bodyText(): String {
        return when (val responseBody = body) {
            is LinkShareHttpResponseBody.Bytes -> responseBody.bytes.decodeToString()
            LinkShareHttpResponseBody.Empty -> ""
            is LinkShareHttpResponseBody.Stream -> "<stream>"
        }
    }
}

private const val CLIENT_ID = "clienthidden0000"
private const val OTHER_CLIENT_ID = "clientother0000"
private const val CLIENT_IP = "127.0.0.1"
private const val USER_AGENT = "Mozilla/5.0"
private const val LINK_PASSWORD = "secret"
private const val UPLOAD_ID_A = "00112233445566778899aabbccddeeff"
private const val UPLOAD_ID_B = "ffeeddccbbaa99887766554433221100"
private const val HIDDEN_FILE_NAME = ".secret.txt"
private const val UPLOAD_FILE_NAME = "chunked.bin"
