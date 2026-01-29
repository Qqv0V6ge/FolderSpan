package app.filemanager.service.http.server.websocket

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.device.Device
import app.filemanager.getSocketDevice
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.DeviceRequestLogUtils
import app.filemanager.utils.FileUtils
import app.filemanager.utils.LogKit
import app.filemanager.utils.NaturalOrderComparator
import app.filemanager.utils.SettingsUtils
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.websocket.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalEncodingApi::class)
class HttpShareWebSocketSessionHandler(
    private val fileShareState: FileShareState,
    private val connections: MutableSet<DefaultWebSocketServerSession>,
    private val connectionsMutex: Mutex,
) {
    private val defaultRangeChunkSize = 512 * 1024L
    private val uploadPathMapping: MutableMap<String, MutableMap<String, String>> = mutableMapOf()
    private val sessionDeviceMap: MutableMap<DefaultWebSocketServerSession, Device> = mutableMapOf()
    private val deviceCryptoStatus: MutableMap<String, Boolean> = mutableMapOf()
    private val pathOwners: MutableMap<String, String> = mutableMapOf()
    private val pendingListRequests: MutableMap<ListRequestKey, MutableSet<DefaultWebSocketServerSession>> =
        mutableMapOf()
    private val pendingListMutex = Mutex()

    suspend fun handleSession(session: DefaultWebSocketServerSession) {
        when (val authResult = session.call.resolveLinkShareAuth(fileShareState)) {
            is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Invalid -> {
                LogKit.w("WebSocket 链接分享设备信息无效: ${authResult.reason}")
                session.close(CloseReason(CloseReason.Codes.CANNOT_ACCEPT, authResult.reason))
            }

            is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Rejected -> {
                LogKit.w("WebSocket 链接分享设备请求被拒绝: ${authResult.device}")
                session.sendShareMessage(
                    HttpShareWebSocketMessageType.REJECTED,
                    "访问请求已被拒绝"
                )
                session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "rejected"))
            }

            is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.PasswordRequired -> {
                LogKit.w("WebSocket 链接分享需要密码: ${authResult.device}")
                session.sendShareMessage(
                    HttpShareWebSocketMessageType.PASSWORD_REQUIRED,
                    "需要密码"
                )
                session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "password required"))
            }

            is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Waiting -> {
                LogKit.i("WebSocket 链接分享等待授权: ${authResult.device}")
                session.sendShareMessage(
                    HttpShareWebSocketMessageType.WAITING,
                    "等待授权"
                )
                session.close(CloseReason(CloseReason.Codes.TRY_AGAIN_LATER, "waiting approval"))
            }

            is app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Authorized -> {
                handleAuthorizedSession(session, authResult.device)
            }
        }
    }

    private suspend fun handleUploadFileChunk(
        session: DefaultWebSocketServerSession,
        payload: WebSocketClientPayload,
        requesterDevice: Device
    ) {
        val requestedTargetId = payload.deviceId?.takeIf { item ->  item.isNotBlank() }
        if (requestedTargetId != null && requestedTargetId != requesterDevice.id) {
            LogKit.w("跨设备上传请求已被阻止: requester=${requesterDevice.id}, requested=$requestedTargetId")
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "仅允许向当前设备上传文件",
                device = requesterDevice
            )
            return
        }

        val targetDevice = findDeviceById(requesterDevice.id) ?: requesterDevice
        val isHostTarget = targetDevice.id == getSocketDevice().id
        val shared = getSharedFilesForDevice(targetDevice)
        if (shared == null) {
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "目标设备未授权或无共享路径",
                device = targetDevice
            )
            return
        }

        val logicalPath = normalizeSharedPath(payload.path ?: "")
        if (logicalPath.isEmpty() || logicalPath == "/") {
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "文件路径无效",
                device = targetDevice
            )
            return
        }

        val totalSize = payload.size ?: payload.fileSize ?: run {
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "缺少文件大小",
                device = targetDevice,
                filePath = logicalPath
            )
            return
        }

        if (!isHostTarget) {
            if (payload.isLast == true || ((payload.end ?: 0L) >= totalSize)) {
                session.sendShareMessage(
                    HttpShareWebSocketMessageType.UPLOAD_ACK,
                    "上传完成",
                    device = targetDevice,
                    filePath = logicalPath,
                    fileSize = totalSize
                )
            }
            return
        }

        val uploadRoot = getUploadRootPath()
        if (uploadRoot.isNullOrBlank()) {
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "未配置共享保存路径",
                device = targetDevice
            )
            return
        }

        val data = decodeBase64ToBytes(payload.data) ?: run {
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "缺少文件数据",
                device = targetDevice,
                filePath = logicalPath
            )
            return
        }

        val startOffset = payload.start ?: payload.rangeStart ?: 0L
        val absolutePath = joinPath(uploadRoot, logicalPath)
        ensureParentDirs(uploadRoot, logicalPath)

        val writeResult = FileUtils.writeBytes(absolutePath, totalSize, data, startOffset)
        if (writeResult.isFailure) {
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                writeResult.exceptionOrNull()?.message,
                device = targetDevice,
                filePath = logicalPath
            )
            return
        }

        recordUploadPath(targetDevice.id, logicalPath, absolutePath)
        updateSharedFiles(targetDevice, logicalPath, totalSize)

        if (payload.isLast == true || ((payload.end ?: 0L) >= totalSize)) {
            session.sendShareMessage(
                HttpShareWebSocketMessageType.UPLOAD_ACK,
                "上传完成",
                device = targetDevice,
                filePath = logicalPath,
                fileSize = totalSize
            )
        }
    }

    private suspend fun handleAuthorizedSession(
        session: DefaultWebSocketServerSession,
        device: Device
    ) {
        LogKit.i("WebSocket 链接分享已授权: $device")
        connectionsMutex.withLock {
            connections.add(session)
            sessionDeviceMap[session] = device
        }
        deviceCryptoStatus.getOrPut(device.id) { false }
        broadcastDevices()
        ensureAuthorizedDeviceEntry(device)
        val selfDevice = getSocketDevice()
        // 保持已授权设备的共享列表，不覆盖为默认空列表
        val existingShare = fileShareState.authorizedLinkShareDevices[device]
        if (existingShare == null && device.id != selfDevice.id) {
            fileShareState.authorizedLinkShareDevices[device] =
                Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
        }
        fileShareState.deviceRequestLog
            .getOrPut(device) { DeviceRequestLogUtils(device) }
            .addPath("WEBSOCKET:/ws")
        try {
            val devices = buildDeviceInfoList()
            session.sendShareMessage(
                HttpShareWebSocketMessageType.DEVICES,
                "devices",
                devices = devices
            )

            val selfSharedFiles = Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
            val isSelfClient = devices.any { item ->  item.isSelf && item.id == device.id }
            val sharedForClient = fileShareState.authorizedLinkShareDevices[device] ?: selfSharedFiles
            val filesForSnapshot = if (isSelfClient) selfSharedFiles.childrenOf("/") else sharedForClient.childrenOf("/")
            session.sendShareMessage(
                HttpShareWebSocketMessageType.SNAPSHOT,
                if (filesForSnapshot.isEmpty()) "authorized (no files)" else "authorized",
                filesForSnapshot,
                deviceId = selfDevice.id,
                deviceName = selfDevice.name,
                currentPath = "/"
            )

            for (frame in session.incoming) {
                val text = (frame as? Frame.Text)?.readText() ?: continue
                if (text.trim().equals("ping", ignoreCase = true)) {
                    session.sendShareMessage(HttpShareWebSocketMessageType.PONG, "pong", device = device)
                    continue
                }
                handleClientMessage(session, text, device)
            }
        } finally {
            val hasSameHostSessions = connectionsMutex.withLock {
                connections.remove(session)
                sessionDeviceMap.remove(session)
                sessionDeviceMap.values.any { item ->  item.id == device.id }
            }
            cleanupDeviceEntries(device)
            if (!hasSameHostSessions) {
                cleanupDeviceFamilyData(device)
            }
            broadcastDevices()
        }
    }

    private suspend fun handleClientMessage(session: DefaultWebSocketServerSession, message: String, device: Device) {
        runCatching {
            val payload = Json.decodeFromString<WebSocketClientPayload>(message)
            when {
                payload.type.equals("selection", ignoreCase = true) && !payload.items.isNullOrEmpty() -> {
                    broadcastSelection(payload.items, device)
                }

                payload.type.equals("READ_FILE_RANGE", ignoreCase = true) && !payload.path.isNullOrBlank() -> {
                    handleReadFileRange(session, payload, device)
                }

                payload.type.equals("UPLOAD_FILE_CHUNK", ignoreCase = true) && payload.data != null -> {
                    handleUploadFileChunk(session, payload, device)
                }

                payload.type.equals("SWITCH_DEVICE", ignoreCase = true) && !payload.deviceId.isNullOrEmpty() -> {
                    handleDeviceSwitch(session, payload.deviceId, device)
                }

                payload.type.equals("UPLOAD_MANIFEST", ignoreCase = true) -> {
                    handleUploadManifest(session, payload.manifest, payload.deviceId, device)
                }

                payload.type.equals("FILE_RANGE", ignoreCase = true) && payload.data != null -> {
                    forwardFileRangeFromClient(payload, device)
                }

                payload.type.equals("LIST_PATH_RESULT", ignoreCase = true) -> {
                    handleListPathResult(
                        payload.path,
                        payload.manifest,
                        device,
                        payload.crypto == true,
                        payload.data
                    )
                }

                payload.type.equals("LIST_PATH", ignoreCase = true) && !payload.path.isNullOrBlank() -> {
                    handleListPath(session, payload.path, payload.deviceId ?: device.id)
                }

                payload.type.equals("CLIENT_CRYPTO", ignoreCase = true) -> {
                    val enabled = payload.cryptoEnabled == true
                    val updated = deviceCryptoStatus[device.id] != enabled
                    deviceCryptoStatus[device.id] = enabled
                    if (updated) {
                        broadcastDevices()
                    }
                }
            }
        }.onFailure { error ->
            LogKit.w("解析 WebSocket 客户端消息失败: ${error.message}")
        }
    }

    private fun ensureAuthorizedDeviceEntry(device: Device) {
        fileShareState.authorizedLinkShareDevices.getOrPut(device) {
            Pair(SettingsUtils.easyFileShare.getHideFile(), emptyList())
        }
    }

    private fun findDeviceById(deviceId: String): Device? {
        val selfDevice = getSocketDevice().toDevice(includeHost = false)
        if (selfDevice.id == deviceId) {
            return selfDevice
        }
        return fileShareState.authorizedLinkShareDevices.keys.find { item ->  item.id == deviceId }
            ?: fileShareState.pendingLinkShareDevices.find { item ->  item.id == deviceId }
            ?: fileShareState.rejectedLinkShareDevices.find { item ->  item.id == deviceId }
    }

    private fun sanitizeRelativePath(path: String): String {
        val normalized = path.replace("\\", "/")
        return normalized.split('/')
            .filter { item ->  item.isNotBlank() && item != "." && item != ".." }
            .joinToString("/")
    }

    private suspend fun handleListPath(session: DefaultWebSocketServerSession, path: String, targetDeviceId: String) {
        val targetDevice = findDeviceById(targetDeviceId) ?: return
        val normalizedPath = normalizeSharedPath(path)
        val selfDeviceId = getSocketDevice().id
        val isHostDevice = targetDevice.id == selfDeviceId
        if (isHostDevice) {
            val shared = Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
            val children = shared.childrenOf(normalizedPath)
            session.sendShareMessage(
                HttpShareWebSocketMessageType.SNAPSHOT,
                "list $normalizedPath",
                children,
                targetDevice,
                currentPath = normalizePath(normalizedPath)
            )
            return
        }

        val isAuthorized = fileShareState.authorizedLinkShareDevices.keys.any { item ->  item.id == targetDevice.id }
        if (!isAuthorized) return

        val requestKey = ListRequestKey(targetDevice.id, normalizedPath)
        val shouldRequest = pendingListMutex.withLock {
            val existing = pendingListRequests[requestKey]
            if (existing != null) {
                existing.add(session)
                false
            } else {
                pendingListRequests[requestKey] = mutableSetOf(session)
                true
            }
        }
        if (!shouldRequest) return

        val forwarded = requestListFromOwner(targetDevice.id, normalizedPath)
        if (!forwarded) {
            pendingListMutex.withLock { pendingListRequests.remove(requestKey) }
            session.sendShareMessage(
                HttpShareWebSocketMessageType.SNAPSHOT,
                "list $normalizedPath",
                emptyList(),
                targetDevice,
                currentPath = normalizePath(normalizedPath)
            )
        }
    }

    @OptIn(ExperimentalTime::class)
    private suspend fun handleListPathResult(
        path: String?,
        manifest: List<UploadManifestEntry>?,
        senderDevice: Device,
        encrypted: Boolean,
        encryptedData: String?
    ) {
        if (path.isNullOrBlank()) return
        val normalizedPath = normalizeSharedPath(path)

        val targetDevice = findDeviceById(senderDevice.id) ?: senderDevice
        ensureAuthorizedDeviceEntry(targetDevice)

        val requestKey = ListRequestKey(senderDevice.id, normalizedPath)
        val waiters = pendingListMutex.withLock {
            pendingListRequests.remove(requestKey)?.toList().orEmpty()
        }
        if (waiters.isEmpty()) return

        if (encrypted && !encryptedData.isNullOrBlank()) {
            val encryptedBytes = decodeBase64ToBytes(encryptedData) ?: return
            val currentPath = normalizePath(normalizedPath)
            waiters.forEach { waiter ->
                runCatching {
                    waiter.sendShareMessage(
                        HttpShareWebSocketMessageType.SNAPSHOT,
                        "list $normalizedPath",
                        files = null,
                        device = targetDevice,
                        currentPath = currentPath,
                        data = encryptedBytes,
                        crypto = true
                    )
                }.onFailure { error ->
                    LogKit.w("转发加密目录快照失败: ${error.message}")
                }
            }
            return
        }

        val now = Clock.System.now().toEpochMilliseconds()
        val entries = manifest.orEmpty().mapNotNull { entry ->
            val safePath = sanitizeRelativePath(entry.path ?: "")
            if (safePath.isEmpty()) return@mapNotNull null
            val fullPath = "/$safePath"
            val name = entry.name?.takeIf { item ->  item.isNotBlank() } ?: safePath.substringAfterLast('/')
            FileSimpleInfo(
                name = name,
                description = "",
                isDirectory = entry.isDirectory,
                isHidden = false,
                path = fullPath,
                mineType = "",
                size = entry.size ?: 0,
                createdDate = now,
                updatedDate = now
            )
        }

        val children = entries.sortedWith(
            compareByDescending<FileSimpleInfo> { item ->  item.isDirectory }
                .then(NaturalOrderComparator())
        )
        waiters.forEach { waiter ->
            runCatching {
                waiter.sendShareMessage(
                    HttpShareWebSocketMessageType.SNAPSHOT,
                    "list $normalizedPath",
                    children,
                    targetDevice,
                    currentPath = normalizePath(normalizedPath)
                )
            }.onFailure { error ->
                LogKit.w("转发目录快照失败: ${error.message}")
            }
        }
    }

    private suspend fun requestListFromOwner(ownerDeviceId: String, requestedPath: String): Boolean {
        if (ownerDeviceId.isBlank()) return false
        val sessionsForOwner = sessionDeviceMap.filterValues { item ->  item.id == ownerDeviceId }.keys
        if (sessionsForOwner.isEmpty()) return false

        sessionsForOwner.forEach { ownerSession ->
            runCatching {
                ownerSession.sendShareMessage(
                    type = HttpShareWebSocketMessageType.LIST_PATH_REQUEST,
                    message = "list request",
                    deviceId = ownerDeviceId,
                    currentPath = normalizePath(requestedPath)
                )
            }.onFailure { error ->
                LogKit.w("请求目录快照失败: ${error.message}")
            }
        }
        return true
    }

    private suspend fun handleReadFileRange(
        session: DefaultWebSocketServerSession,
        payload: WebSocketClientPayload,
        requesterDevice: Device
    ) {
        LogKit.d(
            "READ_FILE_RANGE 请求: requester=${requesterDevice.id}, payloadDevice=${payload.deviceId}, path=${payload.path}, start=${payload.start}, end=${payload.end}, chunkSize=${payload.chunkSize}"
        )
        val targetDeviceId = payload.deviceId?.takeIf { item ->  item.isNotBlank() } ?: requesterDevice.id
        val targetDevice = findDeviceById(targetDeviceId)
        if (targetDevice == null) {
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "未找到目标设备",
                deviceId = targetDeviceId
            )
            return
        }

        val path = payload.path?.trim().orEmpty()
        if (path.isEmpty()) {
            LogKit.w("READ_FILE_RANGE 路径为空: target=${targetDevice.id}")
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "文件路径不能为空",
                device = targetDevice
            )
            return
        }

        val requestedStart = (payload.start ?: payload.rangeStart ?: 0L).coerceAtLeast(0L)
        val requestedEndRaw = payload.end
            ?: payload.rangeEnd
            ?: payload.fileSize
            ?: payload.size
            ?: (requestedStart + (payload.chunkSize ?: defaultRangeChunkSize))
        val chunkSize = payload.chunkSize?.takeIf { item ->  item > 0 } ?: defaultRangeChunkSize
        val normalizedPath = normalizeSharedPath(path)
        val isHostDevice = targetDevice.id == getSocketDevice().id

        if (!isHostDevice) {
            val isAuthorized = fileShareState.authorizedLinkShareDevices.keys.any { item ->  item.id == targetDevice.id }
            if (!isAuthorized) {
                session.sendShareMessage(
                    HttpShareWebSocketMessageType.ERROR,
                    "目标设备未授权或无共享文件",
                    device = targetDevice
                )
                return
            }

            val forwarded = requestFileRangeFromOwner(
                ownerDeviceId = targetDevice.id,
                requestedPath = normalizedPath,
                requester = requesterDevice,
                start = requestedStart,
                end = requestedEndRaw,
                chunkSize = chunkSize
            )
            if (!forwarded) {
                session.sendShareMessage(
                    HttpShareWebSocketMessageType.ERROR,
                    "文件数据提供方不可用",
                    device = targetDevice,
                    filePath = path,
                    rangeStart = requestedStart,
                    rangeEnd = requestedEndRaw,
                    fileSize = payload.fileSize ?: payload.size
                )
            }
            return
        }

        val sharedFiles = getSharedFilesForDevice(targetDevice)
        if (sharedFiles == null) {
            LogKit.w("READ_FILE_RANGE 无共享: target=${targetDevice.id}")
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "目标设备未授权或无共享文件",
                device = targetDevice
            )
            return
        }

        if (!isPathSharedWithDevice(path, sharedFiles)) {
            LogKit.w("READ_FILE_RANGE 路径未授权: target=${targetDevice.id}, path=$path")
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "无权访问该文件",
                device = targetDevice,
                filePath = path
            )
            return
        }

        val ownerDeviceId = pathOwners[normalizedPath]
            ?: targetDevice.id.takeUnless { item ->  item == getSocketDevice().id }

        val forwarded = tryForwardRangeFromOwner(
            ownerDeviceId = ownerDeviceId,
            logicalPath = normalizedPath,
            requester = requesterDevice,
            start = requestedStart,
            end = requestedEndRaw,
            chunkSize = chunkSize
        )
        if (!forwarded) {
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "文件数据提供方不可用",
                device = targetDevice,
                filePath = path,
                rangeStart = requestedStart,
                rangeEnd = requestedEndRaw,
                fileSize = payload.fileSize ?: payload.size
            )
        }
    }

    private suspend fun handleUploadManifest(
        session: DefaultWebSocketServerSession,
        manifest: List<UploadManifestEntry>?,
        requestedTargetId: String?,
        currentDevice: Device
    ) {
        if (!requestedTargetId.isNullOrBlank() && requestedTargetId != currentDevice.id) {
            LogKit.w("跨设备上传结构被阻止: requester=${currentDevice.id}, requested=$requestedTargetId")
            session.sendShareMessage(
                HttpShareWebSocketMessageType.ERROR,
                "仅允许向当前设备上传文件",
                device = currentDevice
            )
            return
        }

        val targetDevice = findDeviceById(currentDevice.id) ?: currentDevice
        ensureAuthorizedDeviceEntry(targetDevice)

        session.sendShareMessage(
            HttpShareWebSocketMessageType.UPLOAD_ACK,
            "manifest received",
            null,
            targetDevice,
            currentPath = "/"
        )

        val itemCount = manifest?.size ?: 0
        LogKit.i("上传结构通知: device=${targetDevice.id}, items=$itemCount, from=${currentDevice.id}")
    }

    private suspend fun handleDeviceSwitch(
        session: DefaultWebSocketServerSession,
        deviceId: String,
        currentDevice: Device
    ) {
        LogKit.d("设备切换请求: $deviceId (来自: ${currentDevice.id})")

        val selfDevice = getSocketDevice()
        if (deviceId == selfDevice.id) {
            handleListPath(session, "/", deviceId)
            LogKit.i("已切换到自身设备: ${selfDevice.name}")
            return
        }

        val targetDevice = fileShareState.authorizedLinkShareDevices.keys.find { item ->  item.id == deviceId }

        if (targetDevice != null) {
            handleListPath(session, "/", deviceId)
            LogKit.i("已切换到设备: ${targetDevice.name} (${targetDevice.id})")
        } else {
            LogKit.w("未找到目标设备: $deviceId")
            val pendingDevice = fileShareState.pendingLinkShareDevices.find { item ->  item.id == deviceId }
            val rejectedDevice = fileShareState.rejectedLinkShareDevices.find { item ->  item.id == deviceId }
            val knownDevice = pendingDevice ?: rejectedDevice

            session.sendShareMessage(
                HttpShareWebSocketMessageType.SNAPSHOT,
                "device not found",
                emptyList(),
                device = knownDevice,
                deviceId = knownDevice?.id ?: deviceId,
                deviceName = knownDevice?.name
            )
        }
    }

    private suspend fun broadcastSelection(items: List<String>, device: Device) {
        val snapshot = connectionsMutex.withLock {
            connections.toList()
        }
        snapshot.forEach { session: DefaultWebSocketServerSession ->
            runCatching {
                session.sendShareMessage(
                    type = HttpShareWebSocketMessageType.SELECTION,
                    message = "client selection",
                    files = null,
                    device = device,
                    selection = items
                )
            }.onFailure { error ->
                LogKit.w("广播选择消息失败: ${error.message}")
            }
        }
    }

    private suspend fun DefaultWebSocketServerSession.sendShareMessage(
        type: HttpShareWebSocketMessageType,
        message: String? = null,
        files: List<FileSimpleInfo>? = null,
        device: Device? = null,
        selection: List<String>? = null,
        devices: List<DeviceInfo>? = null,
        deviceId: String? = null,
        deviceName: String? = null,
        currentPath: String? = null,
        filePath: String? = null,
        rangeStart: Long? = null,
        rangeEnd: Long? = null,
        fileSize: Long? = null,
        data: ByteArray? = null,
        targetDeviceId: String? = null,
        crypto: Boolean? = null
    ) {
        val payload = HttpShareWebSocketMessage(
            type = type,
            message = message,
            files = files,
            deviceId = device?.id ?: deviceId,
            deviceName = device?.name ?: deviceName,
            selection = selection,
            devices = devices,
            currentPath = currentPath,
            filePath = filePath,
            rangeStart = rangeStart,
            rangeEnd = rangeEnd,
            fileSize = fileSize,
            data = data,
            targetDeviceId = targetDeviceId,
            crypto = crypto
        )
        outgoing.send(Frame.Text(Json.encodeToString(payload)))
    }

    private fun buildDeviceInfoList(): List<DeviceInfo> {
        val deviceInfoList = mutableListOf<DeviceInfo>()

        val currentDevice = getSocketDevice()
        deviceInfoList.add(
            DeviceInfo(
                id = currentDevice.id,
                name = currentDevice.name,
                type = currentDevice.type.name,
                isAuthorized = true,
                isSelf = true,
                isEncrypted = deviceCryptoStatus[currentDevice.id] == true
            )
        )

        fileShareState.authorizedLinkShareDevices.keys.forEach { device ->
            deviceInfoList.add(
                DeviceInfo(
                    id = device.id,
                    name = device.name,
                    type = device.type.name,
                    isAuthorized = true,
                    isEncrypted = deviceCryptoStatus[device.id] == true
                )
            )
        }

        fileShareState.pendingLinkShareDevices.forEach { device ->
            deviceInfoList.add(
                DeviceInfo(
                    id = device.id,
                    name = device.name,
                    type = device.type.name,
                    isPending = true,
                    isEncrypted = deviceCryptoStatus[device.id] == true
                )
            )
        }

        fileShareState.rejectedLinkShareDevices.forEach { device ->
            deviceInfoList.add(
                DeviceInfo(
                    id = device.id,
                    name = device.name,
                    type = device.type.name,
                    isRejected = true,
                    isEncrypted = deviceCryptoStatus[device.id] == true
                )
            )
        }

        return deviceInfoList
    }

    private suspend fun broadcastDevices() {
        val snapshot = connectionsMutex.withLock { connections.toList() }
        val devices = buildDeviceInfoList()
        snapshot.forEach { session ->
            runCatching {
                session.sendShareMessage(
                    type = HttpShareWebSocketMessageType.DEVICES,
                    message = "device list",
                    devices = devices
                )
            }.onFailure { error ->
                LogKit.w("广播设备列表失败: ${error.message}")
            }
        }
    }

    private fun Pair<Boolean, List<FileSimpleInfo>>.childrenOf(path: String): List<FileSimpleInfo> {
        val normalized = normalizePath(path)
        val prefix = if (normalized == "/") "/" else "$normalized/"
        val visibleFiles = second
            .filter { file -> if (first) true else !file.isHidden }
            .map { file ->
                val logicalPath = toLogicalPath(file.path)
                file.withCopy(path = logicalPath)
            }

        val childCounts = buildChildCountMap(visibleFiles)

        return visibleFiles
            .filter { file ->
                val fp = file.path
                if (normalized == "/") {
                    !fp.removePrefix("/").contains('/')
                } else if (fp == normalized) {
                    false
                } else fp.startsWith(prefix) && !fp.removePrefix(prefix).contains('/')
            }
            .map { file ->
                if (file.isDirectory) {
                    val count = childCounts[file.path] ?: 0
                    file.withCopy(size = count.toLong())
                } else {
                    file
                }
            }
            .sortedWith(
                compareByDescending<FileSimpleInfo> { item ->  item.isDirectory }
                    .then(NaturalOrderComparator())
            )
    }

    private fun buildChildCountMap(files: List<FileSimpleInfo>): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        files.forEach { file ->
            val parent = parentPath(file.path) ?: return@forEach
            counts[parent] = (counts[parent] ?: 0) + 1
        }
        return counts
    }

    private fun parentPath(path: String): String? {
        val normalized = normalizePath(path)
        if (normalized == "/") return null
        val trimmed = normalized.trimEnd('/')
        val index = trimmed.lastIndexOf('/')
        return if (index <= 0) "/" else trimmed.substring(0, index)
    }

    private fun getSharedFilesForDevice(targetDevice: Device): Pair<Boolean, List<FileSimpleInfo>>? {
        val selfDevice = getSocketDevice().toDevice(includeHost = false)
        return if (targetDevice.id == selfDevice.id) {
            Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
        } else {
            fileShareState.authorizedLinkShareDevices[targetDevice]
        }
    }

    private suspend fun tryForwardRangeFromOwner(
        ownerDeviceId: String?,
        logicalPath: String,
        requester: Device,
        start: Long,
        end: Long,
        chunkSize: Long
    ): Boolean {
        val selfId = getSocketDevice().id
        if (ownerDeviceId.isNullOrBlank() || ownerDeviceId == selfId) return false
        val forwarded = requestFileRangeFromOwner(ownerDeviceId, logicalPath, requester, start, end, chunkSize)
        if (forwarded) {
            LogKit.d("READ_FILE_RANGE 转发给持有设备: owner=$ownerDeviceId, path=$logicalPath, start=$start, end=$end")
        } else {
            LogKit.w("READ_FILE_RANGE 无法转发给持有设备: owner=$ownerDeviceId, path=$logicalPath")
        }
        return forwarded
    }

    private suspend fun requestFileRangeFromOwner(
        ownerDeviceId: String?,
        requestedPath: String,
        requester: Device,
        start: Long,
        end: Long,
        chunkSize: Long
    ): Boolean {
        if (ownerDeviceId.isNullOrBlank()) return false
        val sessionsForOwner = sessionDeviceMap.filterValues { item ->  item.id == ownerDeviceId }.keys
        if (sessionsForOwner.isEmpty()) return false

        sessionsForOwner.forEach { ownerSession ->
            runCatching {
                ownerSession.sendShareMessage(
                    type = HttpShareWebSocketMessageType.FILE_RANGE_REQUEST,
                    message = "request range",
                    deviceId = ownerDeviceId,
                    filePath = requestedPath,
                    rangeStart = start,
                    rangeEnd = end,
                    data = null,
                    fileSize = null,
                    targetDeviceId = requester.id,
                    selection = null,
                    devices = null,
                    currentPath = null,
                    deviceName = requester.name
                )
            }.onFailure { error ->
                LogKit.w("向拥有者请求文件分片失败: ${error.message}")
            }
        }
        return true
    }

    @OptIn(ExperimentalTime::class)
    private fun updateSharedFiles(targetDevice: Device, logicalPath: String, size: Long) {
        val shared = getSharedFilesForDevice(targetDevice)
        val name = logicalPath.substringAfterLast('/').ifEmpty { logicalPath }
        val now = Clock.System.now().toEpochMilliseconds()
        val updatedList = (shared?.second ?: emptyList()).toMutableList()
        val idx = updatedList.indexOfFirst { item ->  normalizeSharedPath(item.path) == logicalPath }
        val info = FileSimpleInfo(
            name = name,
            description = "",
            isDirectory = false,
            isHidden = false,
            path = logicalPath,
            mineType = "",
            size = size,
            createdDate = now,
            updatedDate = now
        )
        if (idx >= 0) {
            updatedList[idx] = info
        } else {
            updatedList.add(info)
        }

        val allowHidden = shared?.first ?: SettingsUtils.easyFileShare.getHideFile()
        val targetEntry = if (targetDevice.id == getSocketDevice().id) null else targetDevice
        if (targetEntry == null) {
            fileShareState.files.removeAll { item ->  normalizeSharedPath(item.path) == logicalPath }
            fileShareState.files.add(info)
        } else {
            fileShareState.authorizedLinkShareDevices[targetEntry] = Pair(allowHidden, updatedList)
        }
    }

    private fun getUploadRootPath(): String? {
        return SettingsUtils.easyFileShare.getSharePaths().firstOrNull()
    }

    private fun recordUploadPath(deviceId: String, logicalPath: String, absolutePath: String) {
        val normalized = normalizeSharedPath(logicalPath)
        val deviceMap = uploadPathMapping.getOrPut(deviceId) { mutableMapOf() }
        deviceMap[normalized] = absolutePath
    }

    private fun resolveUploadedPath(deviceId: String?, logicalPath: String): String? {
        val normalized = normalizeSharedPath(logicalPath)
        if (deviceId != null) {
            uploadPathMapping[deviceId]?.get(normalized)?.let { item ->  return item }
        }
        return uploadPathMapping.values.firstNotNullOfOrNull { item ->  item[normalized] }
    }

    private fun buildAbsolutePath(root: String, logicalPath: String): String {
        val cleanedRoot = root.trimEnd('/', '\\')
        val cleanedPath = normalizeSharedPath(logicalPath).trimStart('/', '\\')
        return if (cleanedPath.isEmpty()) cleanedRoot else "$cleanedRoot/$cleanedPath"
    }

    private fun cleanupDeviceEntries(device: Device) {
        removeDeviceState { item ->  item.matchesClient(device) }
    }

    private suspend fun cleanupDeviceFamilyData(device: Device) {
        uploadPathMapping.remove(device.id)
        pathOwners.entries.removeAll { item ->  item.value == device.id }
        deviceCryptoStatus.remove(device.id)
        val pending = pendingListMutex.withLock {
            val entries = pendingListRequests.filterKeys { item ->  item.ownerId == device.id }
            pendingListRequests.keys.removeAll { item ->  item.ownerId == device.id }
            entries.mapValues { item ->  item.value.toList() }
        }
        pending.forEach { (key, sessions) ->
            val currentPath = normalizePath(key.path)
            sessions.forEach { session ->
                runCatching {
                    session.sendShareMessage(
                        HttpShareWebSocketMessageType.SNAPSHOT,
                        "list cancelled",
                        emptyList(),
                        device,
                        currentPath = currentPath
                    )
                }.onFailure { error ->
                    LogKit.w("清理目录等待队列失败: ${error.message}")
                }
            }
        }
        removeDeviceState { item ->  item.id == device.id }
    }

    private fun removeDeviceState(predicate: (Device) -> Boolean) {
        val authorizedKeys = fileShareState.authorizedLinkShareDevices.keys.filter(predicate)
        authorizedKeys.forEach { item ->  fileShareState.authorizedLinkShareDevices.remove(item) }
        fileShareState.removePendingLinkShareDevices(predicate)
        fileShareState.rejectedLinkShareDevices.removeAll(predicate)
        val logKeys = fileShareState.deviceRequestLog.keys.filter(predicate)
        logKeys.forEach { item ->  fileShareState.deviceRequestLog.remove(item) }
    }

    private fun Device.matchesClient(other: Device): Boolean {
        return id == other.id && name == other.name && type == other.type
    }

    private fun ensureParentDirs(root: String, logicalPath: String) {
        val trimmed = normalizeSharedPath(logicalPath).trim('/')
        if (trimmed.isEmpty()) return
        val segments = trimmed.split('/').dropLast(1)
        var current = root.trimEnd('/', '\\')
        segments.forEach { segment ->
            current = joinPath(current, segment)
            FileUtils.createFolder(current)
        }
    }

    private fun joinPath(root: String, logicalPath: String): String {
        val cleanedRoot = root.trimEnd('/', '\\')
        val cleanedPath = normalizeSharedPath(logicalPath).trimStart('/', '\\')
        return "$cleanedRoot/$cleanedPath"
    }

    private fun isPathSharedWithDevice(path: String, shared: Pair<Boolean, List<FileSimpleInfo>>): Boolean {
        val normalizedTarget = normalizeSharedPath(path)
        val shareRoots = SettingsUtils.easyFileShare.getSharePaths()
        val candidatePaths = mutableListOf(normalizedTarget)
        shareRoots.forEach { root ->
            val trimmedRoot = root.trimEnd('/', '\\')
            val rootInfo = FileUtils.getFile(trimmedRoot).getOrNull()
            val baseName = trimmedRoot.substringAfterLast('/').ifBlank { trimmedRoot }

            // 分享单个文件时允许直接匹配文件名
            if (rootInfo != null && !rootInfo.isDirectory) {
                candidatePaths += trimmedRoot
                candidatePaths += "/$baseName"
            }

            candidatePaths += buildAbsolutePath(trimmedRoot, normalizedTarget)
            if (normalizedTarget.startsWith("/$baseName/")) {
                candidatePaths += buildAbsolutePath(trimmedRoot, normalizedTarget.removePrefix("/$baseName"))
            }
        }

        return shared.second.any { info ->
            val sharedPath = normalizeSharedPath(info.path)
            val hiddenBlocked = !shared.first && info.isHidden
            if (hiddenBlocked) return@any false
            candidatePaths.any { candidate ->
                val normalizedCandidate = normalizeSharedPath(candidate)
                normalizedCandidate == sharedPath || normalizedCandidate.startsWith("$sharedPath/")
            }
        }
    }

    private fun normalizeSharedPath(path: String): String {
        val sanitized = path.replace("\\", "/").trim()
        if (sanitized.isEmpty()) return "/"
        return if (sanitized.length > 1 && sanitized.endsWith("/")) sanitized.dropLast(1) else sanitized
    }

    private fun normalizePath(path: String): String {
        if (path.isEmpty() || path == "/") return "/"
        val trimmed = path.trim()
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }

    private fun toLogicalPath(filePath: String): String {
        val normalizedFilePath = normalizeSharedPath(filePath)
        val shareRoots = SettingsUtils.easyFileShare.getSharePaths().map { item ->  normalizeSharedPath(item) }

        shareRoots.forEach { root ->
            if (normalizedFilePath.startsWith(root)) {
                val baseName = root.substringAfterLast('/').ifBlank { root }
                val remainder = normalizedFilePath.removePrefix(root).trimStart('/')
                return if (remainder.isEmpty()) {
                    "/$baseName"
                } else {
                    "/$baseName/$remainder"
                }
            }
        }

        if (normalizedFilePath == "/") return "/"
        return if (normalizedFilePath.startsWith("/")) normalizedFilePath else "/$normalizedFilePath"
    }

    private fun decodeBase64ToBytes(data: String?): ByteArray? {
        if (data == null) return null
        return runCatching { kotlin.io.encoding.Base64.decode(data) }.getOrNull()
    }

    private suspend fun forwardFileRangeFromClient(payload: WebSocketClientPayload, senderDevice: Device) {
        val targetId = payload.targetDeviceId ?: payload.deviceId
        if (targetId.isNullOrBlank()) return
        val chunkBytes = decodeBase64ToBytes(payload.data) ?: return
        val targetSessions = sessionDeviceMap.filterValues { item ->  item.id == targetId }.keys
        if (targetSessions.isEmpty()) {
            LogKit.w("未找到目标设备会话，无法转发文件分片: $targetId")
            return
        }
        targetSessions.forEach { targetSession ->
            runCatching {
                targetSession.sendShareMessage(
                    type = HttpShareWebSocketMessageType.FILE_RANGE,
                    message = "relay range",
                    deviceId = targetId,
                    deviceName = senderDevice.name,
                    filePath = payload.path,
                    rangeStart = payload.start ?: payload.rangeStart,
                    rangeEnd = payload.end,
                    fileSize = payload.size ?: payload.fileSize,
                    data = chunkBytes,
                    crypto = payload.crypto
                )
            }.onFailure { error ->
                LogKit.w("转发文件分片失败: ${error.message}")
            }
        }
    }

    private data class ListRequestKey(
        val ownerId: String,
        val path: String
    )

    @kotlinx.serialization.Serializable
    private data class WebSocketClientPayload(
        val type: String? = null,
        val items: List<String>? = null,
        val deviceId: String? = null,
        val manifest: List<UploadManifestEntry>? = null,
        val path: String? = null,
        val start: Long? = null,
        val end: Long? = null,
        val chunkSize: Long? = null,
        val data: String? = null,
        val size: Long? = null,
        val isLast: Boolean? = null,
        val fileSize: Long? = null,
        val rangeStart: Long? = null,
        val rangeEnd: Long? = null,
        val targetDeviceId: String? = null,
        val crypto: Boolean? = null,
        val cryptoEnabled: Boolean? = null
    )

    @kotlinx.serialization.Serializable
    private data class UploadManifestEntry(
        val path: String? = null,
        val name: String? = null,
        val size: Long? = null,
        val isDirectory: Boolean = false
    )
}
