package com.folderspan.service.webui

import com.folderspan.ui.state.sharedSnapshotState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.folderspan.data.file.PathInfo

object WebUiAttachment {
    var mode by sharedSnapshotState { mutableStateOf(WebUiMode.Native) }
    var showConnectionDialog by sharedSnapshotState { mutableStateOf(false) }
    var target: WebUiRuntimeAddress? = null
    var connected by sharedSnapshotState { mutableStateOf(false) }
    var hasSession by sharedSnapshotState { mutableStateOf(false) }
    var stale by sharedSnapshotState { mutableStateOf(false) }
    var plaintextHttp = false
    var pathSeparator = "/"
    var homePath = "/"
    var cachePath = "/tmp"
    var rootPaths: List<PathInfo> = emptyList()
    var hostInfo: WebUiHostInfo? = null
    var sessionToken = ""
    var sessionGeneration by sharedSnapshotState { mutableStateOf(0L) }
        private set

    private var hostTarget: WebUiRuntimeAddress? = null

    internal val authenticatedHost: WebUiHostInfo?
        get() = hostInfo?.takeIf {
            target != null && target === hostTarget && hasSession && connected && !stale && sessionToken.isNotBlank()
        }

    internal fun advanceSessionGeneration() {
        sessionGeneration++
        hostTarget = null
        hostInfo = null
    }

    val isAttached get() = mode == WebUiMode.Attached

    fun applyHostInfo(host: WebUiHostInfo) {
        hostTarget = target
        hostInfo = host
        pathSeparator = host.separator
        homePath = host.home
        cachePath = host.cache
        rootPaths = host.roots
    }

    fun reset() {
        advanceSessionGeneration()
        mode = WebUiMode.Native
        showConnectionDialog = false
        target = null
        connected = false
        hasSession = false
        stale = false
        plaintextHttp = false
        pathSeparator = "/"
        homePath = "/"
        cachePath = "/tmp"
        rootPaths = emptyList()
        sessionToken = ""
        hostInfo = null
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
