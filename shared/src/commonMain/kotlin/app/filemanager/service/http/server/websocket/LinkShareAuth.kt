package app.filemanager.service.http.server.websocket

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.Device
import app.filemanager.extensions.getClientDeviceInfo
import app.filemanager.service.http.server.websocket.hasSameHost
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.SettingsUtils
import io.ktor.server.application.*
import io.ktor.server.request.*

fun ApplicationCall.resolveLinkShareAuth(
    fileShareState: FileShareState
): app.filemanager.service.http.server.websocket.LinkShareAuthOutcome {
    val device = this.getClientDeviceInfo() ?: return _root_ide_package_.app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Invalid("缺少 User-Agent")

    if (fileShareState.rejectedLinkShareDevices.contains(device)) {
        return _root_ide_package_.app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Rejected(device)
    }

    fileShareState.authorizedLinkShareDevices[device]?.let { shared ->
        return _root_ide_package_.app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Authorized(device, shared)
    }

    if (fileShareState.autoAuthorizeSameDevice.value) {
        val sameHostAuthorized = fileShareState.authorizedLinkShareDevices.entries
            .firstOrNull { item ->  item.key.hasSameHost(device) }
        if (sameHostAuthorized != null) {
            fileShareState.authorizedLinkShareDevices[device] = sameHostAuthorized.value
            val toRemove = fileShareState.pendingLinkShareDevices.filter { item ->  item.hasSameHost(device) }
            if (toRemove.isNotEmpty()) {
                fileShareState.removePendingLinkShareDevices(toRemove)
            }
            return _root_ide_package_.app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Authorized(device, sameHostAuthorized.value)
        }
    }

    if (fileShareState.autoApprove.value) {
        fileShareState.authorizedLinkShareDevices[device] =
            Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
        return _root_ide_package_.app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Authorized(device, fileShareState.authorizedLinkShareDevices[device]!!)
    }

    if (
        !fileShareState.pendingLinkShareDevices.contains(device) &&
        !fileShareState.authorizedLinkShareDevices.containsKey(device)
    ) {
        fileShareState.addPendingLinkShareDevice(device)
    }

    val connectPassword = fileShareState.connectPassword.value
    if (connectPassword.isNotEmpty() && !fileShareState.authorizedLinkShareDevices.containsKey(device)) {
        val incomingPassword = request.queryParameters["pwd"]
        if (incomingPassword != connectPassword) {
            return _root_ide_package_.app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.PasswordRequired(device)
        } else {
            fileShareState.removePendingLinkShareDevice(device.id)
            fileShareState.authorizedLinkShareDevices[device] =
                Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
            return _root_ide_package_.app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Authorized(device, fileShareState.authorizedLinkShareDevices[device]!!)
        }
    }

    fileShareState.authorizedLinkShareDevices[device]?.let { shared ->
        return _root_ide_package_.app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Authorized(device, shared)
    }

    return _root_ide_package_.app.filemanager.service.http.server.websocket.LinkShareAuthOutcome.Waiting(device)
}

sealed class LinkShareAuthOutcome {
    data class Authorized(val device: Device, val sharedFiles: Pair<Boolean, List<FileSimpleInfo>>) :
        LinkShareAuthOutcome()

    data class Waiting(val device: Device) : LinkShareAuthOutcome()
    data class PasswordRequired(val device: Device) : LinkShareAuthOutcome()
    data class Rejected(val device: Device) : LinkShareAuthOutcome()
    data class Invalid(val reason: String) : LinkShareAuthOutcome()
}

fun Device.hasSameHost(other: Device): Boolean {
    return id == other.id
}
