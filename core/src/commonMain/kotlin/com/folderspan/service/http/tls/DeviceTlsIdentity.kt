package com.folderspan.service.http.tls

data class DeviceTlsIdentityInfo(
    val fingerprintSha256: String
)

data class DeviceTlsChallengeProof(
    val certificate: ByteArray,
    val signature: ByteArray,
)

expect object DeviceTlsIdentity {
    fun loadOrCreate(): DeviceTlsIdentityInfo

    fun signChallengePayload(payload: ByteArray): DeviceTlsChallengeProof?

    fun verifyChallengeProof(
        payload: ByteArray,
        certificate: ByteArray,
        signature: ByteArray,
    ): String?
}

fun currentDeviceTlsFingerprint(): String {
    return runCatching { DeviceTlsIdentity.loadOrCreate().fingerprintSha256 }
        .getOrDefault("")
}

fun normalizeTlsFingerprintSha256(value: String): String {
    return value
        .trim()
        .removePrefix("sha256/")
        .replace(":", "")
        .replace(" ", "")
        .uppercase()
}

const val SERVER_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE = "服务端证书指纹不匹配"
const val DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE = "设备 TLS 证书指纹不匹配"
const val SHARE_DEVICE_CERTIFICATE_FINGERPRINT_MISMATCH_MESSAGE = "共享设备 TLS 证书指纹不匹配"

fun Throwable.containsMessage(expected: String): Boolean {
    var current: Throwable? = this
    while (current != null) {
        if (current.message?.contains(expected) == true) return true
        current = current.cause
    }
    return false
}
