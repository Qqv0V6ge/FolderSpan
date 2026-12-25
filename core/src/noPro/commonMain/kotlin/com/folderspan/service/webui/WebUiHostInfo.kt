package com.folderspan.service.webui

import com.folderspan.data.file.PathInfo
import kotlinx.serialization.Serializable

@Serializable
data class WebUiHostInfo(
    val separator: String,
    val home: String,
    val cache: String,
    val app: String,
    val roots: List<PathInfo>,
    val interfaces: List<com.folderspan.service.http.NetworkInterfaceInfo> = emptyList(),
    val fingerprint: String = "",
    val publicKey: String = "",
    val compressionCodecs: List<Int> = emptyList(),
    val caseInsensitive: Boolean = false,
    val sensitivePaths: List<WebUiSensitivePath> = emptyList(),
    val deviceId: String = "",
    val deviceName: String = "",
    val deviceCertificatePem: String = "",
    val downloadManager: WebUiDownloadCapability? = null,
    val os: String = "",
    val osVersion: String = "",
    val arch: String = "",
    val deviceType: String = "",
    val directories: Map<String, String> = emptyMap(),
)
