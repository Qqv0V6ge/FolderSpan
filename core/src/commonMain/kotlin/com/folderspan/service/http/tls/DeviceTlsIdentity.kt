package com.folderspan.service.http.tls

data class DeviceTlsIdentityInfo(
    val fingerprintSha256: String
)

expect object DeviceTlsIdentity {
    fun loadOrCreate(): DeviceTlsIdentityInfo

    /** 返回可公开登记的 PEM 公钥；平台不支持时返回 null。 */
    fun publicKeyPem(): String?

    /** 使用本机 TLS 身份私钥签名，私钥不会离开平台身份存储。 */
    fun signSha256WithRsa(payload: ByteArray): String?

    fun verifySha256WithRsa(publicKeyPem: String, payload: ByteArray, signature: String): Boolean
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
