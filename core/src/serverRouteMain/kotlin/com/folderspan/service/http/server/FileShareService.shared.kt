package com.folderspan.service.http.server

import com.folderspan.routes.RawHttpBody
import com.folderspan.runtime.RuntimeServiceFailures
import com.folderspan.service.session.DeviceLanBeaconAdvertiser
import com.folderspan.service.session.DeviceListenerCallbacks
import com.folderspan.service.session.createDeviceListenerCallbacks
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

private val fileSharingMutex = Mutex()

actual suspend fun startFileShareService() {
    if (!fileSharingMutex.tryLock()) return
    try {
        if (SettingsUtils.fileShare.isEnabled()) {
            val port = SettingsUtils.fileShare.getPort()
            try {
                managedDeviceListener.start(port)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                RuntimeServiceFailures.report("file-sharing", error)
                if (error.isPortInUseFailure()) notifyServerPortInUse(ServerStartNotificationService.FileSharing, port)
                else notifyServerStartFailure(ServerStartNotificationService.FileSharing, port, error)
            }
        }
        // Keep ownership through manual starts, including after an initial bind failure.
        awaitCancellation()
    } finally {
        try {
            withContext(NonCancellable) { managedDeviceListener.stop() }
        } finally {
            fileSharingMutex.unlock()
        }
    }
}

internal actual val managedDeviceListener = ManagedShareListener { activity, _ ->
    val routes = createDeviceListenerCallbacks()
    val callbacks = DeviceListenerCallbacks(
        http = { request ->
            val response = activity.track { routes.http(request) }
            val stream = response.body as? RawHttpBody.Stream
            if (stream == null) response else response.copy(body = stream.copy(writer = { activity.track { stream.writer(this) } }))
        },
        approval = { request -> activity.http { routes.approval(request) } },
        accept = { channel, host, scope -> activity.track { routes.accept(channel, host, scope) } },
    )
    object : HttpShareFileServerInterface {
        private val owner = Job()
        private var listening: () -> Boolean = { false }

        override suspend fun start(port: Int) {
            val ready = CompletableDeferred<() -> Boolean>()
            CoroutineScope(owner + Dispatchers.Default).launch {
                val advertiser = DeviceLanBeaconAdvertiser(this)
                try {
                    runDeviceListener(port, callbacks) { running ->
                        advertiser.start(port)
                        ready.complete(running)
                    }
                } catch (failure: Throwable) {
                    ready.completeExceptionally(failure)
                } finally {
                    advertiser.stop()
                }
            }
            listening = ready.await()
        }

        override suspend fun stop() = owner.cancelAndJoin()
        override fun isRunning() = owner.isActive && listening()
    }
}

internal expect suspend fun runDeviceListener(
    port: Int,
    callbacks: DeviceListenerCallbacks,
    ready: (() -> Boolean) -> Unit,
)
