package com.folderspan.service.webrtc

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.folderspan.createSettings
import com.folderspan.data.file.FileFilterSort
import com.folderspan.data.file.FileFilterType
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.device.DeviceCategory
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.db.*
import com.folderspan.service.file.DeviceFileService
import com.folderspan.service.webrtc.controller.core.IncomingFileChunkWriter
import com.folderspan.service.webrtc.controller.core.WebRtcSessionBoundAccessToken
import com.folderspan.service.webrtc.controller.rpc.MultiPeerWebRtcControllerDeviceRpc
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.models.WebRtcDataChannel
import com.folderspan.service.webrtc.models.WebRtcDataChannelState
import com.folderspan.service.webrtc.signaling.SignalingDevice
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlEnvelope
import com.folderspan.service.webrtc.transfer.WebRtcFileStreamControlType
import com.folderspan.service.webrtc.transfer.decodeWebRtcFileStreamControlEnvelope
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.FileUtils
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.sync.withLock
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.absolutePathString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class WebRtcStreamTransferFailureJvmTest {
    @Test
    fun downloadRemoteFileFailsFastWhenLoopbackTransferOwnershipConflicts() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val fileService = DeviceFileService(certificateState) { "loopback-local" }
        val scope = CoroutineScope(SupervisorJob())
        val controller = TestWebRtcController(scope, fileService)
        try {
            val remoteId = "loopback-peer"
            val token = "loopback-token"
            certificateState.setTokenPermission(token, 1L)

            val directory = Files.createTempDirectory("webrtc-loopback").toRealPath()
            val sourcePath = directory.resolve("source.bin")
            Files.write(sourcePath, ByteArray(32) { index -> index.toByte() })
            val destPath = directory.resolve("dest.bin").absolutePathString()
            val source = FileUtils.getFile(sourcePath.absolutePathString()).getOrThrow()
                .withCopy(protocol = FileProtocol.Device, protocolId = remoteId)

            controller.attachLoopbackSession(
                remoteId = remoteId,
                channel = LoopbackDataChannel(label = "control"),
            )
            controller.setPeerAccessToken(remoteId, token)
            delay(50.milliseconds)

            val result = withTimeout(2_000.milliseconds) {
                controller.downloadPeerFileToLocal(
                    remoteId = remoteId,
                    source = source,
                    destPath = destPath,
                    requestId = "loopback-transfer",
                )
            }

            assertTrue(result.isFailure)
            assertEquals("传输 ID 已属于其他对端会话", result.exceptionOrNull()?.message)
            assertFalse(Files.exists(directory.resolve("dest.bin")))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun callerCancellationNotifiesAndCleansExactDownloadState() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val fileService = DeviceFileService(certificateState) { "cancel-download-local" }
        val scope = CoroutineScope(SupervisorJob())
        val controller = TestWebRtcController(scope, fileService)
        try {
            val remoteId = "cancel-download-peer"
            val transferId = "cancel-download-transfer"
            val token = "cancel-download-token"
            certificateState.setTokenPermission(token, 1L)

            val directory = Files.createTempDirectory("webrtc-cancel-download").toRealPath()
            val sourcePath = directory.resolve("source.bin")
            Files.write(sourcePath, ByteArray(32) { index -> index.toByte() })
            val source = FileUtils.getFile(sourcePath.absolutePathString()).getOrThrow()
                .withCopy(protocol = FileProtocol.Device, protocolId = remoteId)
            val channel = CancellationRecordingDataChannel(label = "control")
            val writer = CancellationCleanupWriter()

            controller.attachLoopbackSession(remoteId = remoteId, channel = channel)
            controller.setPeerAccessToken(remoteId, token)

            val download = async {
                controller.downloadPeerFileToLocal(
                    remoteId = remoteId,
                    source = source,
                    destPath = directory.resolve("dest.bin").absolutePathString(),
                    requestId = transferId,
                    writer = writer,
                )
            }
            channel.awaitControl(WebRtcFileStreamControlType.RequestSend, transferId)

            download.cancel(CancellationException("调用方取消下载"))
            download.join()
            val error = assertFailsWith<CancellationException> { download.await() }

            assertEquals("调用方取消下载", error.message)
            assertTrue(channel.hasControl(WebRtcFileStreamControlType.CancelTransfer, transferId))
            assertTrue(writer.cleanupRequested.get())
            assertTrue(writer.cleaned.get())
            assertFalse(controller.hasTransferArtifacts(transferId))
            assertFalse(controller.hasPendingDownloadState(remoteId, transferId))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun callerCancellationNotifiesAndCleansExactUploadState() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val fileService = DeviceFileService(certificateState) { "cancel-upload-local" }
        val scope = CoroutineScope(SupervisorJob())
        val controller = TestWebRtcController(scope, fileService)
        try {
            val remoteId = "cancel-upload-peer"
            val transferId = "cancel-upload-transfer"
            val token = "cancel-upload-token"
            certificateState.setTokenPermission(token, 1L)

            val directory = Files.createTempDirectory("webrtc-cancel-upload").toRealPath()
            val sourcePath = directory.resolve("source.bin")
            Files.write(sourcePath, ByteArray(32) { index -> index.toByte() })
            val source = FileUtils.getFile(sourcePath.absolutePathString()).getOrThrow()
            val channel = CancellationRecordingDataChannel(label = "control")

            controller.attachLoopbackSession(remoteId = remoteId, channel = channel)
            controller.setPeerAccessToken(remoteId, token)

            val upload = async {
                controller.uploadLocalFileToPeer(
                    remoteId = remoteId,
                    source = source,
                    destPath = "/remote/dest.bin",
                    requestId = transferId,
                )
            }
            channel.awaitControl(WebRtcFileStreamControlType.PrepareReceive, transferId)

            upload.cancel(CancellationException("调用方取消上传"))
            upload.join()
            val error = assertFailsWith<CancellationException> { upload.await() }

            assertEquals("调用方取消上传", error.message)
            assertTrue(channel.hasControl(WebRtcFileStreamControlType.CancelTransfer, transferId))
            assertFalse(controller.hasTransferArtifacts(transferId))
        } finally {
            scope.cancel()
        }
    }
}

private class TestWebRtcController(
    scope: CoroutineScope,
    fileService: DeviceFileService,
) : MultiPeerWebRtcControllerDeviceRpc(
    scope = scope,
    fileService = fileService,
) {
    suspend fun setPeerAccessToken(remoteId: String, token: String) {
        activeSignalingSessionId = "loopback-session"
        val session = peerSessions.getValue(remoteId)
        check(cachePeerAccessTokenForOwner(session.peerAccessTokenOwner(), token))
        issuedPeerAccessTokens[remoteId] = WebRtcSessionBoundAccessToken(
            remoteId = remoteId,
            signalingSessionId = activeSignalingSessionId,
            token = token,
            owner = session.peerAccessTokenOwner(),
        )
    }

    suspend fun hasTransferArtifacts(transferId: String): Boolean {
        if (getFileStreamTransferControl(transferId) != null) return true
        if (pendingFileStreamReadyMutex.withLock {
                pendingFileStreamReady.keys.any { key -> key.transferId == transferId }
            }
        ) {
            return true
        }
        if (pendingFileStreamPayloadReadyMutex.withLock {
                pendingFileStreamPayloadReady.keys.any { key -> key.transferId == transferId }
            }
        ) {
            return true
        }
        return pendingFileStreamResultMutex.withLock {
            pendingFileStreamResults.keys.any { key -> key.transferId == transferId }
        }
    }

    suspend fun hasPendingDownloadState(remoteId: String, transferId: String): Boolean {
        val session = peerSessions[remoteId] ?: return false
        return session.receiveMutex.withLock {
            session.receiveTransferBudget.isAdmitted(transferId) ||
                transferId in session.pendingIncomingFileTargets ||
                transferId in session.receiveTransfers
        }
    }

    fun attachLoopbackSession(
        remoteId: String,
        channel: WebRtcDataChannel,
    ): PeerSession {
        val remoteSignalingSessionId = "loopback-remote-session-000001"
        val session = ensureSession(
            remoteId = remoteId,
            incomingPeer = SignalingDevice(id = remoteId, name = "Loopback"),
        )
        session.remoteSignalingSessionId = remoteSignalingSessionId
        check(bindPeerAuthorization(session))
        session.status = WebRtcConnectionStatus.Connected
        session.connectRequested = true
        attachDataChannel(
            session = session,
            channel = channel,
            generation = session.generation,
            origin = ChannelOrigin.Remote,
        )
        check(session.primaryChannel() === channel)
        return session
    }
}

private class CancellationRecordingDataChannel(
    override val label: String,
) : WebRtcDataChannel {
    private val openFlow = MutableSharedFlow<Unit>(replay = 1)
    private val closeFlow = MutableSharedFlow<Unit>(replay = 1)
    private val messageFlow = MutableSharedFlow<ByteArray>(replay = 1)
    private val sentFrames = ConcurrentLinkedQueue<ByteArray>()

    override var state: WebRtcDataChannelState = WebRtcDataChannelState.Open
    override val bufferedAmount: Long = 0L
    override val onOpen: Flow<Unit> = openFlow
    override val onClose: Flow<Unit> = closeFlow
    override val onMessage: Flow<ByteArray> = messageFlow

    override fun send(data: ByteArray): Boolean {
        if (state != WebRtcDataChannelState.Open) return false
        sentFrames.add(data.copyOf())
        return true
    }

    override fun close() {
        if (state == WebRtcDataChannelState.Closed) return
        state = WebRtcDataChannelState.Closed
        closeFlow.tryEmit(Unit)
    }

    fun hasControl(type: WebRtcFileStreamControlType, transferId: String): Boolean {
        return sentFrames.asSequence()
            .mapNotNull(::decodeControlFrame)
            .any { envelope ->
                envelope.type == type && envelope.transferId == transferId
            }
    }

    suspend fun awaitControl(type: WebRtcFileStreamControlType, transferId: String) {
        withTimeout(2_000.milliseconds) {
            while (!hasControl(type, transferId)) {
                delay(10.milliseconds)
            }
        }
    }

    private fun decodeControlFrame(frame: ByteArray): WebRtcFileStreamControlEnvelope? {
        if (frame.firstOrNull() != FILE_STREAM_CONTROL_FRAME || frame.size <= 1) return null
        return runCatching {
            decodeWebRtcFileStreamControlEnvelope(frame.copyOfRange(1, frame.size))
        }.getOrNull()
    }

    private companion object {
        const val FILE_STREAM_CONTROL_FRAME: Byte = 6
    }
}

private class CancellationCleanupWriter : IncomingFileChunkWriter {
    val cleanupRequested = AtomicBoolean(false)
    val cleaned = AtomicBoolean(false)

    override suspend fun writeChunk(
        path: String,
        fileSize: Long,
        data: ByteArray,
        offset: Long,
    ): Result<Boolean> = Result.success(true)

    override fun requestCleanup(path: String) {
        cleanupRequested.set(true)
    }

    override fun cleanup(path: String) {
        cleaned.set(true)
    }
}

private class LoopbackDataChannel(
    override val label: String,
) : WebRtcDataChannel {
    private val openFlow = MutableSharedFlow<Unit>(replay = 1)
    private val closeFlow = MutableSharedFlow<Unit>(replay = 1)
    private val messageFlow = MutableSharedFlow<ByteArray>(replay = 16, extraBufferCapacity = 16)

    override var state: WebRtcDataChannelState = WebRtcDataChannelState.Open
    override val bufferedAmount: Long = 0L
    override val onOpen: Flow<Unit> = openFlow
    override val onClose: Flow<Unit> = closeFlow
    override val onMessage: Flow<ByteArray> = messageFlow

    override fun send(data: ByteArray): Boolean {
        return state == WebRtcDataChannelState.Open && messageFlow.tryEmit(data.copyOf())
    }

    override fun close() {
        if (state == WebRtcDataChannelState.Closed) return
        state = WebRtcDataChannelState.Closed
        closeFlow.tryEmit(Unit)
    }
}

private fun createInMemoryDatabase(): FolderSpanDatabase {
    SettingsUtils.init(createSettings())
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    FolderSpanDatabase.Schema.create(driver)
    DatabaseReady.markReady()

    return FolderSpanDatabase(
        driver = driver,
        DeviceAdapter = Device.Adapter(
            typeAdapter = deviceTypeAdapter,
        ),
        DeviceConnectAdapter = DeviceConnect.Adapter(
            connectionTypeAdapter = deviceConnectTypeAdapter,
            categoryAdapter = deviceCategoryAdapter,
        ),
        FileBookmarkAdapter = FileBookmark.Adapter(
            typeAdapter = drawerBookmarkTypeAdapter,
        ),
        FileFavoriteAdapter = FileFavorite.Adapter(
            protocolAdapter = fileProtocolAdapter,
        ),
        FileRecentAdapter = FileRecent.Adapter(
            protocolAdapter = fileProtocolAdapter,
        ),
        FileFilterAdapter = FileFilter.Adapter(
            typeAdapter = fileFilterTypeAdapter,
            extensionsAdapter = listOfStringsAdapter,
        ),
        DeviceReceiveShareAdapter = DeviceReceiveShare.Adapter(
            connectionTypeAdapter = deviceConnectTypeAdapter,
        ),
        FilePathPreferenceAdapter = FilePathPreference.Adapter(
            protocolAdapter = fileProtocolAdapter,
            sortAdapter = fileFilterSortAdapter,
            ignoreFilesAdapter = listOfStringsAdapter,
        ),
    )
}

private val deviceTypeAdapter = object : ColumnAdapter<DeviceType, String> {
    override fun decode(databaseValue: String): DeviceType = DeviceType.valueOf(databaseValue)
    override fun encode(value: DeviceType): String = value.name
}

private val deviceConnectTypeAdapter = object : ColumnAdapter<DeviceConnectType, String> {
    override fun decode(databaseValue: String): DeviceConnectType = DeviceConnectType.valueOf(databaseValue)
    override fun encode(value: DeviceConnectType): String = value.name
}

private val deviceCategoryAdapter = object : ColumnAdapter<DeviceCategory, String> {
    override fun decode(databaseValue: String): DeviceCategory = DeviceCategory.valueOf(databaseValue)
    override fun encode(value: DeviceCategory): String = value.name
}

private val drawerBookmarkTypeAdapter = object : ColumnAdapter<DrawerBookmarkType, String> {
    override fun decode(databaseValue: String): DrawerBookmarkType = DrawerBookmarkType.valueOf(databaseValue)
    override fun encode(value: DrawerBookmarkType): String = value.name
}

private val fileProtocolAdapter = object : ColumnAdapter<FileProtocol, String> {
    override fun decode(databaseValue: String): FileProtocol = FileProtocol.valueOf(databaseValue)
    override fun encode(value: FileProtocol): String = value.name
}

private val fileFilterTypeAdapter = object : ColumnAdapter<FileFilterType, String> {
    override fun decode(databaseValue: String): FileFilterType = FileFilterType.valueOf(databaseValue)
    override fun encode(value: FileFilterType): String = value.name
}

private val listOfStringsAdapter = object : ColumnAdapter<List<String>, String> {
    override fun decode(databaseValue: String): List<String> =
        databaseValue.split(",").map { item -> item.trim() }.filter { item -> item.isNotEmpty() }

    override fun encode(value: List<String>): String = value.joinToString(",")
}

private val fileFilterSortAdapter = object : ColumnAdapter<FileFilterSort, String> {
    override fun decode(databaseValue: String): FileFilterSort = FileFilterSort.valueOf(databaseValue)
    override fun encode(value: FileFilterSort): String = value.name
}
