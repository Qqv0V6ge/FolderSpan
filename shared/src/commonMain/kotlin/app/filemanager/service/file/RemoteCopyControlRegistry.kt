package app.filemanager.service.file

import kotlinx.coroutines.delay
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
    private val statuses = mutableMapOf<String, RemoteCopyStatus>()

    suspend fun register(requestId: String) {
        if (requestId.isBlank()) return
        mutex.withLock {
            statuses[requestId] = RemoteCopyStatus.Running
        }
    }

    suspend fun update(requestId: String, status: RemoteCopyStatus): Boolean {
        if (requestId.isBlank()) return false
        return mutex.withLock {
            if (!statuses.containsKey(requestId)) {
                false
            } else {
                statuses[requestId] = status
                true
            }
        }
    }

    suspend fun awaitRunning(
        requestId: String,
        onPaused: (suspend () -> Unit)? = null,
    ): Boolean {
        if (requestId.isBlank()) return true
        var pauseNotified = false
        while (true) {
            val status = mutex.withLock { statuses[requestId] ?: return false }
            when (status) {
                RemoteCopyStatus.Running -> return true
                RemoteCopyStatus.Paused -> {
                    if (!pauseNotified) {
                        onPaused?.invoke()
                        pauseNotified = true
                    }
                    delay(150.milliseconds)
                }

                RemoteCopyStatus.Cancelled -> return false
            }
        }
    }

    suspend fun remove(requestId: String) {
        if (requestId.isBlank()) return
        mutex.withLock {
            statuses.remove(requestId)
        }
    }
}
