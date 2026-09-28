package com.folderspan.service.webui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.data.main.share.Share
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.file.FileEndpointTreeSummary
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Process-wide attached-web hooks. JVM runtimes leave [host] null so Local uses the host filesystem.
 * Browser clients always attach to a runtime before exposing business operations.
 */
object WebUiAttachment {
    var mode by mutableStateOf(WebUiMode.Native)
    var showConnectionDialog by mutableStateOf(false)
    var target: WebUiRuntimeAddress? = null
    var connected by mutableStateOf(false)
    var hasSession by mutableStateOf(false)
    var stale by mutableStateOf(false)
    var plaintextHttp: Boolean = false
    var pathSeparator: String = "/"
    var homePath: String = "/"
    var cachePath: String = "/tmp"
    var rootPaths: List<PathInfo> = emptyList()
    var host: WebUiAttachedHost? = null
    var sessionToken: String = ""
    var lastSnapshot: WebUiSnapshot? = null
    val devices = MutableStateFlow(WebUiDevicesSnapshot())
    val deviceError = MutableStateFlow<String?>(null)

    val isAttached: Boolean get() = mode == WebUiMode.Attached

    fun activeHost(): WebUiAttachedHost? = if (isAttached) {
        checkNotNull(host) { "Runtime connection is not ready" }
    } else null

    fun reset() {
        mode = WebUiMode.Native
        target = null
        showConnectionDialog = false
        connected = false
        hasSession = false
        stale = false
        plaintextHttp = false
        pathSeparator = "/"
        homePath = "/"
        cachePath = "/tmp"
        rootPaths = emptyList()
        host = null
        sessionToken = ""
        lastSnapshot = null
        devices.value = WebUiDevicesSnapshot()
        deviceError.value = null
    }

    fun applyHostPaths(snapshot: WebUiSnapshot) {
        val previous = lastSnapshot
        lastSnapshot = if (previous == null) snapshot else snapshot.copy(
            files = if (snapshot.includes("files")) snapshot.files else previous.files,
            roots = if (snapshot.includes("files")) snapshot.roots else previous.roots,
            tasksJson = if (snapshot.includes("tasks")) snapshot.tasksJson else previous.tasksJson,
            networksJson = if (snapshot.includes("networks")) snapshot.networksJson else previous.networksJson,
            settings = if (snapshot.includes("settings")) snapshot.settings else previous.settings,
            devices = if (snapshot.includes("devices")) snapshot.devices else previous.devices,
            mcp = if (snapshot.includes("mcp")) snapshot.mcp else previous.mcp,
            serviceFailures = if (snapshot.includes("services")) snapshot.serviceFailures else previous.serviceFailures,
            populatedDomains = emptyList(),
        )
        if (snapshot.includes("devices")) devices.value = snapshot.devices
        pathSeparator = snapshot.pathSeparator.ifBlank { pathSeparator }
        homePath = snapshot.homePath.ifBlank { homePath }
        cachePath = snapshot.cachePath.ifBlank { cachePath }
        if (snapshot.roots.isNotEmpty()) {
            rootPaths = snapshot.roots
        }
        plaintextHttp = snapshot.plaintextHttp
    }
}

fun joinWebUiPath(parent: String, child: String, separator: String = WebUiAttachment.pathSeparator): String {
    val sep = separator.ifBlank { "/" }
    val trimmedChild = child.trim().trimStart('/', '\\')
    if (child.startsWith("/") || (sep == "\\" && child.length >= 2 && child[1] == ':')) {
        return child
    }
    if (parent.isBlank() || parent == sep) {
        return if (sep == "\\") child else "$sep$trimmedChild".replace("//", "/")
    }
    return if (parent.endsWith('/') || parent.endsWith('\\') || parent.endsWith(sep)) {
        parent + trimmedChild
    } else {
        parent + sep + trimmedChild
    }
}

fun joinWebUiRelative(directory: String, relativePath: String, separator: String = WebUiAttachment.pathSeparator): String {
    val sep = separator.ifBlank { "/" }
    val normalized = relativePath.replace('/', sep.first()).replace('\\', sep.first())
    return joinWebUiPath(directory, normalized, sep)
}

interface WebUiAttachedHost {
    suspend fun deviceIntent(intent: WebUiIntent): WebUiSnapshot
    suspend fun list(
        protocol: String,
        sourceId: String,
        path: String,
        onBatch: suspend (List<FileSimpleInfo>) -> Unit = {},
    ): Result<List<FileSimpleInfo>>
    suspend fun fileInfo(endpoint: FileEndpointRef, path: String): Result<FileSimpleInfo>
    suspend fun fileDetails(endpoint: FileEndpointRef, path: String): Result<FileInfo>
    suspend fun fileRoots(endpoint: FileEndpointRef): Result<List<PathInfo>>
    suspend fun summarizeFiles(
        endpoint: FileEndpointRef,
        paths: List<String>,
        onProgress: suspend (FileEndpointTreeSummary) -> Unit = {},
    ): Result<FileEndpointTreeSummary>

    suspend fun createDirectory(path: String, name: String, protocol: String = "Local", sourceId: String = ""): Result<Boolean>
    suspend fun createFile(path: String, name: String, protocol: String = "Local", sourceId: String = ""): Result<Boolean>
    suspend fun rename(path: String, oldName: String, newName: String, protocol: String = "Local", sourceId: String = ""): Result<Boolean>
    suspend fun submitDelete(paths: List<String>, protocol: String = "Local", sourceId: String = ""): Long
    suspend fun submitCopy(sources: List<String>, targetPath: String, protocol: String = "Local", sourceId: String = "", targetProtocol: String = protocol, targetSourceId: String = sourceId): Long
    suspend fun submitMove(sources: List<String>, targetPath: String, protocol: String = "Local", sourceId: String = "", targetProtocol: String = protocol, targetSourceId: String = sourceId): Long
    fun pauseTask(taskKey: Long)
    fun resumeTask(taskKey: Long)
    fun cancelTask(taskKey: Long)
    fun retryTask(taskKey: Long)
    suspend fun connectNetwork(id: Long)
    suspend fun configureMcp(enabled: Boolean, port: Int, lanAccess: Boolean)
    suspend fun setSetting(key: String, value: String)
    suspend fun uploadDropped(target: FileLocator, bytes: ByteArray, size: Long, lastModified: Long)
    fun releaseTemporary(paths: List<String>)
    suspend fun refreshSnapshot(): WebUiSnapshot?
}

fun DiskBase.webUiEndpoint(): FileEndpointRef = when (this) {
    is Local -> FileEndpointRef(FileProtocol.Local)
    is Device -> FileEndpointRef(FileProtocol.Device, id)
    is NetworkAccess -> FileEndpointRef(FileProtocol.Network, protocolId)
    is Share -> FileEndpointRef(FileProtocol.Share, id)
    else -> throw IllegalArgumentException("unsupported file endpoint")
}
