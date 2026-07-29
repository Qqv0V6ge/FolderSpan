package com.folderspan.security

/**
 * Prevents an SFTP implementation from exposing authentication material before
 * the live SSH server key has been matched against the enrolled known-host key.
 */
class SftpCredentialReleaseGate {
    private var hostAuthenticated = false

    fun markHostAuthenticated() {
        hostAuthenticated = true
    }

    fun <T> releaseCredential(block: () -> T): T {
        if (!hostAuthenticated) {
            throw SecurityBoundaryException(
                code = "SFTP_HOST_UNAUTHENTICATED",
                message = "SFTP credentials cannot be released before host-key authentication",
            )
        }
        return block()
    }
}
