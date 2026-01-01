package app.filemanager.service.http.websocket

import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.main.Device
import app.filemanager.extensions.getClientDeviceInfo
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.utils.SettingsUtils
import io.ktor.server.application.*
import io.ktor.server.request.*

fun ApplicationCall.resolveLinkShareAuth(
    fileShareState: FileShareState
): LinkShareAuthOutcome {
    val device = this.getClientDeviceInfo() ?: return LinkShareAuthOutcome.Invalid("缺少 User-Agent")

    if (fileShareState.rejectedLinkShareDevices.contains(device)) {
        return LinkShareAuthOutcome.Rejected(device)
    }

    fileShareState.authorizedLinkShareDevices[device]?.let { shared ->
        return LinkShareAuthOutcome.Authorized(device, shared)
    }

    if (fileShareState.autoAuthorizeSameDevice.value) {
        val sameHostAuthorized = fileShareState.authorizedLinkShareDevices.entries
            .firstOrNull { it.key.hasSameHost(device) }
        if (sameHostAuthorized != null) {
            fileShareState.authorizedLinkShareDevices[device] = sameHostAuthorized.value
            val toRemove = fileShareState.pendingLinkShareDevices.filter { it.hasSameHost(device) }
            if (toRemove.isNotEmpty()) {
                fileShareState.pendingLinkShareDevices.removeAll(toRemove.toSet())
            }
            return LinkShareAuthOutcome.Authorized(device, sameHostAuthorized.value)
        }
    }

    if (fileShareState.autoApprove.value) {
        fileShareState.authorizedLinkShareDevices[device] =
            Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
        return LinkShareAuthOutcome.Authorized(device, fileShareState.authorizedLinkShareDevices[device]!!)
    }

    if (
        !fileShareState.pendingLinkShareDevices.contains(device) &&
        !fileShareState.authorizedLinkShareDevices.containsKey(device)
    ) {
        fileShareState.pendingLinkShareDevices.add(device)
    }

    val connectPassword = fileShareState.connectPassword.value
    if (connectPassword.isNotEmpty() && !fileShareState.authorizedLinkShareDevices.containsKey(device)) {
        val incomingPassword = request.queryParameters["pwd"]
        if (incomingPassword != connectPassword) {
            return LinkShareAuthOutcome.PasswordRequired(device)
        } else {
            fileShareState.pendingLinkShareDevices.remove(device)
            fileShareState.authorizedLinkShareDevices[device] =
                Pair(SettingsUtils.easyFileShare.getHideFile(), fileShareState.files.toList())
            return LinkShareAuthOutcome.Authorized(device, fileShareState.authorizedLinkShareDevices[device]!!)
        }
    }

    fileShareState.authorizedLinkShareDevices[device]?.let { shared ->
        return LinkShareAuthOutcome.Authorized(device, shared)
    }

    return LinkShareAuthOutcome.Waiting(device)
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
