package com.folderspan.service.path

import kotlinx.coroutines.flow.MutableStateFlow

/** Optional binary RPC on one authenticated Device Session. Never substitute an ordinary path request. */
interface ScopedDirectoryChannel {
    suspend fun exchange(payload: ByteArray): ByteArray

    companion object {
        const val MAX_PAYLOAD_BYTES = 48 * 1024
    }
}

/** One inbound connection. Consumers must compare peers by identity, even for the same device. */
interface ScopedDirectoryPeer {
    val deviceId: String
    fun active(): Boolean
    suspend fun allows(path: String, write: Boolean): Boolean
}

class ScopedDirectoryDeniedException : Exception("Scoped directory access denied")

/** Hosts without an installed handler leave the method unavailable. */
object ScopedDirectoryService {
    private val registered = MutableStateFlow<(suspend (ScopedDirectoryPeer, ByteArray) -> ByteArray)?>(null)

    var handler: (suspend (ScopedDirectoryPeer, ByteArray) -> ByteArray)?
        get() = registered.value
        set(value) {
            if (value == null) registered.value = null
            else check(registered.compareAndSet(null, value)) { "Scoped directory handler already registered" }
        }
}
