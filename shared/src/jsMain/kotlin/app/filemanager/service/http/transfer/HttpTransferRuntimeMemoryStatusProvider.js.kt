package app.filemanager.service.http.transfer

internal actual object HttpTransferRuntimeMemoryStatusProvider {
    actual fun sample(): HttpTransferRuntimeMemoryStatus =
        HttpTransferRuntimeMemoryStatus.unknown()
}
