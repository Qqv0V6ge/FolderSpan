package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.Composable
import com.folderspan.plugin.PendingPluginFilePicker
import com.folderspan.plugin.PluginFilePickerController
import dev.nucleusframework.mediaplayer.util.allowMediaPlayerLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState

internal actual val pluginBrowserFilePicker: PluginFilePicker? = null

@Composable
internal actual fun pluginVideoPreviewMedia(audioOnly: Boolean): PluginVideoPreviewMedia? = iosVideoPreviewMedia

private val iosVideoPreviewMedia = PluginVideoPreviewMedia { request ->
    if (UIApplication.sharedApplication.applicationState != UIApplicationState.UIApplicationStateActive) {
        return@PluginVideoPreviewMedia null
    }
    // Nucleus/AVPlayer error text can include the private URL.
    allowMediaPlayerLogging = false
    val media = IosVideoPreviewLoopback.open(request.size, request.format, request::readRange) ?: return@PluginVideoPreviewMedia null
    var stopped = false
    var stopPlayer: (() -> Unit)? = null
    fun stop() {
        if (stopped) return
        stopped = true
        media.close()
        val releasePlayer = stopPlayer
        stopPlayer = null
        runCatching { releasePlayer?.invoke() }
    }

    // Discard the AVPlayer session on backgrounding; returning must not resume buffered playback.
    val center = NSNotificationCenter.defaultCenter
    val background = center.addObserverForName(
        UIApplicationDidEnterBackgroundNotification,
        null,
        NSOperationQueue.mainQueue,
    ) {
        stop()
        request.close()
    }
    val revocation = CoroutineScope(Dispatchers.Main.immediate).launch {
        request.awaitClosed()
        stop()
    }
    PluginVideoPreviewSource(
        address = media.address,
        bindStop = { releasePlayer ->
            if (stopped) releasePlayer() else stopPlayer = releasePlayer
        },
        release = {
            center.removeObserver(background)
            revocation.cancel()
            stop()
        },
    )
}

@Composable
internal actual fun PluginBrowserVideoPickerButton(controller: PluginFilePickerController, request: PendingPluginFilePicker) = Unit
