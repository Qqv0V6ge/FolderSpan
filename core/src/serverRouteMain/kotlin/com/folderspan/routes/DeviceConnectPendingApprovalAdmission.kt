package com.folderspan.routes

import com.folderspan.security.NetworkSecurityDefaults
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class DeviceConnectPendingApprovalAdmission(
    private val maxPending: Int =
        NetworkSecurityDefaults.networkWork.reservedControlConnections.coerceAtLeast(1),
    private val maxPendingPerSource: Int =
        (NetworkSecurityDefaults.networkWork.reservedControlConnections / 4).coerceAtLeast(1),
) {
    private val mutex = Mutex()
    private val pendingBySource = mutableMapOf<String, Int>()
    private var pendingCount: Int = 0

    init {
        require(maxPending > 0)
        require(maxPendingPerSource in 1..maxPending)
    }

    suspend fun tryAcquire(remoteHost: String?): Boolean {
        val source = normalizeSource(remoteHost)
        return mutex.withLock {
            val sourcePending = pendingBySource[source] ?: 0
            if (pendingCount >= maxPending || sourcePending >= maxPendingPerSource) {
                return@withLock false
            }
            pendingCount++
            pendingBySource[source] = sourcePending + 1
            true
        }
    }

    suspend fun release(remoteHost: String?) {
        val source = normalizeSource(remoteHost)
        mutex.withLock {
            val sourcePending = pendingBySource[source] ?: return@withLock
            if (sourcePending <= 1) {
                pendingBySource.remove(source)
            } else {
                pendingBySource[source] = sourcePending - 1
            }
            pendingCount = (pendingCount - 1).coerceAtLeast(0)
        }
    }

    private fun normalizeSource(remoteHost: String?): String {
        return remoteHost
            ?.trim()
            ?.lowercase()
            ?.take(MAX_SOURCE_LENGTH)
            ?.takeIf(String::isNotEmpty)
            ?: UNKNOWN_SOURCE
    }

    private companion object {
        const val MAX_SOURCE_LENGTH = 128
        const val UNKNOWN_SOURCE = "<unknown>"
    }
}
