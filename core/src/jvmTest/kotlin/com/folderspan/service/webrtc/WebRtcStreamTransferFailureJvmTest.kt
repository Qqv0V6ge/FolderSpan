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
import com.folderspan.service.path.DevicePathService
import com.folderspan.service.webrtc.controller.rpc.MultiPeerWebRtcControllerDeviceRpc
import com.folderspan.service.webrtc.models.WebRtcConnectionStatus
import com.folderspan.service.webrtc.models.WebRtcDataChannel
import com.folderspan.service.webrtc.models.WebRtcDataChannelState
import com.folderspan.service.webrtc.signaling.SignalingDevice
import com.folderspan.testing.grantTestAdministratorAccess
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DeviceTokenFingerprint
import com.folderspan.ui.state.file.DrawerBookmarkType
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import strings.AppStrings

class WebRtcStreamTransferFailureJvmTest {
    @Test
    fun downloadRemoteFileFailsFastWhenSenderCannotStartPayloadTransfer() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val fileService = DeviceFileService(certificateState) { "loopback-local" }
        val pathService = DevicePathService(certificateState) { "loopback-local" }
        val scope = CoroutineScope(SupervisorJob())
        val controller = TestWebRtcController(scope, fileService, pathService)
        try {
            val remoteId = "loopback-peer"
            val token = "loopback-token"
            certificateState.setDeviceTokenAndPermission(
                remoteId,
                token,
                1L,
                DeviceTokenFingerprint(deviceId = remoteId, clientIp = null, userAgent = null),
            )
            controller.setPeerAccessToken(remoteId, token)

            val directory = Files.createTempDirectory("webrtc-loopback")
            val sourcePath = directory.resolve("source.bin")
            Files.write(sourcePath, ByteArray(32) { index -> index.toByte() })
            val destPath = directory.resolve("dest.bin").absolutePathString()
            val source = FileUtils.getFile(FileAccessPermission.Allowed, sourcePath.absolutePathString()).getOrThrow()
                .withCopy(protocol = FileProtocol.Device, protocolId = remoteId)

            controller.attachLoopbackSession(
                remoteId = remoteId,
                channel = LoopbackDataChannel(label = "control"),
            )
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
            assertEquals(AppStrings.webrtc_receiver_not_ready, result.exceptionOrNull()?.message)
            assertFalse(Files.exists(directory.resolve("dest.bin")))
        } finally {
            scope.cancel()
        }
    }
}

private class TestWebRtcController(
    scope: CoroutineScope,
    fileService: DeviceFileService,
    pathService: DevicePathService,
) : MultiPeerWebRtcControllerDeviceRpc(
    scope = scope,
    fileService = fileService,
    pathService = pathService,
) {
    fun setPeerAccessToken(remoteId: String, token: String) {
        peerDeviceAuthTokens[remoteId] = token
    }

    fun attachLoopbackSession(
        remoteId: String,
        channel: WebRtcDataChannel,
    ): PeerSession {
        val session = PeerSession(SignalingDevice(id = remoteId, name = "Loopback"))
        session.status = WebRtcConnectionStatus.Connected
        session.connectRequested = true
        peerSessions[remoteId] = session
        attachDataChannel(
            session = session,
            channel = channel,
            generation = session.generation,
            origin = ChannelOrigin.Remote,
        )
        return session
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
            protocolAdapter = fileProtocolAdapter,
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
    ).also { database -> database.grantTestAdministratorAccess() }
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
