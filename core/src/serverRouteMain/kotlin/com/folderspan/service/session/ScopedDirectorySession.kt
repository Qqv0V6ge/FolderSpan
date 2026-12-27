package com.folderspan.service.session

import com.folderspan.service.path.ScopedDirectoryChannel
import com.folderspan.service.path.ScopedDirectoryDeniedException
import com.folderspan.service.path.ScopedDirectoryPeer
import com.folderspan.service.path.ScopedDirectoryService
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.SensitiveFileAccessPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

/** One instance per accepted connection. Rebinding never reactivates an old peer. */
internal class ScopedDirectorySession : DeviceSessionRequestHandler {
    private sealed interface State
    private object Pending : State
    private object Closed : State
    private class Bound(
        val peer: ScopedDirectoryPeer,
        val certificates: DeviceCertificateState,
        val token: String,
        val stillBound: () -> Boolean,
    ) : State

    private val state = MutableStateFlow<State>(Pending)

    fun bind(
        deviceId: String,
        token: String,
        certificates: DeviceCertificateState,
        restricted: Boolean,
        stillBound: () -> Boolean,
    ) {
        if (restricted || deviceId.isBlank() || token.isBlank() || !stillBound() ||
            !certificates.isTokenValid(token) || certificates.getDeviceIdByToken(token) != deviceId ||
            certificates.getDeviceSharePathScope(token) != null ||
            !state.compareAndSet(Pending, Bound(Peer(deviceId), certificates, token, stillBound))
        ) close()
    }

    fun close() {
        state.value = Closed
    }

    private inner class Peer(override val deviceId: String) : ScopedDirectoryPeer {
        private fun current(): Bound? {
            val binding = state.value as? Bound ?: return null
            val certificates = binding.certificates
            if (binding.peer !== this || !binding.stillBound() || !certificates.isTokenValid(binding.token) ||
                certificates.getDeviceIdByToken(binding.token) != deviceId ||
                certificates.getDeviceSharePathScope(binding.token) != null
            ) {
                close()
                return null
            }
            return binding.takeIf { state.value === it }
        }

        override fun active(): Boolean = current() != null

        override suspend fun allows(path: String, write: Boolean): Boolean {
            val binding = current() ?: return false
            if (path.isBlank() || '\u0000' in path || SensitiveFileAccessPolicy.classify(path).isProtected) return false
            val denied = binding.certificates.checkPermission(
                FileAccessPermission.Allowed, binding.token, path, if (write) "write" else "read",
            )
            return !denied && current() === binding
        }
    }

    override suspend fun handle(request: DeviceSessionControlRequest): DeviceSessionControlResponse {
        fun reject(status: Int) = DeviceSessionControlResponse(request.requestId, status)
        if (request.method != DEVICE_SESSION_RPC_SCOPED_DIRECTORY) return reject(DEVICE_SESSION_RPC_NOT_FOUND)
        val peer = (state.value as? Bound)?.peer ?: return reject(DEVICE_SESSION_RPC_FORBIDDEN)
        return scopedReply(request, peer, peer::active) { ScopedDirectoryService.handler }
    }
}

internal suspend fun <P : Any> scopedReply(
    request: DeviceSessionControlRequest,
    peer: P,
    active: () -> Boolean,
    service: () -> (suspend (P, ByteArray) -> ByteArray)?,
): DeviceSessionControlResponse {
    fun reject(status: Int) = DeviceSessionControlResponse(request.requestId, status)
    if (!active()) return reject(DEVICE_SESSION_RPC_FORBIDDEN)
    if (request.payload.size > ScopedDirectoryChannel.MAX_PAYLOAD_BYTES) return reject(DEVICE_SESSION_RPC_BAD_REQUEST)
    val handler = service() ?: return reject(DEVICE_SESSION_RPC_NOT_FOUND)
    val reply = try {
        handler(peer, request.payload)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: ScopedDirectoryDeniedException) {
        return reject(DEVICE_SESSION_RPC_FORBIDDEN)
    } catch (_: UnsupportedOperationException) {
        return reject(DEVICE_SESSION_RPC_NOT_FOUND)
    } catch (_: Exception) {
        // Service exceptions may include paths or authorization details.
        return reject(DEVICE_SESSION_RPC_INTERNAL)
    }
    if (!active() || service() !== handler) return reject(DEVICE_SESSION_RPC_FORBIDDEN)
    if (reply.size > ScopedDirectoryChannel.MAX_PAYLOAD_BYTES) return reject(DEVICE_SESSION_RPC_INTERNAL)
    return DeviceSessionControlResponse(request.requestId, DEVICE_SESSION_RPC_OK, reply)
}
