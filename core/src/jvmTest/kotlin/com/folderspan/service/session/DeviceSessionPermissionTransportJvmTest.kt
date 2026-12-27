package com.folderspan.service.session

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.cleanup.resolveDesktopApplicationDataDirectory
import com.folderspan.createSettings
import com.folderspan.data.file.FileFilterSort
import com.folderspan.data.file.FileFilterType
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.db.*
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.AuthenticationException
import com.folderspan.routes.RawHttpApiDispatcher
import com.folderspan.routes.RawHttpRequest
import com.folderspan.service.data.CreateFileRequest
import com.folderspan.service.data.GetFileByPathRequest
import com.folderspan.service.data.ListRequest
import com.folderspan.service.data.ReadFileLinesRequest
import com.folderspan.service.data.SerializableResult
import com.folderspan.service.file.DeviceDownloadPublication
import com.folderspan.service.file.DeviceDownloadPublicationState
import com.folderspan.service.file.DeviceDownloadTarget
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.path.DevicePathEntries
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.path.ScopedDirectoryChannel
import com.folderspan.service.path.ScopedDirectoryDeniedException
import com.folderspan.service.path.ScopedDirectoryPeer
import com.folderspan.service.path.ScopedDirectoryService
import com.folderspan.service.path.ScopedShareChannel
import com.folderspan.service.path.ScopedSharePeer
import com.folderspan.service.path.ScopedShareService
import com.folderspan.service.webrtc.WEB_RTC_DEVICE_SESSION_CHANNEL_LABEL
import com.folderspan.service.webrtc.WebRtcDeviceSessionByteChannel
import com.folderspan.service.webrtc.WebRtcDeviceSessionCarrierLimits
import com.folderspan.service.webrtc.models.WebRtcDataChannel
import com.folderspan.service.webrtc.models.WebRtcDataChannelState
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DeviceSharePathGrant
import com.folderspan.ui.state.device.DeviceSharePathScope
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.ProtoBufCodec
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.IOException
import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DeviceSessionPermissionTransportJvmTest {
    @Test fun scopedShareRequiresNegotiationAndReadsOnlyTheAdvertisedVirtualRoots() = runBlocking {
        PermissionFixture().use { fixture ->
            val certificates = fixture.certificates
            val token = fixture.shareToken
            certificates.addDeviceSessionTokenAndPermission("reader", token, 41L)
            val roots = DeviceSharePathScope(listOf(
                DeviceSharePathGrant(fixture.allowed.toString(), isDirectory = true, displayName = "folder"),
                DeviceSharePathGrant(fixture.allowedFile.toString(), isDirectory = false, displayName = "single"),
            ))
            val seen = mutableListOf<ScopedSharePeer>()
            ScopedShareService.handler = { peer, payload ->
                seen += peer
                payload
            }
            try {
                for (carrier in PermissionTestCarrier.entries) {
                    certificates.setDeviceSharePathScope(token, roots)
                    val session = ScopedShareSession()
                    assertTrue(session.bind("reader", token, certificates, false) { true })
                    try {
                        withShareRuntime(carrier, session, advertised = false) { clients ->
                            val legacy = ReadOnlyShareSessionAdapter(clients, clients, { true }, { true })
                            assertTrue(legacy.scopedRead == null)
                        }
                        withShareRuntime(carrier, session, advertised = true) { clients ->
                            var active = true
                            val adapter = ReadOnlyShareSessionAdapter(clients, clients, { active }, { true })
                            val channel = requireNotNull(adapter.scopedRead)
                            assertTrue(channel === adapter.scopedRead)
                            assertFailsWith<ScopedDirectoryDeniedException> { clients.exchange(byteArrayOf()) }
                            val payload = ByteArray(ScopedShareChannel.MAX_PAYLOAD_BYTES) { (it % 251).toByte() }
                            assertContentEquals(payload, channel.exchange(payload))
                            assertFailsWith<IllegalArgumentException> { channel.exchange(ByteArray(payload.size + 1)) }
                            val peer = seen.last()
                            val directory = peer.roots.single { it.isDirectory }
                            val file = peer.roots.single { !it.isDirectory }
                            assertEquals(fixture.allowed.toString(), directory.physicalPath)
                            assertEquals(fixture.allowedFile.toString(), file.physicalPath)
                            assertTrue(peer.allows(directory.virtualPath))
                            assertTrue(peer.allows(directory.virtualPath + "/allowed.txt"))
                            assertTrue(peer.allows(file.virtualPath))
                            assertFalse(peer.allows("/"))
                            assertFalse(peer.allows(file.virtualPath + "/child"))
                            assertFalse(peer.allows(directory.virtualPath + "/../outside"))
                            assertFalse(peer.allows(directory.virtualPath + "/escape/nested/secret.txt"))
                            assertFalse(peer.allows(file.physicalPath))
                            certificates.setDeviceSharePathScope(token, DeviceSharePathScope(roots.grants))
                            assertFalse(peer.active())
                            assertTrue(peer.roots.isEmpty())
                            certificates.setDeviceSharePathScope(token, roots)
                            assertFalse(peer.active())
                            assertFailsWith<ScopedDirectoryDeniedException> { channel.exchange(byteArrayOf()) }
                            active = false
                            assertTrue(adapter.scopedRead == null)
                            active = true
                            assertTrue(adapter.scopedRead == null)
                            assertFailsWith<ScopedDirectoryDeniedException> { channel.exchange(byteArrayOf()) }
                        }
                    } finally { session.close() }
                }
                assertEquals(2, seen.size)
                assertTrue(seen.first() !== seen.last())
            } finally { ScopedShareService.handler = null }
        }
    }

    @Test fun scopedShareRejectsOrdinaryDownloadOnlyAndUnregisteredSessionsAndRechecksReplies() = runBlocking {
        PermissionFixture().use { fixture ->
            val certificates = fixture.certificates
            val token = fixture.shareToken
            certificates.addDeviceSessionTokenAndPermission("reader", token, 41L)
            certificates.addDeviceSessionTokenAndPermission("reader", fixture.roleToken, 41L)
            val session = ScopedShareSession()
            val request = DeviceSessionControlRequest(1, DEVICE_SESSION_RPC_SCOPED_SHARE_READ)
            assertFalse(ScopedShareSession().bind("reader", token, certificates, false) { true })
            ScopedShareService.handler = { _, _ ->
                certificates.removeToken(token)
                byteArrayOf(1)
            }
            try {
                for ((credential, restricted) in listOf(fixture.roleToken to false, token to true)) {
                    val denied = ScopedShareSession()
                    assertFalse(denied.bind("reader", credential, certificates, restricted) { true })
                    assertEquals(DEVICE_SESSION_RPC_FORBIDDEN, denied.handle(request).status)
                }
                assertTrue(session.bind("reader", token, certificates, false) { true })
                val late = session.handle(request)
                assertEquals(DEVICE_SESSION_RPC_FORBIDDEN, late.status)
                assertTrue(late.payload.isEmpty())
                assertFalse(session.bind("reader", token, certificates, false) { true })
            } finally {
                session.close()
                ScopedShareService.handler = null
            }
        }
    }

    @Test fun scopedDirectoryProtocolEnforcesBothLimitsAndNeverFallsBack() = runBlocking {
        assertFalse(isDeviceSessionRpcAllowedBeforeAuthorization(DEVICE_SESSION_RPC_SCOPED_DIRECTORY))
        assertFalse(isDeviceShareSessionRpcAllowed(DEVICE_SESSION_RPC_SCOPED_DIRECTORY))
        val limit = ScopedDirectoryChannel.MAX_PAYLOAD_BYTES
        assertEquals(48 * 1024, limit)
        for (carrier in PermissionTestCarrier.entries) {
            val methods = mutableListOf<String>()
            var status = DEVICE_SESSION_RPC_NOT_FOUND
            val handler = DeviceSessionRequestHandler { request ->
                methods += request.method
                DeviceSessionControlResponse(request.requestId, status,
                    payload = if (status == DEVICE_SESSION_RPC_OK) ByteArray(limit + 1) else byteArrayOf())
            }
            withScopedSession(carrier, handler, enabled = false) { channel ->
                assertFailsWith<ScopedDirectoryDeniedException> { channel.exchange(byteArrayOf()) }
                assertTrue(methods.isEmpty())
            }
            lateinit var closed: ScopedDirectoryChannel
            withScopedSession(carrier, handler) { channel ->
                closed = channel
                assertFailsWith<IllegalArgumentException> { channel.exchange(ByteArray(limit + 1)) }
                assertTrue(methods.isEmpty())
                assertFailsWith<UnsupportedOperationException> { channel.exchange(byteArrayOf()) }
                for (denial in listOf(DEVICE_SESSION_RPC_UNAUTHORIZED, DEVICE_SESSION_RPC_FORBIDDEN)) {
                    status = denial
                    assertFailsWith<ScopedDirectoryDeniedException> { channel.exchange(byteArrayOf()) }
                }
                status = DEVICE_SESSION_RPC_OK
                assertFailsWith<IOException> { channel.exchange(byteArrayOf()) }
                assertEquals(List(4) { "ScopedDirectoryV1" }, methods)
            }
            assertFailsWith<IOException> { closed.exchange(byteArrayOf()) }
        }
    }

    @Test fun scopedDirectoryUsesOnePeerPerConnectionAndRechecksPathRoles() = runBlocking {
        PermissionFixture().use { fixture ->
            val certificates = fixture.certificates
            val limit = ScopedDirectoryChannel.MAX_PAYLOAD_BYTES
            val peers = mutableListOf<ScopedDirectoryPeer>()
            val payload = ByteArray(limit) { (it % 251).toByte() }
            try {
                for (carrier in PermissionTestCarrier.entries) {
                    val token = "session-${carrier.name}"
                    certificates.addDeviceSessionTokenAndPermission("device", token, 41L)
                    val session = ScopedDirectorySession()
                    session.bind("device", token, certificates, restricted = false) { true }
                    try {
                        withScopedSession(carrier, session) { channel ->
                            assertFailsWith<UnsupportedOperationException> { channel.exchange(byteArrayOf()) }
                            ScopedDirectoryService.handler = { peer, bytes ->
                                peers += peer
                                bytes
                            }
                            assertContentEquals(payload, channel.exchange(payload))
                            val peer = peers.last()
                            assertEquals("device", peer.deviceId)
                            assertTrue(peer.active())
                            assertTrue(peer.allows(fixture.allowedFile.toString(), write = false))
                            assertTrue(peer.allows(fixture.allowed.resolve("fresh").toString(), write = true))
                            assertFalse(peer.allows(fixture.protectedPath, write = false))
                            assertFalse(peer.allows(fixture.link.resolve("nested/secret.txt").toString(), write = false))
                            assertFalse(peer.allows(fixture.outside.toString(), write = false))
                            certificates.setDevicePermission("device", 42L)
                            assertFalse(peer.allows(fixture.allowedFile.toString(), write = false))
                            assertTrue(peer.allows(fixture.allowedFile.toString(), write = true))
                            assertContentEquals(byteArrayOf(), channel.exchange(byteArrayOf()))
                            assertTrue(peer === peers.last())
                            session.close()
                            assertFalse(peer.active())
                            assertFalse(peer.allows(fixture.allowedFile.toString(), write = true))
                            assertFailsWith<ScopedDirectoryDeniedException> { channel.exchange(byteArrayOf()) }
                        }
                    } finally {
                        session.close()
                        ScopedDirectoryService.handler = null
                    }
                }
                assertTrue(peers.first() !== peers.last())
            } finally {
                ScopedDirectoryService.handler = null
            }
        }
    }

    @Test fun scopedDirectoryRejectsRestrictedReboundAndRevokedSessionsAndSuppressesLateReplies() = runBlocking {
        PermissionFixture().use { fixture ->
            val certificates = fixture.certificates
            val token = fixture.roleToken
            certificates.addDeviceSessionTokenAndPermission("device", token, 41L)
            certificates.addDeviceSessionTokenAndPermission("device", fixture.shareToken, 41L)
            assertTrue(certificates.getDeviceSharePathScope(fixture.shareToken) != null)
            val request = DeviceSessionControlRequest(1, DEVICE_SESSION_RPC_SCOPED_DIRECTORY)
            val session = ScopedDirectorySession()
            var calls = 0
            try {
                ScopedDirectoryService.handler = { _, bytes -> calls++; bytes }
                assertEquals(DEVICE_SESSION_RPC_FORBIDDEN, session.handle(request).status)
                for ((id, credential, restricted) in listOf(
                    Triple("device", token, true),
                    Triple("other", token, false),
                    Triple("device", fixture.shareToken, false),
                    Triple("device", "missing", false),
                )) {
                    val denied = ScopedDirectorySession()
                    denied.bind(id, credential, certificates, restricted) { true }
                    assertEquals(DEVICE_SESSION_RPC_FORBIDDEN, denied.handle(request).status)
                    denied.close()
                }
                val rebound = ScopedDirectorySession()
                rebound.bind("device", token, certificates, false) { true }
                rebound.bind("device", token, certificates, false) { true }
                assertEquals(DEVICE_SESSION_RPC_FORBIDDEN, rebound.handle(request).status)
                var bound = true
                val changed = ScopedDirectorySession()
                changed.bind("device", token, certificates, false) { bound }
                bound = false
                assertEquals(DEVICE_SESSION_RPC_FORBIDDEN, changed.handle(request).status)
                bound = true
                assertEquals(DEVICE_SESSION_RPC_FORBIDDEN, changed.handle(request).status)
                session.bind("device", token, certificates, false) { true }
                val oversized = ByteArray(ScopedDirectoryChannel.MAX_PAYLOAD_BYTES + 1)
                assertEquals(DEVICE_SESSION_RPC_BAD_REQUEST, session.handle(request.copy(payload = oversized)).status)
                assertEquals(0, calls)
                ScopedDirectoryService.handler = null
                ScopedDirectoryService.handler = { _, _ -> oversized }
                val rejected = session.handle(request)
                assertEquals(DEVICE_SESSION_RPC_INTERNAL, rejected.status)
                assertTrue(rejected.payload.isEmpty())
                ScopedDirectoryService.handler = null
                ScopedDirectoryService.handler = { _, _ -> error("private handler details") }
                assertTrue(session.handle(request).errorMessage.isEmpty())
                ScopedDirectoryService.handler = null
                ScopedDirectoryService.handler = { _, _ ->
                    certificates.removeToken(token)
                    byteArrayOf(1)
                }
                val revoked = session.handle(request)
                assertEquals(DEVICE_SESSION_RPC_FORBIDDEN, revoked.status)
                assertTrue(revoked.payload.isEmpty())
            } finally {
                session.close()
                ScopedDirectoryService.handler = null
            }
        }
    }

    @Test fun authenticationAndPermissionFailuresRemainDistinctOnBothCarriers() = runBlocking {
        for (carrier in PermissionTestCarrier.entries) {
            for (status in listOf(DEVICE_SESSION_RPC_UNAUTHORIZED, DEVICE_SESSION_RPC_FORBIDDEN)) {
                withPermissionSession(carrier, DeviceSessionRequestHandler { request ->
                    DeviceSessionControlResponse(request.requestId, status, errorMessage = "denied")
                }) { peer ->
                    val result = peer.rpcResult<ListRequest, DevicePathEntries>(DEVICE_SESSION_RPC_LIST_PATH, ListRequest("/"))
                    if (status == DEVICE_SESSION_RPC_UNAUTHORIZED) assertIs<AuthenticationException>(result.exceptionOrNull())
                    else assertIs<AuthorityException>(result.exceptionOrNull())
                    assertEquals("denied", result.exceptionOrNull()?.message)
                }
            }
        }
    }

    @Test
    fun publicHttpDispatcherRejectsRetiredFileAndPathEndpoints() = runBlocking {
        val dispatcher = RawHttpApiDispatcher(settings = MapSettings())
        val requests = listOf(
            "/api/paths/list" to ProtoBufCodec.encode(ListRequest("/")),
            "/api/files/get-file-by-path" to ProtoBufCodec.encode(GetFileByPathRequest("/ordinary.txt")),
            "/api/files/create-file" to ProtoBufCodec.encode(CreateFileRequest(listOf("/new.txt"))),
        )
        for ((path, payload) in requests) {
            val response = dispatcher.dispatch(
                RawHttpRequest(
                    method = "POST",
                    path = path,
                    headers = mapOf("content-type" to "application/x-protobuf", "authorization" to "Bearer token"),
                    body = payload,
                ),
            )
            assertEquals(404, response.statusCode, path)
        }
    }

    @Test
    fun continuousSessionPreservesPermissionsAndBatchOrder() = runBlocking {
        verifyPermissionMatrix(PermissionTestCarrier.ContinuousBytes)
    }

    @Test
    fun webRtcByteAdapterPreservesPermissionsAndBatchOrder() = runBlocking {
        verifyPermissionMatrix(PermissionTestCarrier.FakeWebRtcDataChannel)
    }

    @Test fun unsupportedWriteCheckIsOptionalButPermissionDenialsRemainFatal() = runBlocking {
        for (status in listOf(DEVICE_SESSION_RPC_NOT_FOUND, DEVICE_SESSION_RPC_FORBIDDEN)) {
            var requests = 0
            withPermissionSession(PermissionTestCarrier.ContinuousBytes, DeviceSessionRequestHandler { request ->
                requests++
                DeviceSessionControlResponse(request.requestId, status, errorMessage = "CheckDirectoryWriteAccess")
            }) { peer ->
                val clients = createDeviceSessionClients(peer, com.folderspan.service.operation.HttpTransferStatus.default(),
                    com.folderspan.service.http.archive.FolderSpanArchiveStreamCapabilities.unsupported())
                val device = com.folderspan.data.main.device.Device("legacy", "Legacy", "/", mutableMapOf(), DeviceType.JVM, "token", fileClient = clients)
                try {
                    repeat(2) {
                        val access = device.files.checkDirectoryWriteAccess("/home/test")
                        if (status == DEVICE_SESSION_RPC_NOT_FOUND) {
                            assertTrue(access.isSuccess)
                            kotlin.test.assertNull(access.getOrThrow())
                        } else assertIs<AuthorityException>(access.exceptionOrNull())
                    }
                    assertEquals(if (status == DEVICE_SESSION_RPC_NOT_FOUND) 1 else 2, requests)
                } finally { clients.transferBudget.close() }
            }
        }
    }

    @Test fun supportedWriteCheckKeepsExplicitReadOnlyResultsAndRechecksPermissionChanges() = runBlocking {
        var writable = false
        withPermissionSession(PermissionTestCarrier.ContinuousBytes, DeviceSessionRequestHandler { request ->
            DeviceSessionControlResponse(request.requestId, DEVICE_SESSION_RPC_OK,
                ProtoBufCodec.encode(SerializableResult.success(writable)))
        }) { peer ->
            val clients = createDeviceSessionClients(peer, com.folderspan.service.operation.HttpTransferStatus.default(),
                com.folderspan.service.http.archive.FolderSpanArchiveStreamCapabilities.unsupported())
            val device = com.folderspan.data.main.device.Device("current", "Current", "/", mutableMapOf(), DeviceType.JVM, "token", fileClient = clients)
            try {
                assertEquals(false, device.files.checkDirectoryWriteAccess("/home/test").getOrThrow())
                writable = true
                assertEquals(true, device.files.checkDirectoryWriteAccess("/home/test").getOrThrow())
            } finally { clients.transferBudget.close() }
        }
    }

    @Test
    fun downloadPublicationIdentityAndCleanupRoundTripOnBothCarriers() = runBlocking {
        for (carrier in PermissionTestCarrier.entries) {
            PermissionFixture().use { fixture ->
                val stage = fixture.allowed.resolve(".folderspan-download-wire.part")
                val final = fixture.allowed.resolve("wire-published.bin")
                val initial = DeviceDownloadPublication(
                    fixture.allowed.absolutePathString(), stage.fileName.toString(), final.fileName.toString(), 0,
                    "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
                )
                withPermissionSession(carrier, fixture.handler(fixture.roleToken)) { peer ->
                    val client = createDeviceSessionClients(
                        peer, com.folderspan.service.operation.HttpTransferStatus.default(),
                        com.folderspan.service.http.archive.FolderSpanArchiveStreamCapabilities.unsupported(),
                    )
                    try {
                        assertTrue(client.supportsDownloadPublication())
                        val identity = client.createDownloadStage(initial).getOrThrow()
                        assertTrue(identity.isNotBlank())
                        val known = initial.copy(expectedIdentity = identity)
                        assertTrue(client.publishDownload(initial).isFailure)
                        assertTrue(Files.exists(stage))
                        assertEquals(DeviceDownloadPublicationState.Staged, client.verifyDownloadPublication(known).getOrThrow())
                        assertTrue(client.publishDownload(known).getOrThrow())
                        assertEquals(DeviceDownloadPublicationState.Published, client.verifyDownloadPublication(known).getOrThrow())
                        Files.writeString(stage, "unrelated")
                        assertTrue(client.discardDownloadStage(known).getOrThrow())
                        assertEquals("unrelated", Files.readString(stage))
                        assertEquals(0L, Files.size(final))
                    } finally {
                        client.transferBudget.close()
                    }
                }
                withPermissionSession(carrier, fixture.handler(fixture.deniedToken)) { peer ->
                    val result = peer.rpcResult<DeviceDownloadPublication, Boolean>(
                        DEVICE_SESSION_RPC_DISCARD_DOWNLOAD_STAGE, initial.copy(expectedIdentity = "wrong identity"),
                    )
                    assertIs<AuthorityException>(result.exceptionOrNull())
                    assertEquals("unrelated", Files.readString(stage))
                }
            }
        }
    }

    @Test
    fun downloadTargetProbeRequiresWriteAccessAndBoundDirectoryIdentity() = runBlocking<Unit> {
        PermissionFixture().use { fixture ->
            val directory = fixture.allowed.absolutePathString()
            val binding = fixture.files.bindDownloadDirectory(fixture.writeToken, directory)
            val target = DeviceDownloadTarget(directory, "allowed.txt", binding.identity)
            assertTrue(fixture.files.downloadTargetExists(fixture.writeToken, target))
            assertFalse(fixture.files.downloadTargetExists(fixture.writeToken, target.copy(fileName = "new.bin")))
            assertFailsWith<AuthorityException> { fixture.files.downloadTargetExists(fixture.deniedToken, target) }
            assertFailsWith<AuthorityException> {
                fixture.files.downloadTargetExists(fixture.writeToken, target.copy(fileName = "escape"))
            }
            assertFailsWith<IllegalArgumentException> {
                fixture.files.downloadTargetExists(fixture.writeToken, target.copy(fileName = "../outside"))
            }
            assertFailsWith<IllegalStateException> {
                fixture.files.downloadTargetExists(fixture.writeToken, target.copy(expectedDirectoryIdentity = "replacement"))
            }
        }
    }

    @Test
    fun runtimeDownloadStageCreatesOnlyTheBoundFileAndRequiresTheOriginalWritableDirectory() = runBlocking {
        PermissionFixture().use { fixture ->
            val directory = fixture.allowed.absolutePathString()
            val granted = fixture.files.bindDownloadDirectory(fixture.roleToken, directory)
            assertFailsWith<AuthorityException> { fixture.files.bindDownloadDirectory(fixture.deniedToken, directory) }
            val payload = "locally generated stage fixture".encodeToByteArray()
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(payload).toHexString()
            val request = DeviceDownloadPublication(
                directory, ".folderspan-download-runtime-fixture.part", "runtime-fixture.bin", payload.size.toLong(), hash,
                expectedDirectoryIdentity = granted.identity,
            )
            val stage = fixture.allowed.resolve(request.temporaryName)
            assertFailsWith<IllegalStateException> {
                fixture.files.writeDownloadStage(fixture.roleToken, request, flowOf(ByteArray(payload.size))) {}
            }
            assertFalse(Files.exists(stage))
            var acknowledged = 0
            val identity = fixture.files.writeDownloadStage(
                fixture.roleToken, request, flowOf(payload.copyOfRange(0, 5), payload.copyOfRange(5, payload.size)),
            ) { acknowledged += it }
            assertEquals(payload.size, acknowledged)
            assertContentEquals(payload, Files.readAllBytes(stage))
            val foreign = request.copy(expectedIdentity = identity, expectedDirectoryIdentity = "replacement")
            assertTrue(fixture.files.publishDownload(fixture.roleToken, foreign).isFailure)
            assertContentEquals(payload, Files.readAllBytes(stage))
            assertTrue(fixture.files.publishDownload(fixture.roleToken, request.copy(expectedIdentity = identity)).getOrThrow())
            assertFalse(Files.exists(stage))
            assertContentEquals(payload, Files.readAllBytes(fixture.allowed.resolve(request.finalName)))
        }
        assertContentEquals(byteArrayOf(0), SerializableResult.success(false).data)
        assertContentEquals(byteArrayOf(1), SerializableResult.success(true).data)
        assertContentEquals(byteArrayOf(0), SerializableResult.success(DeviceDownloadPublicationState.Published).data)
        assertContentEquals(byteArrayOf(1), SerializableResult.success(DeviceDownloadPublicationState.Staged).data)
        assertContentEquals(byteArrayOf(2), SerializableResult.success(DeviceDownloadPublicationState.Uncertain).data)
    }

    private suspend fun verifyPermissionMatrix(carrier: PermissionTestCarrier) {
        PermissionFixture().use { fixture ->
            assertFalse(
                fixture.certificates.checkPermission(
                    FileAccessPermission.Denied,
                    fixture.roleToken,
                    fixture.protectedPath,
                    "read",
                ),
                "敏感路径用例必须已有角色读取许可，才能验证敏感策略优先于角色",
            )
            withPermissionSession(carrier, fixture.handler(fixture.roleToken)) { client ->
                assertTrue(client.list(fixture.allowed.absolutePathString()).isSuccess)
                assertEquals("allowed.txt", client.file(fixture.allowedFile.absolutePathString()).getOrThrow().name)
                assertEquals(listOf("allowed"), client.lines(fixture.allowedFile.absolutePathString()).getOrThrow())
                for (path in listOf(fixture.outside, fixture.link.resolve("nested"))) {
                    assertIs<AuthorityException>(client.list(path.absolutePathString()).exceptionOrNull())
                }
                for (path in listOf(fixture.protectedPath, fixture.link.resolve("nested/secret.txt").absolutePathString())) {
                    assertIs<AuthorityException>(client.file(path).exceptionOrNull())
                    assertIs<AuthorityException>(client.lines(path).exceptionOrNull())
                }
                assertIs<AuthorityException>(client.list(fixture.protectedPath).exceptionOrNull())

                val first = fixture.allowed.resolve("first.txt")
                val denied = fixture.outside.resolve("denied.txt")
                val second = fixture.allowed.resolve("second.txt")
                val escaped = fixture.link.resolve("nested/escaped.txt")
                val batch = client.rpcResult<CreateFileRequest, List<SerializableResult>>(
                    DEVICE_SESSION_RPC_CREATE_FILES,
                    CreateFileRequest(listOf(first, denied, second, escaped).map { it.absolutePathString() }),
                ).toBooleanBatchResult().getOrThrow()
                assertEquals(4, batch.size)
                assertTrue(batch[0].getOrThrow())
                assertIs<AuthorityException>(batch[1].exceptionOrNull())
                assertTrue(batch[2].getOrThrow())
                assertIs<AuthorityException>(batch[3].exceptionOrNull())
                assertTrue(Files.exists(first))
                assertTrue(Files.exists(second))
                assertFalse(Files.exists(denied))
                assertFalse(Files.exists(fixture.outside.resolve("nested/escaped.txt")))
                assertEquals("secret", Files.readString(fixture.outside.resolve("nested/secret.txt")))
            }
            withPermissionSession(carrier, fixture.handler(fixture.deniedToken)) { client ->
                assertIs<AuthorityException>(client.list(fixture.allowed.absolutePathString()).exceptionOrNull())
                assertIs<AuthorityException>(client.file(fixture.allowedFile.absolutePathString()).exceptionOrNull())
            }
            withPermissionSession(carrier, fixture.handler(fixture.shareToken)) { client ->
                assertTrue(client.list("/allowed").isSuccess)
                assertIs<AuthorityException>(client.list("/allowed/escape/nested").exceptionOrNull())
                assertIs<AuthorityException>(client.list(fixture.parent.absolutePathString()).exceptionOrNull())
                assertIs<AuthorityException>(client.file(fixture.protectedPath).exceptionOrNull())
                assertIs<AuthorityException>(client.file(fixture.link.resolve("nested/secret.txt").absolutePathString()).exceptionOrNull())
                assertIs<AuthorityException>(client.lines(fixture.protectedPath).exceptionOrNull())
                assertIs<AuthorityException>(client.lines(fixture.link.resolve("nested/secret.txt").absolutePathString()).exceptionOrNull())
                val deniedWrite = fixture.allowed.resolve("share-write-denied.txt")
                val batch = client.rpcResult<CreateFileRequest, List<SerializableResult>>(
                    DEVICE_SESSION_RPC_CREATE_FILES,
                    CreateFileRequest(listOf(deniedWrite.absolutePathString())),
                ).toBooleanBatchResult().getOrThrow()
                assertIs<AuthorityException>(batch.single().exceptionOrNull())
                assertFalse(Files.exists(deniedWrite))
            }
        }
    }
}

private suspend fun DeviceSessionPeer.list(path: String): Result<DevicePathEntries> =
    rpcResult(DEVICE_SESSION_RPC_LIST_PATH, ListRequest(path))

private suspend fun DeviceSessionPeer.file(path: String): Result<FileSimpleInfo> =
    rpcResult(DEVICE_SESSION_RPC_GET_FILE_BY_PATH, GetFileByPathRequest(path))

private suspend fun DeviceSessionPeer.lines(path: String): Result<List<String>> =
    rpcResult(DEVICE_SESSION_RPC_READ_FILE_LINES, ReadFileLinesRequest(path))

private class PermissionFixture : AutoCloseable {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    private val database: FolderSpanDatabase
    val certificates: DeviceCertificateState
    private val paths: DevicePathService
    val files: DeviceFileService
    val roleToken = "permission-role-token"
    val writeToken = "permission-write-token"
    val deniedToken = "permission-denied-token"
    val shareToken = "permission-share-token"
    val parent = Files.createTempDirectory("session-permission-transport").toRealPath()
    val allowed = Files.createDirectory(parent.resolve("allowed"))
    val allowedFile = Files.writeString(allowed.resolve("allowed.txt"), "allowed")
    val outside = Files.createDirectories(parent.resolve("outside/nested")).parent
    val link = allowed.resolve("escape")
    val protectedPath = resolveDesktopApplicationDataDirectory().resolve("permission-transport-secret.db").toString()

    init {
        SettingsUtils.init(createSettings())
        FolderSpanDatabase.Schema.create(driver)
        DatabaseReady.markReady()
        database = permissionDatabase(driver)
        certificates = DeviceCertificateState(database)
        paths = DevicePathService(certificates) { "permission-test-device" }
        files = DeviceFileService(certificates) { "permission-test-device" }
        Files.writeString(outside.resolve("nested/secret.txt"), "secret")
        Files.createSymbolicLink(link, outside)
        database.deviceRoleQueries.insertWithId(41L, "权限回归角色", "权限回归", 0L)
        for ((index, path) in listOf(allowed.absolutePathString(), protectedPath).withIndex()) {
            val permissionId = 100L + index
            database.devicePermissionQueries.insertWithId(
                permissionId, path, true, true, true, true, true, 0L, "权限回归路径",
            )
            database.deviceRoleDevicePermissionQueries.insert(41L, permissionId)
        }
        certificates.setTokenPermission(roleToken, 41L)
        database.deviceRoleQueries.insertWithId(42L, "目标写入角色", "权限回归", 0L)
        database.devicePermissionQueries.insertWithId(
            102L, allowed.absolutePathString(), true, false, true, false, false, 0L, "仅写权限",
        )
        database.deviceRoleDevicePermissionQueries.insert(42L, 102L)
        certificates.setTokenPermission(writeToken, 42L)
        certificates.setTokenPermission(deniedToken, 99L)
        certificates.setTokenPermission(shareToken, 41L)
        certificates.setDeviceSharePathScope(
            shareToken,
            DeviceSharePathScope(
                listOf(
                    DeviceSharePathGrant(allowed.absolutePathString(), isDirectory = true),
                    DeviceSharePathGrant(protectedPath, isDirectory = false),
                ),
            ),
        )
    }

    // 测试适配层固定已授权 token，只连接真实服务与公共 Session 控制端点。
    // 不覆盖 DeviceSessionServer 的建连审批、Share RPC 白名单或 TLS/ICE；
    // Share 文件/写入调用刻意验证底层服务边界，即使上层已有更严格白名单也不能放行。
    fun handler(token: String) = DeviceSessionRequestHandler { request ->
        val value = when (request.method) {
            DEVICE_SESSION_RPC_LIST_PATH -> paths.list(token, ProtoBufCodec.decode(request.payload)).getOrThrow().let {
                SerializableResult.success(it)
            }
            DEVICE_SESSION_RPC_GET_FILE_BY_PATH -> files.getFileByPath(token, ProtoBufCodec.decode(request.payload)).getOrThrow().let {
                SerializableResult.success(it)
            }
            DEVICE_SESSION_RPC_READ_FILE_LINES -> files.readFileLines(token, ProtoBufCodec.decode(request.payload)).getOrThrow().let {
                SerializableResult.success(it)
            }
            DEVICE_SESSION_RPC_CREATE_FILES -> files.createFiles(token, ProtoBufCodec.decode(request.payload))
                .toSerializableBooleanBatchResult().getOrThrow().let { SerializableResult.success(it) }
            DEVICE_SESSION_RPC_DOWNLOAD_PUBLICATION_SUPPORTED -> SerializableResult.success(files.supportsDownloadPublication())
            DEVICE_SESSION_RPC_CREATE_DOWNLOAD_STAGE -> files.createDownloadStage(token, ProtoBufCodec.decode(request.payload))
                .getOrThrow().let { SerializableResult.success(it) }
            DEVICE_SESSION_RPC_PUBLISH_DOWNLOAD -> files.publishDownload(token, ProtoBufCodec.decode(request.payload))
                .getOrThrow().let { SerializableResult.success(it) }
            DEVICE_SESSION_RPC_VERIFY_DOWNLOAD_PUBLICATION -> files.verifyDownloadPublication(token, ProtoBufCodec.decode(request.payload))
                .getOrThrow().let { SerializableResult.success(it) }
            DEVICE_SESSION_RPC_DISCARD_DOWNLOAD_STAGE -> files.discardDownloadStage(token, ProtoBufCodec.decode(request.payload))
                .getOrThrow().let { SerializableResult.success(it) }
            else -> error("未配置测试方法：${request.method}")
        }
        DeviceSessionControlResponse(request.requestId, DEVICE_SESSION_RPC_OK, ProtoBufCodec.encode(value))
    }

    override fun close() {
        Files.deleteIfExists(link)
        parent.toFile().deleteRecursively()
        driver.close()
    }
}

private enum class PermissionTestCarrier { ContinuousBytes, FakeWebRtcDataChannel }

private suspend fun withShareRuntime(
    carrier: PermissionTestCarrier,
    handler: ScopedShareSession,
    advertised: Boolean,
    block: suspend (DeviceSessionClients) -> Unit,
) = withTimeout(15_000L) {
    coroutineScope {
        val (clientChannel, serverChannel) = permissionChannels(carrier, this)
        val plan = DeviceSessionWindowPlan(2 * 1024 * 1024, DEVICE_SESSION_MAX_PAYLOAD_BYTES, 2)
        val server = DeviceSessionPeer(
            DeviceSessionTransport(serverChannel, plan, plan, false), plan, DeviceSessionEndpointRole.Server,
        )
        server.setRequestHandler { request ->
            if (request.method == DEVICE_SESSION_RPC_CONNECT) {
                val response = DeviceSessionConnectResponse(
                    com.folderspan.service.data.DeviceConnectResponse(
                        connectType = DeviceConnectType.APPROVED,
                        token = "share-test",
                        authorizationMode = com.folderspan.service.data.DeviceConnectAuthorizationMode.STANDARD,
                    ),
                    maxFileStreams = 2, recommendedChunkBytes = DEVICE_SESSION_MAX_PAYLOAD_BYTES,
                    archiveCapabilities = com.folderspan.service.http.archive.FolderSpanArchiveStreamCapabilities.unsupported(),
                    supportsScopedShareRead = advertised,
                )
                DeviceSessionControlResponse(request.requestId, DEVICE_SESSION_RPC_OK, ProtoBufCodec.encode(response))
            } else handler.handle(request)
        }
        val serverJob = server.start(this)
        try {
            val runtime = DeviceSessionClientRuntimeLauncher.start(
                clientChannel, this, DeviceSessionClientAuthenticationContext("publisher") { peer ->
                    ProtoBufCodec.decode(peer.rpc(DEVICE_SESSION_RPC_CONNECT, byteArrayOf()).payload)
                }, sessionPlan = plan,
            )
            try { block(runtime.clients) }
            finally {
                runtime.clients.transferBudget.close()
                runtime.close()
                runtime.sessionJob.cancelAndJoin()
            }
        } finally {
            server.close()
            serverJob.cancelAndJoin()
        }
    }
}

private suspend fun withScopedSession(
    carrier: PermissionTestCarrier,
    handler: DeviceSessionRequestHandler,
    enabled: Boolean = true,
    block: suspend (ScopedDirectoryChannel) -> Unit,
) = withPermissionSession(carrier, handler) { peer ->
    val clients = createDeviceSessionClients(
        peer, com.folderspan.service.operation.HttpTransferStatus.default(),
        com.folderspan.service.http.archive.FolderSpanArchiveStreamCapabilities.unsupported(),
        scopedDirectoryAllowed = enabled,
    )
    try {
        block(clients)
    } finally {
        clients.transferBudget.close()
    }
}

private suspend fun withPermissionSession(
    carrier: PermissionTestCarrier,
    handler: DeviceSessionRequestHandler,
    block: suspend (DeviceSessionPeer) -> Unit,
) = withTimeout(15_000L) {
    coroutineScope {
        val (clientChannel, serverChannel) = permissionChannels(carrier, this)
        val plan = DeviceSessionWindowPlan(2 * 1024 * 1024, DEVICE_SESSION_MAX_PAYLOAD_BYTES, 2)
        val client = DeviceSessionPeer(DeviceSessionTransport(clientChannel, plan, plan, true), plan)
        val server = DeviceSessionPeer(
            DeviceSessionTransport(serverChannel, plan, plan, false), plan, DeviceSessionEndpointRole.Server,
        )
        server.setRequestHandler(handler)
        val clientJob = client.start(this)
        val serverJob = server.start(this)
        try {
            block(client)
        } finally {
            client.close()
            server.close()
            clientJob.cancelAndJoin()
            serverJob.cancelAndJoin()
        }
    }
}

private fun permissionChannels(
    carrier: PermissionTestCarrier,
    scope: CoroutineScope,
): Pair<DeviceSessionByteChannel, DeviceSessionByteChannel> {
    if (carrier == PermissionTestCarrier.ContinuousBytes) {
        val toServer = Channel<ByteArray>(64)
        val toClient = Channel<ByteArray>(64)
        return FragmentedPermissionChannel(toClient, toServer) to FragmentedPermissionChannel(toServer, toClient)
    }
    val client = PermissionDataChannel()
    val server = PermissionDataChannel()
    client.peer = server
    server.peer = client
    val limits = WebRtcDeviceSessionCarrierLimits(messageBytes = 128)
    return WebRtcDeviceSessionByteChannel(client, scope, limits) to WebRtcDeviceSessionByteChannel(server, scope, limits)
}

private class FragmentedPermissionChannel(
    private val incoming: Channel<ByteArray>,
    private val outgoing: Channel<ByteArray>,
) : DeviceSessionByteChannel {
    private var current = byteArrayOf()
    private var position = 0
    override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (position == current.size) {
            current = incoming.receiveCatching().getOrNull() ?: return -1
            position = 0
        }
        val count = minOf(3, length, current.size - position)
        current.copyInto(buffer, offset, position, position + count)
        position += count
        return count
    }
    override suspend fun write(buffer: ByteArray, offset: Int, length: Int) {
        outgoing.send(buffer.copyOfRange(offset, offset + length))
    }
    override suspend fun flush() = Unit
    override fun close() {
        outgoing.close()
    }
}

private class PermissionDataChannel : WebRtcDataChannel {
    private val incoming = Channel<ByteArray>(512)
    private val closeEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    var peer: PermissionDataChannel? = null
    private var open = true
    override val label = WEB_RTC_DEVICE_SESSION_CHANNEL_LABEL
    override val state get() = if (open) WebRtcDataChannelState.Open else WebRtcDataChannelState.Closed
    override val bufferedAmount = 0L
    override val onOpen: Flow<Unit> = emptyFlow()
    override val onClose = closeEvents.asSharedFlow()
    override val onMessage = incoming.receiveAsFlow()
    override fun send(data: ByteArray): Boolean {
        val target = peer?.takeIf { it.open } ?: return false
        return open && target.incoming.trySend(data.copyOf()).isSuccess
    }
    override fun close() {
        if (!open) return
        open = false
        incoming.close()
        closeEvents.tryEmit(Unit)
        peer?.close()
    }
}

private fun permissionDatabase(driver: JdbcSqliteDriver) = FolderSpanDatabase(
    driver = driver,
    DeviceAdapter = Device.Adapter(enumPermissionAdapter<DeviceType>()),
    DeviceConnectAdapter = DeviceConnect.Adapter(enumPermissionAdapter<DeviceConnectType>(), enumPermissionAdapter<DeviceCategory>()),
    FileBookmarkAdapter = FileBookmark.Adapter(enumPermissionAdapter<DrawerBookmarkType>(), enumPermissionAdapter<FileProtocol>()),
    FileFavoriteAdapter = FileFavorite.Adapter(enumPermissionAdapter<FileProtocol>()),
    FileRecentAdapter = FileRecent.Adapter(enumPermissionAdapter<FileProtocol>()),
    FileFilterAdapter = FileFilter.Adapter(enumPermissionAdapter<FileFilterType>(), permissionStringsAdapter),
    DeviceReceiveShareAdapter = DeviceReceiveShare.Adapter(enumPermissionAdapter<DeviceConnectType>()),
    FilePathPreferenceAdapter = FilePathPreference.Adapter(
        enumPermissionAdapter<FileProtocol>(), enumPermissionAdapter<FileFilterSort>(), permissionStringsAdapter,
    ),
)

private inline fun <reified T : Enum<T>> enumPermissionAdapter(): ColumnAdapter<T, String> =
    object : ColumnAdapter<T, String> {
        override fun decode(databaseValue: String): T = enumValueOf(databaseValue)
        override fun encode(value: T): String = value.name
    }

private val permissionStringsAdapter = object : ColumnAdapter<List<String>, String> {
    override fun decode(databaseValue: String): List<String> = databaseValue.split(',').filter(String::isNotEmpty)
    override fun encode(value: List<String>): String = value.joinToString(",")
}
