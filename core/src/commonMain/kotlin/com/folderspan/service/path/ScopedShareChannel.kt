package com.folderspan.service.path

import kotlinx.coroutines.flow.MutableStateFlow

/** Only offered by a read-only share session that negotiated ShareReadV1. */
interface ScopedShareChannel {
    suspend fun exchange(payload: ByteArray): ByteArray

    companion object {
        const val MAX_PAYLOAD_BYTES = ScopedDirectoryChannel.MAX_PAYLOAD_BYTES
    }
}

/** Local metadata for the trusted sender-side handler. Never serialize a root or its physical path. */
class ScopedShareRoot(val virtualPath: String, val physicalPath: String, val isDirectory: Boolean)

interface ScopedSharePeer {
    val roots: List<ScopedShareRoot>
    fun active(): Boolean
    suspend fun allows(virtualPath: String): Boolean
}

/** Handlers must accept and return virtual paths only. */
object ScopedShareService {
    private val registered = MutableStateFlow<(suspend (ScopedSharePeer, ByteArray) -> ByteArray)?>(null)

    var handler: (suspend (ScopedSharePeer, ByteArray) -> ByteArray)?
        get() = registered.value
        set(value) {
            if (value == null) registered.value = null
            else check(registered.compareAndSet(null, value)) { "Scoped share handler already registered" }
        }
}
