package app.filemanager.service.http.client

import app.filemanager.data.file.FileProtocol

internal fun shouldUseDevicePathArchiveTransfer(
    sourceProtocol: FileProtocol,
    destinationProtocol: FileProtocol,
    encryptedHttpTransport: Boolean,
): Boolean {
    return !encryptedHttpTransport && ((sourceProtocol == FileProtocol.Device && destinationProtocol == FileProtocol.Local) ||
            (sourceProtocol == FileProtocol.Local && destinationProtocol == FileProtocol.Device))
}

internal fun shouldUseShareArchiveTransfer(encryptedHttpTransport: Boolean): Boolean =
    !encryptedHttpTransport
