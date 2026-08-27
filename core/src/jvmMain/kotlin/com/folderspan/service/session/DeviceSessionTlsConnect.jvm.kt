package com.folderspan.service.session

internal actual fun connectPinnedDeviceSessionChannel(
    host: String,
    port: Int,
    expectedFingerprintSha256: String,
): DeviceSessionByteChannel {
    return JvmDeviceSessionByteChannel(
        createPinnedDeviceSessionSocket(host, port, expectedFingerprintSha256),
    )
}
