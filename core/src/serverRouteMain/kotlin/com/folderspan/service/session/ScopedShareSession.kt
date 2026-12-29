package com.folderspan.service.session

import com.folderspan.service.path.ScopedSharePeer
import com.folderspan.service.path.ScopedShareRoot
import com.folderspan.service.path.ScopedShareService
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.ui.state.device.DeviceSharePathScope
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.SensitiveFileAccessPolicy
import kotlinx.coroutines.flow.MutableStateFlow

/** A connection is bound to one exact share scope and service for its entire lifetime. */
internal class ScopedShareSession : DeviceSessionRequestHandler {
    private sealed interface State
    private object Pending : State
    private object Closed : State
    private class Bound(
        val peer: ScopedSharePeer,
        val deviceId: String,
        val token: String,
        val certificates: DeviceCertificateState,
        val scope: DeviceSharePathScope,
        val service: suspend (ScopedSharePeer, ByteArray) -> ByteArray,
        val stillBound: () -> Boolean,
    ) : State

    private val state = MutableStateFlow<State>(Pending)

    fun bind(
        deviceId: String,
        token: String,
        certificates: DeviceCertificateState,
        restricted: Boolean,
        stillBound: () -> Boolean,
    ): Boolean {
        val scope = certificates.getDeviceSharePathScope(token)
        val service = ScopedShareService.handler
        if (restricted || scope == null || service == null || deviceId.isBlank() || token.isBlank()) {
            close()
            return false
        }
        val binding = Bound(Peer(), deviceId, token, certificates, scope, service, stillBound)
        if (!state.compareAndSet(Pending, binding)) {
            close()
            return false
        }
        return binding.peer.active()
    }

    fun close() {
        state.value = Closed
    }

    private inner class Peer : ScopedSharePeer {
        private fun current(): Bound? {
            val binding = state.value as? Bound ?: return null
            val certificates = binding.certificates
            if (binding.peer !== this || !binding.stillBound() ||
                !certificates.isTokenValid(binding.token) ||
                certificates.getDeviceIdByToken(binding.token) != binding.deviceId ||
                certificates.getDeviceSharePathScope(binding.token) !== binding.scope ||
                ScopedShareService.handler !== binding.service
            ) {
                close()
                return null
            }
            return binding.takeIf { state.value === it }
        }

        override val roots: List<ScopedShareRoot>
            get() = current()?.scope?.virtualRoots.orEmpty().map { root ->
                ScopedShareRoot(root.path, root.grant.path, root.grant.isDirectory)
            }

        override fun active(): Boolean = current() != null

        override suspend fun allows(virtualPath: String): Boolean {
            val binding = current() ?: return false
            if (virtualPath.length !in 2..4096 || '\\' in virtualPath || virtualPath.any { it.isISOControl() }) return false
            val path = binding.scope.resolveVirtualContentPath(virtualPath) ?: return false
            if (SensitiveFileAccessPolicy.classify(path).isProtected) return false
            val denied = binding.certificates.checkPermission(FileAccessPermission.Allowed, binding.token, path, "read")
            return !denied && current() === binding
        }
    }

    override suspend fun handle(request: DeviceSessionControlRequest): DeviceSessionControlResponse {
        if (request.method != DEVICE_SESSION_RPC_SCOPED_SHARE_READ) {
            return DeviceSessionControlResponse(request.requestId, DEVICE_SESSION_RPC_NOT_FOUND)
        }
        val peer = (state.value as? Bound)?.peer
            ?: return DeviceSessionControlResponse(request.requestId, DEVICE_SESSION_RPC_FORBIDDEN)
        return scopedReply(request, peer, peer::active) { ScopedShareService.handler }
    }
}
