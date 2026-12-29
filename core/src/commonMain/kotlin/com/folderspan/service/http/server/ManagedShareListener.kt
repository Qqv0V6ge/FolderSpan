package com.folderspan.service.http.server

import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponseBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class ShareListenerState(
    val port: Int?,
    val revision: Long,
    val activeRequests: Int,
    val error: String?,
    val unverifiedHostTransfer: Boolean = false,
)

/** Stop admitting new work before rechecking the exact set of requests the user reviewed. */
internal class ListenerActivity {
    private data class Traffic(val admitted: Boolean = false, val count: Int = 0, val revision: Long = 0)
    private val traffic = MutableStateFlow(Traffic())
    private val unverifiedHostTransfer = MutableStateFlow(false)
    fun admission(enabled: Boolean) = traffic.update { it.copy(admitted = enabled) }

    fun state(port: Int?, revision: Long, error: String?): ShareListenerState {
        val current = traffic.value
        return ShareListenerState(port, revision + current.revision, current.count, error, unverifiedHostTransfer.value)
    }

    suspend fun <T> track(block: suspend () -> T): T {
        traffic.update {
            check(it.admitted) { "Listener is changing" }
            it.copy(count = it.count + 1, revision = it.revision + 1)
        }
        return try {
            block()
        } finally {
            traffic.update { it.copy(count = it.count - 1, revision = it.revision + 1) }
        }
    }

    suspend fun http(block: suspend () -> LinkShareHttpResponse): LinkShareHttpResponse {
        return track {
            val response = block()
            val body = response.body as? LinkShareHttpResponseBody.Stream ?: return@track response
            // The Rust host can deliver a file without invoking this writer or reporting completion.
            if (body.hostFileRange != null) unverifiedHostTransfer.value = true
            response.copy(body = body.copy(writer = { track { body.writer(this) } }))
        }
    }
}

/** All UI, startup and delegated changes share a single listener owner and transition lock. */
internal class ManagedShareListener(
    private val onRunning: (Boolean) -> Unit = {},
    private val create: (ListenerActivity, (Boolean) -> Unit) -> HttpShareFileServerInterface,
) : HttpShareFileServerInterface {
    private data class Active(val server: HttpShareFileServerInterface, val port: Int, val activity: ListenerActivity)
    private val lock = Mutex()
    private val current = MutableStateFlow<Active?>(null)
    private var revision = 0L
    private var lastError: String? = null

    override fun isRunning() = current.value?.server?.isRunning() == true
    suspend fun state(): ShareListenerState = lock.withLock { snapshot() }

    private fun snapshot(): ShareListenerState {
        val active = current.value
        return active?.activity?.state(active.port.takeIf { active.server.isRunning() }, revision, lastError)
            ?: ShareListenerState(null, revision, 0, lastError)
    }

    override suspend fun start(port: Int) {
        lock.withLock {
            if (!isRunning()) replace(port)
        }
    }

    override suspend fun stop() {
        lock.withLock { stopCurrent() }
    }

    suspend fun change(
        action: String,
        port: Int?,
        verify: (ShareListenerState) -> Unit,
        savePort: (Int) -> Unit,
    ) = lock.withLock {
        val previous = current.value
        previous?.activity?.admission(false)
        try {
            verify(snapshot())
            when (action) {
                "start" -> replace(checkNotNull(port))
                "stop" -> stopCurrent()
                "restart" -> {
                    val oldPort = checkNotNull(previous).port
                    stopCurrent()
                    try {
                        replace(oldPort)
                    } catch (failure: Throwable) {
                        withContext(NonCancellable) { replace(oldPort) }
                        throw failure
                    }
                }
                "configure" -> replace(checkNotNull(port), { next ->
                    verify(snapshot())
                    savePort(next)
                }, probe = !isRunning())
                else -> error("unknown listener operation")
            }
        } finally {
            current.value?.activity?.admission(true)
        }
    }

    private suspend fun stopCurrent() {
        val old = current.value ?: return
        old.activity.admission(false)
        try {
            withContext(NonCancellable) { old.server.stop() }
            check(!old.server.isRunning())
        } finally {
            if (old.server.isRunning()) old.activity.admission(true)
        }
        revision = snapshot().revision + 1
        current.value = null
        onRunning(false)
    }

    private suspend fun replace(port: Int, savePort: (Int) -> Unit = {}, probe: Boolean = false) {
        val previous = current.value
        if (previous?.port == port && previous.server.isRunning()) {
            savePort(port)
            return
        }
        val activity = ListenerActivity()
        val server = create(activity) { running ->
            if (current.value?.activity === activity) onRunning(running)
        }
        try {
            // Bind the candidate first. A failed bind never tears down the existing listener.
            server.start(port)
            check(server.isRunning()) { "Listener did not start" }
            savePort(port)
            if (probe) {
                withContext(NonCancellable) { server.stop() }
            } else {
                revision = snapshot().revision + 1
                current.value = Active(server, port, activity)
                activity.admission(true)
                onRunning(true)
                if (previous != null) withContext(NonCancellable) { previous.server.stop() }
            }
            lastError = null
        } catch (failure: Throwable) {
            if (current.value?.activity !== activity) withContext(NonCancellable) { server.stop() }
            if (failure !is CancellationException) lastError = if (failure.isPortInUseFailure()) "conflict" else "start_failed"
            throw failure
        }
    }
}
