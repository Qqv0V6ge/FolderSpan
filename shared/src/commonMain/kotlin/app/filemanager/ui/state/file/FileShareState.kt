package app.filemanager.ui.state.file

import androidx.compose.runtime.*
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.share.SYSTEM_SHARE_DESK_ID
import app.filemanager.extensions.randomString
import app.filemanager.notification.NotificationFactoryConfig
import app.filemanager.notification.RequestNotificationDispatcher
import app.filemanager.notification.RequestNotificationFactory
import app.filemanager.notification.RequestNotificationKind
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.NetworkState
import app.filemanager.ui.state.main.NotificationState
import app.filemanager.utils.DeviceRequestLogUtils
import app.filemanager.utils.FileUtils
import app.filemanager.utils.SettingsUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

class FileShareState : KoinComponent {
    private val notificationState by inject<NotificationState>()
    private val deviceState by inject<DeviceState>()
    private val networkState by inject<NetworkState>()
    private val notificationConfig = NotificationFactoryConfig(
        showInBell = true,
        showInBanner = true,
        sendSystemNotification = true
    )
    val files = mutableStateListOf<FileSimpleInfo>()

    val checkedFiles = mutableStateListOf<FileSimpleInfo>()

    var incomingFiles by mutableStateOf<List<FileSimpleInfo>>(emptyList())
        private set

    fun updateIncomingFiles(files: List<FileSimpleInfo>) {
        incomingFiles = filterShareableFiles(files)
    }

    fun clearIncomingFiles() {
        incomingFiles = emptyList()
    }

    val sendFile = mutableStateMapOf<String, FileShareStatus>()
    val sendFileMessage = mutableStateMapOf<String, String>()

    private val _connectPassword: MutableStateFlow<String> = MutableStateFlow("")
    val connectPassword: StateFlow<String> = _connectPassword

    fun updateConnectPassword(
        value: String,
        clearRuntimeAuthorizations: Boolean = value.isNotEmpty(),
    ) {
        if (_connectPassword.value != value && clearRuntimeAuthorizations) {
            clearLinkShareRuntimeAuthorizations()
        }
        _connectPassword.value = value
    }

    // 已授权通过链接访问文件的设备
    // Map<设备id, Pair<是否允许访问隐藏文件, 分享文件列表>>
    val authorizedLinkShareDevices = mutableStateMapOf<Device, Pair<Boolean, List<FileSimpleInfo>>>()
    val linkShareSessions = mutableStateMapOf<String, LinkShareSession>()
    val linkShareTickets = mutableStateMapOf<String, LinkShareTicket>()

    fun authorizeLinkShareDevice(
        device: Device,
        allowHidden: Boolean,
        files: List<FileSimpleInfo>,
        revokeExistingSessions: Boolean = true,
    ) {
        removeAuthorizedLinkShareDevice(device.id, revokeExistingSessions)
        authorizedLinkShareDevices[device] = Pair(allowHidden, filterShareableFiles(files))
    }

    fun getAuthorizedLinkShareDevice(deviceId: String): Pair<Boolean, List<FileSimpleInfo>>? {
        return authorizedLinkShareDevices.entries
            .firstOrNull { item -> item.key.id == deviceId }
            ?.value
    }

    @OptIn(ExperimentalTime::class)
    fun issueLinkShareSession(
        clientId: String,
        fingerprint: ShareTokenFingerprint,
        allowHidden: Boolean,
        files: List<FileSimpleInfo>,
        nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): LinkShareSession {
        pruneExpiredLinkShareAccess(nowMillis)
        trimOldestLinkShareSessions()
        val session = LinkShareSession(
            token = 32.randomString(includeSpecial = false),
            clientId = clientId,
            fingerprint = fingerprint,
            allowHidden = allowHidden,
            files = filterShareableFiles(files),
            expiresAtMillis = nowMillis + LINK_SHARE_SESSION_TTL_MILLIS
        )
        linkShareSessions[session.token] = session
        return session
    }

    @OptIn(ExperimentalTime::class)
    fun resolveLinkShareSession(
        token: String?,
        clientId: String?,
        fingerprint: ShareTokenFingerprint,
        nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): LinkShareSession? {
        if (token.isNullOrBlank()) return null
        val session = linkShareSessions[token] ?: return null
        if (!session.matches(clientId, fingerprint, nowMillis)) {
            linkShareSessions.remove(token)
            return null
        }
        return session
    }

    @OptIn(ExperimentalTime::class)
    fun issueLinkShareTicket(
        allowHidden: Boolean,
        files: List<FileSimpleInfo>,
        nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): LinkShareTicket {
        pruneExpiredLinkShareAccess(nowMillis)
        trimOldestLinkShareTickets()
        val ticket = LinkShareTicket(
            token = 32.randomString(includeSpecial = false),
            allowHidden = allowHidden,
            files = filterShareableFiles(files),
            expiresAtMillis = nowMillis + LINK_SHARE_TICKET_TTL_MILLIS
        )
        linkShareTickets[ticket.token] = ticket
        return ticket
    }

    @OptIn(ExperimentalTime::class)
    fun consumeLinkShareTicket(
        token: String?,
        nowMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): LinkShareTicket? {
        if (token.isNullOrBlank()) return null
        val ticket = linkShareTickets.remove(token) ?: return null
        return ticket.takeIf { item -> nowMillis <= item.expiresAtMillis }
    }

    fun isRejectedLinkShareDevice(device: Device): Boolean {
        return rejectedLinkShareDevices.any { item -> item.id == device.id }
    }

    fun removeAuthorizedLinkShareDevice(
        deviceId: String,
        revokeExistingSessions: Boolean = true,
    ): Boolean {
        val devices = authorizedLinkShareDevices.keys.filter { item -> item.id == deviceId }
        devices.forEach { item -> authorizedLinkShareDevices.remove(item) }
        if (revokeExistingSessions) {
            removeLinkShareSessionsForClient(deviceId)
        }
        return devices.isNotEmpty()
    }

    fun rejectAuthorizedLinkShareDevice(device: Device): Boolean {
        val removedAuthorized = removeAuthorizedLinkShareDevice(device.id)
        addRejectedLinkShareDevice(device)
        return removedAuthorized
    }

    fun addRejectedLinkShareDevice(device: Device) {
        if (rejectedLinkShareDevices.none { item -> item.id == device.id }) {
            rejectedLinkShareDevices.add(device)
        }
    }

    fun removeRejectedLinkShareDevice(deviceId: String) {
        rejectedLinkShareDevices.removeAll { item -> item.id == deviceId }
    }

    fun filterShareableFiles(files: Iterable<FileSimpleInfo>): List<FileSimpleInfo> {
        return filterLinkShareableFiles(files, ::resolveLinkShareDisk)
    }

    fun isLinkShareFileAllowed(file: FileSimpleInfo): Boolean {
        return isLinkShareDiskAllowed(resolveLinkShareDisk(file))
    }

    fun resolveLinkShareDisk(file: FileSimpleInfo): DiskBase? {
        return when (file.protocol) {
            FileProtocol.Local -> Local()
            FileProtocol.Device -> deviceState.resolveConnectedDevice(file.protocolId)
            FileProtocol.Share -> {
                if (file.protocolId == SYSTEM_SHARE_DESK_ID) {
                    Local()
                } else {
                    deviceState.shares.firstOrNull { item -> item.id == file.protocolId }
                }
            }

            FileProtocol.Network -> networkState.networks
                .firstOrNull { item -> item.protocolId == file.protocolId }
        }
    }

    // 等待授权通过链接访问文件的设备
    val pendingLinkShareDevices = mutableStateListOf<Device>()

    // 被拒绝通过链接访问文件的设备
    val rejectedLinkShareDevices = mutableStateListOf<Device>()

    @OptIn(ExperimentalTime::class)
    fun addPendingLinkShareDevice(
        device: Device,
        config: NotificationFactoryConfig = notificationConfig
    ) {
        if (pendingLinkShareDevices.any { item -> item.id == device.id }) return
        pendingLinkShareDevices.add(device)
        val bundle = RequestNotificationFactory.buildLinkShareNotification(
            deviceId = device.id,
            deviceName = device.name,
            timestamp = Clock.System.now().toEpochMilliseconds(),
            config = config
        )
        RequestNotificationDispatcher.post(notificationState, bundle)
    }

    fun approveLinkShareDevice(deviceId: String) {
        val device = pendingLinkShareDevices.firstOrNull { item -> item.id == deviceId } ?: return
        val defaults = resolveLinkShareDefaults()
        pendingLinkShareDevices.removeAll { item -> item.id == deviceId }
        authorizeLinkShareDevice(device, defaults.allowHidden, defaults.files)
        clearLinkShareRequestNotification(deviceId)
    }

    fun rejectLinkShareDevice(deviceId: String) {
        val device = pendingLinkShareDevices.firstOrNull { item -> item.id == deviceId }
        removeAuthorizedLinkShareDevice(deviceId)
        pendingLinkShareDevices.removeAll { item -> item.id == deviceId }
        removeLinkShareSessionsForClient(deviceId)
        if (device != null) {
            addRejectedLinkShareDevice(device)
        }
        clearLinkShareRequestNotification(deviceId)
    }

    fun removePendingLinkShareDevices(devices: Collection<Device>) {
        devices.forEach { item -> removePendingLinkShareDevice(item.id) }
    }

    fun removePendingLinkShareDevices(predicate: (Device) -> Boolean) {
        val toRemove = pendingLinkShareDevices.filter(predicate)
        removePendingLinkShareDevices(toRemove)
    }

    fun removePendingLinkShareDevice(deviceId: String) {
        pendingLinkShareDevices.removeAll { item -> item.id == deviceId }
        clearLinkShareRequestNotification(deviceId)
    }

    fun clearPendingLinkShareDevices() {
        val ids = pendingLinkShareDevices.map { item -> item.id }
        pendingLinkShareDevices.clear()
        ids.forEach { item -> clearLinkShareRequestNotification(item) }
    }

    fun removeLinkShareSessionsForClient(clientId: String) {
        linkShareSessions.entries.removeAll { item -> item.value.clientId == clientId }
    }

    fun clearLinkShareRuntimeAuthorizations() {
        authorizedLinkShareDevices.clear()
        clearPendingLinkShareDevices()
        rejectedLinkShareDevices.clear()
        linkShareSessions.clear()
        linkShareTickets.clear()
    }

    fun hasLinkShareRuntimeAuthorizations(): Boolean {
        return authorizedLinkShareDevices.isNotEmpty() ||
            pendingLinkShareDevices.isNotEmpty() ||
            rejectedLinkShareDevices.isNotEmpty() ||
            linkShareSessions.isNotEmpty() ||
            linkShareTickets.isNotEmpty()
    }

    private fun pruneExpiredLinkShareAccess(nowMillis: Long) {
        linkShareSessions.entries.removeAll { item -> nowMillis > item.value.expiresAtMillis }
        linkShareTickets.entries.removeAll { item -> nowMillis > item.value.expiresAtMillis }
    }

    private fun trimOldestLinkShareSessions() {
        if (linkShareSessions.size < MAX_LINK_SHARE_SESSIONS) return
        val removeCount = linkShareSessions.size - MAX_LINK_SHARE_SESSIONS + 1
        linkShareSessions.entries
            .sortedBy { item -> item.value.expiresAtMillis }
            .take(removeCount)
            .forEach { item -> linkShareSessions.remove(item.key) }
    }

    private fun trimOldestLinkShareTickets() {
        if (linkShareTickets.size < MAX_LINK_SHARE_TICKETS) return
        val removeCount = linkShareTickets.size - MAX_LINK_SHARE_TICKETS + 1
        linkShareTickets.entries
            .sortedBy { item -> item.value.expiresAtMillis }
            .take(removeCount)
            .forEach { item -> linkShareTickets.remove(item.key) }
    }

    // 已授权通过设备访问文件的设备
    // Map<设备id, Pair<是否允许访问隐藏文件, 分享文件列表>>
    val shareToDevices = mutableStateMapOf<String, Pair<Boolean, List<FileSimpleInfo>>>()

    // 链接分享默认授权配置只在新授权时快照，避免设置变更覆盖已授权客户端。
    var linkShareDefaults by mutableStateOf<LinkShareDefaults?>(null)
        private set

    fun updateLinkShareDefaults(allowHidden: Boolean, files: List<FileSimpleInfo>) {
        linkShareDefaults = LinkShareDefaults(allowHidden, filterShareableFiles(files))
    }

    fun resolveLinkShareDefaults(): LinkShareDefaults {
        val current = linkShareDefaults
        return if (current != null) {
            LinkShareDefaults(current.allowHidden, filterShareableFiles(current.files))
        } else {
            LinkShareDefaults(SettingsUtils.easyFileShare.getHideFile(), filterShareableFiles(files))
        }
    }

    // Map<token, 设备信息及指纹>
    val deviceToken = mutableStateMapOf<String, ShareDeviceToken>()

    // Map<设备id, 请求日志管理器>
    val deviceRequestLog = mutableStateMapOf<Device, DeviceRequestLogUtils>()

    private val _autoApprove: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val autoApprove: StateFlow<Boolean> = _autoApprove
    fun updateAutoApprove(value: Boolean) {
        _autoApprove.value = value
    }

    private val _allowUpload: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val allowUpload: StateFlow<Boolean> = _allowUpload
    fun updateAllowUpload(value: Boolean) {
        _allowUpload.value = value
    }

    // HTTP服务运行状态
    private val _isHttpServerRunning: MutableStateFlow<Boolean> = MutableStateFlow(false)
    val isHttpServerRunning: StateFlow<Boolean> = _isHttpServerRunning
    fun updateHttpServerRunning(isRunning: Boolean) {
        _isHttpServerRunning.value = isRunning
    }

    suspend fun initializeEasyShareIfNeeded(): Boolean {
        if (!SettingsUtils.easyFileShare.isAutoStart() || SettingsUtils.easyFileShare.getSharePaths().isEmpty()) {
            updateHttpServerRunning(false)
            files.clear()
            checkedFiles.clear()
            updateConnectPassword("")
            return false
        }

        val defaultShareFiles = withContext(Dispatchers.Default) {
            SettingsUtils.easyFileShare.getSharePaths()
                .mapNotNull { path -> FileUtils.getFile(path).getOrNull() }
                .distinctBy { item -> item.path }
        }
        files.apply {
            clear()
            addAll(defaultShareFiles)
        }
        checkedFiles.apply {
            clear()
            addAll(defaultShareFiles)
        }

        updateAutoApprove(SettingsUtils.easyFileShare.getAutoApprove())
        updateAllowUpload(SettingsUtils.easyFileShare.getAllowUpload())

        if (SettingsUtils.easyFileShare.getPasswordAccess()) {
            updateConnectPassword(6.randomString(includeSpecial = false))
        } else {
            updateConnectPassword("")
        }

        val hasFiles = defaultShareFiles.isNotEmpty()
        if (!hasFiles) {
            updateHttpServerRunning(false)
        }
        return hasFiles
    }

    private fun clearLinkShareRequestNotification(deviceId: String) {
        val requestId = RequestNotificationFactory.requestId(RequestNotificationKind.LinkShare, deviceId)
        RequestNotificationDispatcher.remove(notificationState, requestId)
    }
}

data class ShareDeviceToken(
    val deviceId: String,
    val fingerprint: ShareTokenFingerprint
)

data class LinkShareAuthorization(
    val allowHidden: Boolean,
    val files: List<FileSimpleInfo>
)

data class LinkShareSession(
    val token: String,
    val clientId: String,
    val fingerprint: ShareTokenFingerprint,
    val allowHidden: Boolean,
    val files: List<FileSimpleInfo>,
    val expiresAtMillis: Long,
) {
    fun authorization(): LinkShareAuthorization {
        return LinkShareAuthorization(allowHidden, files)
    }

    fun matches(clientId: String?, fingerprint: ShareTokenFingerprint, nowMillis: Long): Boolean {
        if (nowMillis > expiresAtMillis) return false
        if (clientId != null && clientId != this.clientId) return false
        return this.fingerprint.matches(fingerprint)
    }
}

data class LinkShareTicket(
    val token: String,
    val allowHidden: Boolean,
    val files: List<FileSimpleInfo>,
    val expiresAtMillis: Long,
) {
    fun authorization(): LinkShareAuthorization {
        return LinkShareAuthorization(allowHidden, files)
    }
}

data class ShareTokenFingerprint(
    val clientIp: String?,
    val userAgent: String?
) {
    fun matches(other: ShareTokenFingerprint?): Boolean {
        if (other == null) return false
        val expectedIp = clientIp.normalizedClientIp()
        val actualIp = other.clientIp.normalizedClientIp()
        if (expectedIp.isNullOrBlank() || actualIp.isNullOrBlank() || expectedIp != actualIp) {
            return false
        }
        val expectedUserAgent = userAgent?.trim()
        val actualUserAgent = other.userAgent?.trim()
        if (expectedUserAgent.isNullOrBlank() || actualUserAgent.isNullOrBlank() || expectedUserAgent != actualUserAgent) {
            return false
        }
        return true
    }

    private fun String?.normalizedClientIp(): String? {
        val value = this
            ?.trim()
            ?.removePrefix("[")
            ?.removeSuffix("]")
            ?.substringBefore('%')
            ?.lowercase()
            ?: return null
        return value.removePrefix("::ffff:")
    }
}

data class LinkShareDefaults(
    val allowHidden: Boolean,
    val files: List<FileSimpleInfo>
)

private const val LINK_SHARE_SESSION_TTL_MILLIS = 12L * 60L * 60L * 1000L
private const val LINK_SHARE_TICKET_TTL_MILLIS = 10L * 60L * 1000L
private const val MAX_LINK_SHARE_SESSIONS = 64
private const val MAX_LINK_SHARE_TICKETS = 64

internal fun filterLinkShareableFiles(
    files: Iterable<FileSimpleInfo>,
    resolveDisk: (FileSimpleInfo) -> DiskBase?,
): List<FileSimpleInfo> {
    return files.filter { file -> isLinkShareDiskAllowed(resolveDisk(file)) }
}

internal fun isLinkShareDiskAllowed(disk: DiskBase?): Boolean {
    return disk?.menuPermission?.share == true
}


/**
 * 表示文件共享的状态。
 */
@Serializable
enum class FileShareStatus {
    /** 文件正在传输中 */
    SENDING,

    /** 文件共享被拒绝 */
    REJECTED,

    /** 文件共享发生错误 */
    ERROR,

    /** 文件共享已同意 */
    COMPLETED,

    /** 文件共享等待中 */
    WAITING
}

/**
 * 表示文件共享的状态类型。
 * 用于定义文件共享操作的当前状态。
 */
enum class FileShareLikeCategory {
    /**
     * 表示文件共享过程中的等待状态。
     * 此状态下操作可能尚未开始或正在排队中。
     */
    WAITING,

    /**
     * 表示文件分享操作正在进行的状态。
     */
    RUNNING,

    /**
     * 表示文件共享中被拒绝的状态。
     *
     * 此状态表明共享操作已经被明确拒绝，无法继续进行。
     */
    REJECTED
}

/**
 * 表示文件共享的类型。
 */
enum class FileShareType {
    NONE,

    /**
     * 表示一种文件共享方式，通过链接进行共享。
     */
    LINK,

    /**
     * 表示设备共享类型的枚举值，DEVICE表示通过设备进行文件共享。
     */
    DEVICE,

    /**
     * 表示系统分享方式，通过平台系统分享面板进行共享。
     */
    SYSTEM,
}
