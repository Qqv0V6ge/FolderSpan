package com.folderspan.service.file

import com.folderspan.security.NetworkSecurityDefaults
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.milliseconds

enum class RemoteCopyStatus {
    Running,
    Paused,
    Cancelled,
}

object RemoteCopyControlRegistry {
    private val mutex = Mutex()
    private val registrations = mutableMapOf<String, RemoteCopyRegistration>()

    suspend fun register(requestId: String, ownerSession: String): Boolean {
        if (requestId.isBlank() || ownerSession.isBlank()) return false
        return mutex.withLock {
            if (
                registrations.containsKey(requestId) ||
                registrations.size >= NetworkSecurityDefaults.networkWork.maxPendingActions ||
                registrations.values.count { registration ->
                    constantTimeEquals(registration.ownerSession, ownerSession)
                } >= REMOTE_COPY_MAX_PENDING_PER_OWNER
            ) {
                false
            } else {
                registrations[requestId] = RemoteCopyRegistration(
                    ownerSession = ownerSession,
                    status = RemoteCopyStatus.Running,
                )
                true
            }
        }
    }

    suspend fun update(
        requestId: String,
        ownerSession: String,
        status: RemoteCopyStatus,
    ): Boolean {
        return requestId.isNotBlank() && ownerSession.isNotBlank() && mutex.withLock {
            val registration = registrations[requestId]
            if (registration == null || !constantTimeEquals(registration.ownerSession, ownerSession)) {
                false
            } else {
                registrations[requestId] = registration.copy(status = status)
                true
            }
        }
    }

    suspend fun awaitRunning(
        requestId: String,
        ownerSession: String,
        maxPauseDurationMs: Long = NetworkSecurityDefaults.networkWork.maxDurationMs,
        onPaused: (suspend () -> Unit)? = null,
    ): Boolean {
        if (requestId.isBlank() || ownerSession.isBlank()) return false
        require(maxPauseDurationMs in 1L..NetworkSecurityDefaults.networkWork.maxDurationMs)
        var pauseNotified = false
        val result = withTimeoutOrNull<Boolean>(maxPauseDurationMs) {
            while (true) {
                val status = mutex.withLock {
                    registrations[requestId]
                        ?.takeIf { registration ->
                            constantTimeEquals(registration.ownerSession, ownerSession)
                        }
                        ?.status
                }
                if (status == null) return@withTimeoutOrNull false
                when (status) {
                    RemoteCopyStatus.Running -> return@withTimeoutOrNull true
                    RemoteCopyStatus.Paused -> {
                        if (!pauseNotified) {
                            onPaused?.invoke()
                            pauseNotified = true
                        }
                        delay(150.milliseconds)
                    }

                    RemoteCopyStatus.Cancelled -> return@withTimeoutOrNull false
                }
            }
            @Suppress("UNREACHABLE_CODE")
            false
        }
        if (result != null) return result
        remove(requestId, ownerSession)
        return false
    }

    suspend fun status(requestId: String, ownerSession: String): RemoteCopyStatus? {
        if (requestId.isBlank() || ownerSession.isBlank()) return null
        return mutex.withLock {
            registrations[requestId]
                ?.takeIf { registration -> constantTimeEquals(registration.ownerSession, ownerSession) }
                ?.status
        }
    }

    suspend fun remove(requestId: String, ownerSession: String): Boolean {
        if (requestId.isBlank() || ownerSession.isBlank()) return false
        return mutex.withLock {
            val registration = registrations[requestId] ?: return@withLock false
            if (!constantTimeEquals(registration.ownerSession, ownerSession)) {
                false
            } else {
                registrations.remove(requestId)
                true
            }
        }
    }

    suspend fun removeOwner(ownerSession: String): Int {
        if (ownerSession.isBlank()) return 0
        return mutex.withLock {
            val ownedRequestIds = registrations
                .filterValues { registration ->
                    constantTimeEquals(registration.ownerSession, ownerSession)
                }
                .keys
            ownedRequestIds.forEach(registrations::remove)
            ownedRequestIds.size
        }
    }

    private fun constantTimeEquals(left: String, right: String): Boolean {
        val leftBytes = left.encodeToByteArray()
        val rightBytes = right.encodeToByteArray()
        var difference = leftBytes.size xor rightBytes.size
        repeat(maxOf(leftBytes.size, rightBytes.size)) { index ->
            val leftByte = leftBytes.getOrNull(index)?.toInt() ?: 0
            val rightByte = rightBytes.getOrNull(index)?.toInt() ?: 0
            difference = difference or (leftByte xor rightByte)
        }
        return difference == 0
    }
}

private data class RemoteCopyRegistration(
    val ownerSession: String,
    val status: RemoteCopyStatus,
)

internal val REMOTE_COPY_MAX_PENDING_PER_OWNER: Int =
    maxOf(1, NetworkSecurityDefaults.networkWork.maxPendingActions / 4)
