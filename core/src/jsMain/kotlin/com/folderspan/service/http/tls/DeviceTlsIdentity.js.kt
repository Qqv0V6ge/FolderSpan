package com.folderspan.service.http.tls

actual object DeviceTlsIdentity {
    actual fun loadOrCreate(): DeviceTlsIdentityInfo = DeviceTlsIdentityInfo("")

    actual fun signChallengePayload(payload: ByteArray): DeviceTlsChallengeProof? = null

    actual fun verifyChallengeProof(
        payload: ByteArray,
        certificate: ByteArray,
        signature: ByteArray,
    ): String? = null
}
