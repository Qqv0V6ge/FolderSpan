package com.folderspan.service.session

import com.folderspan.exception.AuthorityException
import com.folderspan.exception.AuthenticationException
import com.folderspan.service.message.DeviceMessagePersistenceException
import com.folderspan.service.message.DeviceMessageTransferError
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.service.message.DeviceMessageValidationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

internal enum class DeviceSessionEndpointRole(
    val firstRequestId: Int,
    val expectedRemoteRequestParity: Int,
) {
    Client(firstRequestId = 1, expectedRemoteRequestParity = 0),
    Server(firstRequestId = 2, expectedRemoteRequestParity = 1),
}

internal fun deviceSessionRpcStatus(error: Throwable): Int = when (error) {
    is AuthenticationException -> DEVICE_SESSION_RPC_UNAUTHORIZED
    is AuthorityException -> DEVICE_SESSION_RPC_FORBIDDEN
    is DeviceMessageValidationException, is IllegalArgumentException -> DEVICE_SESSION_RPC_BAD_REQUEST
    is DeviceMessagePersistenceException -> DEVICE_SESSION_RPC_INTERNAL
    is DeviceMessageTransferException -> when (error.error) {
        DeviceMessageTransferError.Offline,
        DeviceMessageTransferError.Unauthorized -> DEVICE_SESSION_RPC_UNAUTHORIZED
        DeviceMessageTransferError.RateLimited -> DEVICE_SESSION_RPC_RATE_LIMITED
        DeviceMessageTransferError.DuplicateConflict,
        DeviceMessageTransferError.TransferAlreadyActive -> DEVICE_SESSION_RPC_CONFLICT
        else -> DEVICE_SESSION_RPC_BAD_REQUEST
    }
    else -> DEVICE_SESSION_RPC_INTERNAL
}

internal fun interface DeviceSessionRequestHandler {
    suspend fun handle(request: DeviceSessionControlRequest): DeviceSessionControlResponse
}

internal class DeviceSessionControlEndpoint(
    private val connection: DeviceSessionFrameConnection,
    private val role: DeviceSessionEndpointRole,
    private val scope: CoroutineScope,
    requestHandler: DeviceSessionRequestHandler? = null,
    private val onResponseSent: suspend (DeviceSessionControlRequest, DeviceSessionControlResponse) -> Unit = { _, _ -> },
) {
    private val mutex = Mutex()
    private val pending = mutableMapOf<Int, CompletableDeferred<DeviceSessionControlResponse>>()
    private val requestJobs = mutableSetOf<Job>()
    private var nextRequestId = role.firstRequestId
    private var handler = requestHandler
    private var closed = false
    private val activeTransfers = MutableStateFlow(0)
    val activeTransferRequests: StateFlow<Int> get() = activeTransfers

    private suspend inline fun <T> withTransferActivity(method: String, block: () -> T): T {
        val transfer = isDeviceSessionTransferRpc(method)
        if (transfer) activeTransfers.update { it + 1 }
        try { return block() }
        finally { if (transfer) activeTransfers.update { (it - 1).coerceAtLeast(0) } }
    }

    suspend fun setRequestHandler(requestHandler: DeviceSessionRequestHandler?) {
        mutex.withLock { handler = requestHandler }
    }

    suspend fun rpc(method: String, payload: ByteArray): DeviceSessionControlResponse = withTransferActivity(method) {
        requestRpc(method, payload)
    }

    private suspend fun requestRpc(method: String, payload: ByteArray): DeviceSessionControlResponse {
        val waiter = CompletableDeferred<DeviceSessionControlResponse>()
        val requestId = mutex.withLock {
            ensureOpenLocked()
            allocateRequestIdLocked().also { id -> pending[id] = waiter }
        }
        try {
            connection.sendControl(
                DeviceSessionProtocol.encodeControlRequest(
                    DeviceSessionControlRequest(requestId = requestId, method = method, payload = payload),
                ),
            )
            return waiter.await()
        } finally {
            withContext(NonCancellable) {
                mutex.withLock { if (pending[requestId] === waiter) pending.remove(requestId) }
            }
        }
    }

    suspend fun handle(payload: ByteArray) = handle(payload, null)

    suspend fun handle(payload: ByteArray, receivedAtMillis: Long?) {
        when (val decoded = DeviceSessionProtocol.decodeControlMessage(payload)) {
            is DeviceSessionControlResponse -> {
                val waiter = mutex.withLock { pending.remove(decoded.requestId) }
                waiter?.complete(decoded)
            }
            is DeviceSessionControlRequest -> {
                decoded.receivedAtMillis = receivedAtMillis ?: Clock.System.now().toEpochMilliseconds()
                dispatchRequest(decoded)
            }
        }
    }

    suspend fun close(cause: Throwable = DeviceSessionClosedException()) {
        val (waiters, jobs) = mutex.withLock {
            if (closed) return
            closed = true
            val currentWaiters = pending.values.toList()
            val currentJobs = requestJobs.toList()
            pending.clear()
            requestJobs.clear()
            currentWaiters to currentJobs
        }
        waiters.forEach { waiter -> waiter.completeExceptionally(cause) }
        jobs.forEach(Job::cancel)
    }

    private suspend fun dispatchRequest(request: DeviceSessionControlRequest) {
        val requestHandler = mutex.withLock {
            if (closed) return
            if (request.requestId <= 0 || request.requestId and 1 != role.expectedRemoteRequestParity) {
                null
            } else {
                handler
            }
        }
        val job = scope.launch { withTransferActivity(request.method) {
            val response = if (requestHandler == null) {
                DeviceSessionControlResponse(
                    requestId = request.requestId,
                    status = DEVICE_SESSION_RPC_NOT_FOUND,
                    errorMessage = request.method,
                )
            } else {
                try {
                    requestHandler.handle(request).copy(requestId = request.requestId)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    DeviceSessionControlResponse(
                        requestId = request.requestId,
                        status = deviceSessionRpcStatus(error),
                        errorMessage = error.message.orEmpty(),
                    )
                }
            }
            val sent = runCatching {
                connection.sendControl(DeviceSessionProtocol.encodeControlResponse(response))
            }
            if (sent.isSuccess) onResponseSent(request, response)
        } }
        mutex.withLock {
            if (closed) {
                job.cancel()
            } else {
                requestJobs += job
                job.invokeOnCompletion {
                    scope.launch { mutex.withLock { requestJobs.remove(job) } }
                }
            }
        }
    }

    private fun allocateRequestIdLocked(): Int {
        // Platform-owned requests use the upper half of the same parity range.
        val clientRequestLimit = 1 shl 30
        repeat(clientRequestLimit / 2) {
            val candidate = nextRequestId
            nextRequestId = if (candidate + 2 >= clientRequestLimit) {
                role.firstRequestId
            } else {
                candidate + 2
            }
            if (!pending.containsKey(candidate)) return candidate
        }
        throw IllegalStateException("No device session request IDs available")
    }

    private fun ensureOpenLocked() {
        if (closed) throw DeviceSessionClosedException()
    }
}
