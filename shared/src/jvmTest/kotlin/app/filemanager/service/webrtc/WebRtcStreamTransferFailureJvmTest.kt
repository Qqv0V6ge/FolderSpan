package app.filemanager.service.webrtc

import app.cash.sqldelight.ColumnAdapter
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.filemanager.createSettings
import app.filemanager.data.file.FileFilterSort
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.device.DeviceCategory
import app.filemanager.data.main.device.DeviceConnectType
import app.filemanager.data.main.device.DeviceType
import app.filemanager.db.Device
import app.filemanager.db.DeviceConnect
import app.filemanager.db.DeviceReceiveShare
import app.filemanager.db.FileBookmark
import app.filemanager.db.FileFavorite
import app.filemanager.db.FileFilter
import app.filemanager.db.FileManagerDatabase
import app.filemanager.db.FilePathPreference
import app.filemanager.db.FileRecent
import app.filemanager.db.ShareHistory
import app.filemanager.db.SyncTask
import app.filemanager.service.file.DeviceFileService
import app.filemanager.service.webrtc.controller.rpc.MultiPeerWebRtcControllerDeviceRpc
import app.filemanager.ui.state.device.DeviceCertificateState
import app.filemanager.ui.state.file.DrawerBookmarkType
import app.filemanager.ui.state.file.FileShareStatus
import app.filemanager.ui.state.main.SyncConflictPolicy
import app.filemanager.ui.state.main.SyncRunStatus
import app.filemanager.ui.state.main.SyncScheduleType
import app.filemanager.utils.DatabaseReady
import app.filemanager.utils.FileUtils
import app.filemanager.utils.SettingsUtils
import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class WebRtcStreamTransferFailureJvmTest {
    @Test
    fun downloadRemoteFileFailsFastWhenSenderCannotStartPayloadTransfer() = runBlocking {
        val database = createInMemoryDatabase()
        val certificateState = DeviceCertificateState(database)
        val fileService = DeviceFileService(certificateState) { "loopback-local" }
        val scope = CoroutineScope(SupervisorJob())
        val controller = TestWebRtcController(scope, fileService)
        try {
            val remoteId = "loopback-peer"
            val token = "loopback-token"
            certificateState.setTokenPermission(token, 1L)
            controller.setPeerAccessToken(remoteId, token)

            val directory = Files.createTempDirectory("webrtc-loopback")
            val sourcePath = directory.resolve("source.bin")
            Files.write(sourcePath, ByteArray(32) { index -> index.toByte() })
            val destPath = directory.resolve("dest.bin").absolutePathString()
            val source = FileUtils.getFile(sourcePath.absolutePathString()).getOrThrow()
                .withCopy(protocol = FileProtocol.Device, protocolId = remoteId)

            controller.attachLoopbackSession(
                remoteId = remoteId,
                channel = LoopbackDataChannel(label = "control"),
            )
            delay(50L)

            val result = withTimeout(2_000L) {
                controller.downloadPeerFileToLocal(
                    remoteId = remoteId,
                    source = source,
                    destPath = destPath,
                    requestId = "loopback-transfer",
                )
            }

            assertTrue(result.isFailure)
            assertEquals("目标设备连接未就绪", result.exceptionOrNull()?.message)
            assertFalse(Files.exists(directory.resolve("dest.bin")))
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
        if (state != WebRtcDataChannelState.Open) return false
        return messageFlow.tryEmit(data.copyOf())
    }

    override fun close() {
        if (state == WebRtcDataChannelState.Closed) return
        state = WebRtcDataChannelState.Closed
        closeFlow.tryEmit(Unit)
    }
}

private fun createInMemoryDatabase(): FileManagerDatabase {
    SettingsUtils.init(createSettings())
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    FileManagerDatabase.Schema.create(driver)
    DatabaseReady.markReady()

    return FileManagerDatabase(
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
        ShareHistoryAdapter = ShareHistory.Adapter(
            statusAdapter = fileShareStatusAdapter,
        ),
        SyncTaskAdapter = SyncTask.Adapter(
            sourceProtocolAdapter = fileProtocolAdapter,
            targetProtocolAdapter = fileProtocolAdapter,
            conflictPolicyAdapter = syncConflictPolicyAdapter,
            scheduleTypeAdapter = syncScheduleTypeAdapter,
            lastStatusAdapter = syncRunStatusAdapter,
        ),
        FilePathPreferenceAdapter = FilePathPreference.Adapter(
            protocolAdapter = fileProtocolAdapter,
            sortAdapter = fileFilterSortAdapter,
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

private val fileShareStatusAdapter = object : ColumnAdapter<FileShareStatus, String> {
    override fun decode(databaseValue: String): FileShareStatus = FileShareStatus.valueOf(databaseValue)
    override fun encode(value: FileShareStatus): String = value.name
}

private val syncConflictPolicyAdapter = object : ColumnAdapter<SyncConflictPolicy, String> {
    override fun decode(databaseValue: String): SyncConflictPolicy = SyncConflictPolicy.valueOf(databaseValue)
    override fun encode(value: SyncConflictPolicy): String = value.name
}

private val syncScheduleTypeAdapter = object : ColumnAdapter<SyncScheduleType, String> {
    override fun decode(databaseValue: String): SyncScheduleType = SyncScheduleType.valueOf(databaseValue)
    override fun encode(value: SyncScheduleType): String = value.name
}

private val syncRunStatusAdapter = object : ColumnAdapter<SyncRunStatus, String> {
    override fun decode(databaseValue: String): SyncRunStatus = SyncRunStatus.valueOf(databaseValue)
    override fun encode(value: SyncRunStatus): String = value.name
}

private val fileFilterSortAdapter = object : ColumnAdapter<FileFilterSort, String> {
    override fun decode(databaseValue: String): FileFilterSort = FileFilterSort.valueOf(databaseValue)
    override fun encode(value: FileFilterSort): String = value.name
}
