package app.filemanager.ui.state.settings

import app.filemanager.PlatformType
import app.filemanager.utils.SettingsUtils.KEY_APPEARANCE_CUSTOM_COLOR_ENABLED
import app.filemanager.utils.SettingsUtils.KEY_APPEARANCE_CUSTOM_PRIMARY
import app.filemanager.utils.SettingsUtils.KEY_APPEARANCE_DYNAMIC_COLOR
import app.filemanager.utils.SettingsUtils.KEY_APPEARANCE_THEME_MODE
import app.filemanager.utils.SettingsUtils.KEY_CRYPTO_ALGORITHM
import app.filemanager.utils.SettingsUtils.KEY_CRYPTO_IV_SIZE
import app.filemanager.utils.SettingsUtils.KEY_CRYPTO_KEY
import app.filemanager.utils.SettingsUtils.KEY_CRYPTO_KEY_ALGORITHM
import app.filemanager.utils.SettingsUtils.KEY_CRYPTO_KEY_DIGEST_ALGORITHM
import app.filemanager.utils.SettingsUtils.KEY_DEVICE_ID
import app.filemanager.utils.SettingsUtils.KEY_DEVICE_NAME
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_AUTO_APPROVE
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_AUTO_AUTHORIZE_SAME_DEVICE
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_AUTO_START
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_AUTO_START_ON_OPEN
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_AUTO_STOP_ON_EXIT
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_ALLOW_DEVICE_SHARE
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_DEVICE_HIDE_FILE
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_ENCRYPTION
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_HIDE_FILE
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_PASSWORD_ACCESS
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_PORT
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_SHARE_PATHS
import app.filemanager.utils.SettingsUtils.KEY_EASY_FILE_SHARE_TAP_TO_SEND
import app.filemanager.utils.SettingsUtils.KEY_FILE_SHARE_ENABLED
import app.filemanager.utils.SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT
import app.filemanager.utils.SettingsUtils.KEY_FILE_SHARE_AUTO_AUTHORIZE_ROLE_ID
import app.filemanager.utils.SettingsUtils.KEY_FILE_SHARE_PORT
import app.filemanager.utils.SettingsUtils.KEY_REMOTE_OPEN_CONFIRM
import app.filemanager.utils.SettingsUtils.KEY_REMOTE_OPEN_DOWNLOAD_DIR
import app.filemanager.utils.SettingsUtils.KEY_WEBRTC_LOCAL_DEVICE_ID
import app.filemanager.utils.SettingsUtils.KEY_WEBRTC_REMOTE_DEVICE_ID
import app.filemanager.utils.SettingsUtils.KEY_WEBRTC_ROOM_ID
import app.filemanager.utils.SettingsUtils.KEY_WEBRTC_STUN_URL
import app.filemanager.utils.SettingsUtils.KEY_WEBRTC_TURN_PASSWORD
import app.filemanager.utils.SettingsUtils.KEY_WEBRTC_TURN_URL
import app.filemanager.utils.SettingsUtils.KEY_WEBRTC_TURN_USERNAME
import app.filemanager.utils.SettingsUtils.KEY_WEBRTC_WSS_URL
import app.filemanager.service.webrtc.DEFAULT_WEBRTC_STUN_URL
import app.filemanager.service.webrtc.DEFAULT_WEBRTC_TURN_PASSWORD
import app.filemanager.service.webrtc.DEFAULT_WEBRTC_TURN_URL
import app.filemanager.service.webrtc.DEFAULT_WEBRTC_TURN_USERNAME
import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/**
 * 设置页状态：设备信息
 */
class SettingsState(private val settings: Settings) {
    private companion object {
        const val LEGACY_WEBRTC_WSS_URL = "webrtc.test.wssUrl"
        const val LEGACY_WEBRTC_ROOM_ID = "webrtc.test.roomId"
        const val LEGACY_WEBRTC_LOCAL_DEVICE_ID = "webrtc.test.localDeviceId"
        const val LEGACY_WEBRTC_REMOTE_DEVICE_ID = "webrtc.test.remoteDeviceId"
        const val LEGACY_WEBRTC_STUN_URL = "webrtc.test.stunUrl"
        const val LEGACY_WEBRTC_TURN_URL = "webrtc.test.turnUrl"
        const val LEGACY_WEBRTC_TURN_USERNAME = "webrtc.test.turnUsername"
        const val LEGACY_WEBRTC_TURN_PASSWORD = "webrtc.test.turnPassword"
    }

    private val json = Json { ignoreUnknownKeys = true }

    private fun readStringSetting(
        key: String,
        legacyKey: String,
        defaultValue: String,
    ): String {
        return settings.getStringOrNull(key)
            ?: settings.getStringOrNull(legacyKey)
            ?: defaultValue
    }

    private val _deviceName = MutableStateFlow(settings.getString(KEY_DEVICE_NAME, ""))
    val deviceName = _deviceName.asStateFlow()

    private val _deviceId = MutableStateFlow(settings.getString(KEY_DEVICE_ID, ""))
    val deviceId = _deviceId.asStateFlow()

    private val _deviceType = MutableStateFlow(PlatformType.name)
    val deviceType = _deviceType.asStateFlow()

    private val _fileShareEnabled = MutableStateFlow(settings.getBoolean(KEY_FILE_SHARE_ENABLED, true))
    val fileShareEnabled = _fileShareEnabled.asStateFlow()

    private val _fileSharePort = MutableStateFlow(settings.getInt(KEY_FILE_SHARE_PORT, 12040))
    val fileSharePort = _fileSharePort.asStateFlow()

    private val _fileShareAutoAuthorizeDeviceConnect =
        MutableStateFlow(settings.getBoolean(KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT, false))
    val fileShareAutoAuthorizeDeviceConnect = _fileShareAutoAuthorizeDeviceConnect.asStateFlow()

    private val _fileShareAutoAuthorizeRoleId =
        MutableStateFlow(settings.getLong(KEY_FILE_SHARE_AUTO_AUTHORIZE_ROLE_ID, 2L))
    val fileShareAutoAuthorizeRoleId = _fileShareAutoAuthorizeRoleId.asStateFlow()

    // 远程文件打开前提示开关（true=提示）
    private val _remoteOpenConfirmEnabled =
        MutableStateFlow(settings.getBoolean(KEY_REMOTE_OPEN_CONFIRM, true))
    val remoteOpenConfirmEnabled = _remoteOpenConfirmEnabled.asStateFlow()

    // 远程文件下载目录（空值时走缓存目录）
    private val _remoteOpenDownloadDirectory =
        MutableStateFlow(settings.getString(KEY_REMOTE_OPEN_DOWNLOAD_DIR, ""))
    val remoteOpenDownloadDirectory = _remoteOpenDownloadDirectory.asStateFlow()

    // EasyFileShare 设置状态
    private val _easyFileSharePort = MutableStateFlow(settings.getInt(KEY_EASY_FILE_SHARE_PORT, 1204))
    val easyFileSharePort = _easyFileSharePort.asStateFlow()

    private val _easyFileShareAutoStart = MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_AUTO_START, false))
    val easyFileShareAutoStart = _easyFileShareAutoStart.asStateFlow()

    private val _easyFileShareAutoStartOnOpen =
        MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_AUTO_START_ON_OPEN, false))
    val easyFileShareAutoStartOnOpen = _easyFileShareAutoStartOnOpen.asStateFlow()

    private val _easyFileShareSharePaths =
        MutableStateFlow(parseSharePaths(settings.getString(KEY_EASY_FILE_SHARE_SHARE_PATHS, "[]")))
    val easyFileShareSharePaths = _easyFileShareSharePaths.asStateFlow()

    private val _easyFileShareAutoStopOnExit =
        MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_AUTO_STOP_ON_EXIT, false))
    val easyFileShareAutoStopOnExit = _easyFileShareAutoStopOnExit.asStateFlow()

    private val _easyFileShareAutoApprove =
        MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_AUTO_APPROVE, false))
    val easyFileShareAutoApprove = _easyFileShareAutoApprove.asStateFlow()

    private val _easyFileSharePasswordAccess =
        MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_PASSWORD_ACCESS, false))
    val easyFileSharePasswordAccess = _easyFileSharePasswordAccess.asStateFlow()

    private val _easyFileShareEncryption = MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_ENCRYPTION, false))
    val easyFileShareEncryption = _easyFileShareEncryption.asStateFlow()

    private val _easyFileShareHideFile = MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_HIDE_FILE, false))
    val easyFileShareHideFile = _easyFileShareHideFile.asStateFlow()

    private val _easyFileShareAutoAuthorizeSameDevice =
        MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_AUTO_AUTHORIZE_SAME_DEVICE, false))
    val easyFileShareAutoAuthorizeSameDevice = _easyFileShareAutoAuthorizeSameDevice.asStateFlow()

    private val _easyFileShareTapToSend =
        MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_TAP_TO_SEND, true))
    val easyFileShareTapToSend = _easyFileShareTapToSend.asStateFlow()

    private val _easyFileShareDeviceHideFile =
        MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_DEVICE_HIDE_FILE, false))
    val easyFileShareDeviceHideFile = _easyFileShareDeviceHideFile.asStateFlow()

    private val _easyFileShareAllowDeviceShare =
        MutableStateFlow(settings.getBoolean(KEY_EASY_FILE_SHARE_ALLOW_DEVICE_SHARE, true))
    val easyFileShareAllowDeviceShare = _easyFileShareAllowDeviceShare.asStateFlow()

    // 外观设置状态
    private val _themeMode = MutableStateFlow(
        settings.getString(KEY_APPEARANCE_THEME_MODE, ThemeMode.System.name).toThemeMode()
    )
    val themeMode = _themeMode.asStateFlow()

    private val _dynamicColorEnabled =
        MutableStateFlow(settings.getBoolean(KEY_APPEARANCE_DYNAMIC_COLOR, true))
    val dynamicColorEnabled = _dynamicColorEnabled.asStateFlow()

    private val _customColorEnabled =
        MutableStateFlow(settings.getBoolean(KEY_APPEARANCE_CUSTOM_COLOR_ENABLED, false))
    val customColorEnabled = _customColorEnabled.asStateFlow()

    private val initialSeedColor = settings.getStringOrNull(KEY_APPEARANCE_CUSTOM_PRIMARY)
        ?: settings.getStringOrNull("appearance.customColor.primary")
        ?: "#6750A4"

    private val _customSeedColor = MutableStateFlow(initialSeedColor)
    val customSeedColor = _customSeedColor.asStateFlow()

    // 加密设置状态
    private val _cryptoKey = MutableStateFlow(settings.getString(KEY_CRYPTO_KEY, "J83YldwkAf924SMxRbqhqBq3jaqwsO9x"))
    val cryptoKey = _cryptoKey.asStateFlow()

    private val _cryptoAlgorithm = MutableStateFlow(settings.getString(KEY_CRYPTO_ALGORITHM, "AES/CBC/PKCS5Padding"))
    val cryptoAlgorithm = _cryptoAlgorithm.asStateFlow()

    private val _cryptoKeyAlgorithm = MutableStateFlow(settings.getString(KEY_CRYPTO_KEY_ALGORITHM, "AES"))
    val cryptoKeyAlgorithm = _cryptoKeyAlgorithm.asStateFlow()

    private val _cryptoKeyDigestAlgorithm =
        MutableStateFlow(settings.getString(KEY_CRYPTO_KEY_DIGEST_ALGORITHM, "SHA-256"))
    val cryptoKeyDigestAlgorithm = _cryptoKeyDigestAlgorithm.asStateFlow()

    private val _cryptoIvSize = MutableStateFlow(settings.getInt(KEY_CRYPTO_IV_SIZE, 16))
    val cryptoIvSize = _cryptoIvSize.asStateFlow()

    private val _webrtcWssUrl =
        MutableStateFlow(readStringSetting(KEY_WEBRTC_WSS_URL, LEGACY_WEBRTC_WSS_URL, "ws://10.0.0.168:8443/ws"))
    val webrtcWssUrl = _webrtcWssUrl.asStateFlow()

    private val _webrtcRoomId = MutableStateFlow(
        readStringSetting(
            KEY_WEBRTC_ROOM_ID,
            LEGACY_WEBRTC_ROOM_ID,
            "3gTeBGjLq8USYYOhcnXoagm0_vJ7pf5iuMmYS25e-RE"
        )
    )
    val webrtcRoomId = _webrtcRoomId.asStateFlow()

    private val _webrtcLocalDeviceId = MutableStateFlow(
        readStringSetting(
            KEY_WEBRTC_LOCAL_DEVICE_ID,
            LEGACY_WEBRTC_LOCAL_DEVICE_ID,
            settings.getString(KEY_DEVICE_ID, "")
        )
    )
    val webrtcLocalDeviceId = _webrtcLocalDeviceId.asStateFlow()

    private val _webrtcRemoteDeviceId =
        MutableStateFlow(readStringSetting(KEY_WEBRTC_REMOTE_DEVICE_ID, LEGACY_WEBRTC_REMOTE_DEVICE_ID, ""))
    val webrtcRemoteDeviceId = _webrtcRemoteDeviceId.asStateFlow()

    private val _webrtcStunUrl =
        MutableStateFlow(readStringSetting(KEY_WEBRTC_STUN_URL, LEGACY_WEBRTC_STUN_URL, DEFAULT_WEBRTC_STUN_URL))
    val webrtcStunUrl = _webrtcStunUrl.asStateFlow()

    private val _webrtcTurnUrl =
        MutableStateFlow(readStringSetting(KEY_WEBRTC_TURN_URL, LEGACY_WEBRTC_TURN_URL, DEFAULT_WEBRTC_TURN_URL))
    val webrtcTurnUrl = _webrtcTurnUrl.asStateFlow()

    private val _webrtcTurnUsername = MutableStateFlow(
        readStringSetting(KEY_WEBRTC_TURN_USERNAME, LEGACY_WEBRTC_TURN_USERNAME, DEFAULT_WEBRTC_TURN_USERNAME)
    )
    val webrtcTurnUsername = _webrtcTurnUsername.asStateFlow()

    private val _webrtcTurnPassword = MutableStateFlow(
        readStringSetting(KEY_WEBRTC_TURN_PASSWORD, LEGACY_WEBRTC_TURN_PASSWORD, DEFAULT_WEBRTC_TURN_PASSWORD)
    )
    val webrtcTurnPassword = _webrtcTurnPassword.asStateFlow()

    // 保存设备名称
    fun setDeviceName(value: String) {
        settings.putString(KEY_DEVICE_NAME, value)
        _deviceName.value = value
    }

    // 保存文件共享开关
    fun setFileShareEnabled(enabled: Boolean) {
        settings.putBoolean(KEY_FILE_SHARE_ENABLED, enabled)
        _fileShareEnabled.value = enabled
    }

    // 保存文件共享端口
    fun setFileSharePort(port: Int) {
        settings.putInt(KEY_FILE_SHARE_PORT, port)
        _fileSharePort.value = port
    }

    // 保存自动授权设备连接开关
    fun setFileShareAutoAuthorizeDeviceConnect(enabled: Boolean) {
        settings.putBoolean(KEY_FILE_SHARE_AUTO_AUTHORIZE_DEVICE_CONNECT, enabled)
        _fileShareAutoAuthorizeDeviceConnect.value = enabled
    }

    // 保存自动授权设备连接默认角色ID
    fun setFileShareAutoAuthorizeRoleId(roleId: Long) {
        settings.putLong(KEY_FILE_SHARE_AUTO_AUTHORIZE_ROLE_ID, roleId)
        _fileShareAutoAuthorizeRoleId.value = roleId
    }

    // 保存远程打开提示开关
    fun setRemoteOpenConfirmEnabled(enabled: Boolean) {
        settings.putBoolean(KEY_REMOTE_OPEN_CONFIRM, enabled)
        _remoteOpenConfirmEnabled.value = enabled
    }

    // 保存远程下载目录
    fun setRemoteOpenDownloadDirectory(path: String) {
        settings.putString(KEY_REMOTE_OPEN_DOWNLOAD_DIR, path)
        _remoteOpenDownloadDirectory.value = path
    }

    // EasyFileShare 设置方法
    // 保存快捷分享端口
    fun setEasyFileSharePort(port: Int) {
        settings.putInt(KEY_EASY_FILE_SHARE_PORT, port)
        _easyFileSharePort.value = port
    }

    // 保存快捷分享自动启动开关
    fun setEasyFileShareAutoStart(autoStart: Boolean) {
        if (autoStart && _easyFileShareAutoStartOnOpen.value) {
            setEasyFileShareAutoStartOnOpen(false)
        }
        settings.putBoolean(KEY_EASY_FILE_SHARE_AUTO_START, autoStart)
        _easyFileShareAutoStart.value = autoStart
    }

    // 保存打开页面自动启动开关
    fun setEasyFileShareAutoStartOnOpen(autoStart: Boolean) {
        if (autoStart && _easyFileShareAutoStart.value) {
            setEasyFileShareAutoStart(false)
        }
        settings.putBoolean(KEY_EASY_FILE_SHARE_AUTO_START_ON_OPEN, autoStart)
        _easyFileShareAutoStartOnOpen.value = autoStart
    }

    // 保存快捷分享默认路径
    fun setEasyFileShareSharePaths(paths: List<String>) {
        val distinctPaths = paths.distinct()
        settings.putString(KEY_EASY_FILE_SHARE_SHARE_PATHS, json.encodeToString(distinctPaths))
        _easyFileShareSharePaths.value = distinctPaths
    }

    // 保存退出自动停止开关
    fun setEasyFileShareAutoStopOnExit(autoStop: Boolean) {
        settings.putBoolean(KEY_EASY_FILE_SHARE_AUTO_STOP_ON_EXIT, autoStop)
        _easyFileShareAutoStopOnExit.value = autoStop
    }

    // 保存自动同意开关
    fun setEasyFileShareAutoApprove(autoApprove: Boolean) {
        settings.putBoolean(KEY_EASY_FILE_SHARE_AUTO_APPROVE, autoApprove)
        _easyFileShareAutoApprove.value = autoApprove
    }

    // 保存密码访问开关
    fun setEasyFileSharePasswordAccess(passwordAccess: Boolean) {
        settings.putBoolean(KEY_EASY_FILE_SHARE_PASSWORD_ACCESS, passwordAccess)
        _easyFileSharePasswordAccess.value = passwordAccess
    }

    // 保存加密开关
    fun setEasyFileShareEncryption(encryption: Boolean) {
        settings.putBoolean(KEY_EASY_FILE_SHARE_ENCRYPTION, encryption)
        _easyFileShareEncryption.value = encryption
    }

    // 保存隐藏文件开关
    fun setEasyFileShareHideFile(hideFile: Boolean) {
        settings.putBoolean(KEY_EASY_FILE_SHARE_HIDE_FILE, hideFile)
        _easyFileShareHideFile.value = hideFile
    }

    // 保存同设备自动授权开关
    fun setEasyFileShareAutoAuthorizeSameDevice(autoAuthorize: Boolean) {
        settings.putBoolean(KEY_EASY_FILE_SHARE_AUTO_AUTHORIZE_SAME_DEVICE, autoAuthorize)
        _easyFileShareAutoAuthorizeSameDevice.value = autoAuthorize
    }

    // 保存点按发送开关
    fun setEasyFileShareTapToSend(enabled: Boolean) {
        settings.putBoolean(KEY_EASY_FILE_SHARE_TAP_TO_SEND, enabled)
        _easyFileShareTapToSend.value = enabled
    }

    // 保存设备端隐藏文件开关
    fun setEasyFileShareDeviceHideFile(enabled: Boolean) {
        settings.putBoolean(KEY_EASY_FILE_SHARE_DEVICE_HIDE_FILE, enabled)
        _easyFileShareDeviceHideFile.value = enabled
    }

    // 保存允许其他设备分享给我开关
    fun setEasyFileShareAllowDeviceShare(enabled: Boolean) {
        settings.putBoolean(KEY_EASY_FILE_SHARE_ALLOW_DEVICE_SHARE, enabled)
        _easyFileShareAllowDeviceShare.value = enabled
    }

    // 保存主题模式
    fun setThemeMode(mode: ThemeMode) {
        settings.putString(KEY_APPEARANCE_THEME_MODE, mode.name)
        _themeMode.value = mode
    }

    // 保存动态取色开关
    fun setDynamicColorEnabled(enabled: Boolean) {
        settings.putBoolean(KEY_APPEARANCE_DYNAMIC_COLOR, enabled)
        _dynamicColorEnabled.value = enabled
    }

    // 保存自定义颜色开关
    fun setCustomColorEnabled(enabled: Boolean) {
        settings.putBoolean(KEY_APPEARANCE_CUSTOM_COLOR_ENABLED, enabled)
        _customColorEnabled.value = enabled
        if (enabled) {
            setDynamicColorEnabled(false)
        }
    }

    // 保存自定义种子色
    fun setCustomSeedColor(value: String) {
        settings.putString(KEY_APPEARANCE_CUSTOM_PRIMARY, value)
        _customSeedColor.value = value
    }

    // 加密设置方法
    // 保存加密密钥
    fun setCryptoKey(key: String) {
        settings.putString(KEY_CRYPTO_KEY, key)
        _cryptoKey.value = key
    }

    // 保存加密算法
    fun setCryptoAlgorithm(algorithm: String) {
        settings.putString(KEY_CRYPTO_ALGORITHM, algorithm)
        _cryptoAlgorithm.value = algorithm
    }

    // 保存密钥算法
    fun setCryptoKeyAlgorithm(keyAlgorithm: String) {
        settings.putString(KEY_CRYPTO_KEY_ALGORITHM, keyAlgorithm)
        _cryptoKeyAlgorithm.value = keyAlgorithm
    }

    // 保存摘要算法
    fun setCryptoKeyDigestAlgorithm(keyDigestAlgorithm: String) {
        settings.putString(KEY_CRYPTO_KEY_DIGEST_ALGORITHM, keyDigestAlgorithm)
        _cryptoKeyDigestAlgorithm.value = keyDigestAlgorithm
    }

    // 保存 IV 大小
    fun setCryptoIvSize(ivSize: Int) {
        settings.putInt(KEY_CRYPTO_IV_SIZE, ivSize)
        _cryptoIvSize.value = ivSize
    }

    fun setWebRtcWssUrl(value: String) {
        settings.putString(KEY_WEBRTC_WSS_URL, value)
        _webrtcWssUrl.value = value
    }

    fun setWebRtcRoomId(value: String) {
        settings.putString(KEY_WEBRTC_ROOM_ID, value)
        _webrtcRoomId.value = value
    }

    fun setWebRtcLocalDeviceId(value: String) {
        settings.putString(KEY_WEBRTC_LOCAL_DEVICE_ID, value)
        _webrtcLocalDeviceId.value = value
    }

    fun setWebRtcRemoteDeviceId(value: String) {
        settings.putString(KEY_WEBRTC_REMOTE_DEVICE_ID, value)
        _webrtcRemoteDeviceId.value = value
    }

    fun setWebRtcStunUrl(value: String) {
        settings.putString(KEY_WEBRTC_STUN_URL, value)
        _webrtcStunUrl.value = value
    }

    fun setWebRtcTurnUrl(value: String) {
        settings.putString(KEY_WEBRTC_TURN_URL, value)
        _webrtcTurnUrl.value = value
    }

    fun setWebRtcTurnUsername(value: String) {
        settings.putString(KEY_WEBRTC_TURN_USERNAME, value)
        _webrtcTurnUsername.value = value
    }

    fun setWebRtcTurnPassword(value: String) {
        settings.putString(KEY_WEBRTC_TURN_PASSWORD, value)
        _webrtcTurnPassword.value = value
    }

    // 解析分享路径配置
    private fun parseSharePaths(raw: String): List<String> {
        if (raw.isBlank()) {
            return emptyList()
        }
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrElse { emptyList() }
    }
}
