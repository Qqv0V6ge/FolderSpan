package com.folderspan

import com.folderspan.data.main.device.DeviceType
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.http.getNetworkInterfacesInfo
import com.folderspan.service.http.server.selectPreferredAdvertisedIpv4Host
import com.folderspan.service.http.tls.currentDeviceTlsFingerprint
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import com.russhwolf.settings.PreferencesSettings
import com.russhwolf.settings.Settings
import org.jasypt.encryption.pbe.StandardPBEStringEncryptor
import java.net.InetAddress
import java.util.*
import java.util.prefs.Preferences

internal val isMacOs: Boolean = run {
    val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.US)
    osName.contains("mac") || osName.contains("darwin")
}
internal val isMacAppBundle: Boolean = run {
    val marker = ".app/Contents"
    val javaHome = System.getProperty("java.home").orEmpty()
    val classPath = System.getProperty("java.class.path").orEmpty()
    val userDir = System.getProperty("user.dir").orEmpty()
    listOf(javaHome, classPath, userDir).any { item ->  item.contains(marker) }
}


actual fun createSettings(): Settings {
    val encryptor = StandardPBEStringEncryptor()
    encryptor.setPasswordCharArray("your password".toCharArray())
    val preferences = Preferences.userRoot()

    if (preferences.get(SettingsUtils.KEY_DEVICE_NAME, "").isEmpty()) {
        preferences.put(SettingsUtils.KEY_DEVICE_NAME, "${System.getProperty("user.name")}-${System.getProperty("os.name")}")
    }
    if (preferences.get(SettingsUtils.KEY_DEVICE_ID, "").isEmpty()) {
        val deviceId = encryptor.encrypt(UUID.randomUUID().toString().replace("-", "O"))
        preferences.put(SettingsUtils.KEY_DEVICE_ID, deviceId.replace("+", "Y").replace("/", "L"))
    }
    return PreferencesSettings(preferences)
}

actual val PlatformType: DeviceType = DeviceType.JVM

actual fun currentOsName(): String = System.getProperty("os.name").orEmpty()

actual fun getSocketDevice(): SocketDevice {
    val settings = createSettings()
    val currentHost = runCatching { InetAddress.getLocalHost().hostAddress }.getOrDefault("127.0.0.1")
    val interfaces = runCatching { getNetworkInterfacesInfo() }.getOrDefault(emptyList())
    val host = selectPreferredAdvertisedIpv4Host(
        currentHost = currentHost,
        interfaces = interfaces,
    )
    return SocketDevice(
        id = settings.getString(SettingsUtils.KEY_DEVICE_ID, ""),
        name = settings.getString(SettingsUtils.KEY_DEVICE_NAME, ""),
        pathSeparator = PathUtils.getPathSeparator(),
        host = host,
        port = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        httpsPort = settings.getInt(SettingsUtils.KEY_FILE_SHARE_PORT, 12040),
        tlsFingerprintSha256 = currentDeviceTlsFingerprint(),
        type = PlatformType,
        connectType = ConnectType.UnConnect
    )
}
