package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.folderspan.plugin.PendingPluginFilePicker
import com.folderspan.plugin.PluginFilePickerController
import dev.nucleusframework.mediaplayer.DefaultVideoPlayerState
import dev.nucleusframework.mediaplayer.InternalMediaPlayerApi
import dev.nucleusframework.mediaplayer.VideoPlayerState
import dev.nucleusframework.mediaplayer.avPlayer
import dev.nucleusframework.mediaplayer.util.allowMediaPlayerLogging
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerLayer
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIView

internal actual val pluginBrowserFilePicker: PluginFilePicker? = null

// 宣传视频不使用画中画。离开弹窗时显式解除原生图层和播放器的绑定。
@OptIn(ExperimentalForeignApi::class)
private class PromoVideoView : UIView(frame = kotlinx.cinterop.cValue<platform.CoreGraphics.CGRect>()) {
    private var videoLayer: AVPlayerLayer? = null

    fun attach(player: AVPlayer) {
        val display = AVPlayerLayer()
        display.frame = bounds
        display.player = player
        layer.addSublayer(display)
        videoLayer = display
    }

    fun detach() {
        videoLayer?.player = null
        videoLayer?.removeFromSuperlayer()
        videoLayer = null
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        videoLayer?.frame = bounds
    }
}

@OptIn(InternalMediaPlayerApi::class, ExperimentalForeignApi::class)
@Composable
internal actual fun MarketplacePromoVideoSurface(player: VideoPlayerState, modifier: Modifier) {
    val native = (player as? DefaultVideoPlayerState)?.avPlayer
    Box(modifier) {
        if (native != null && player.hasMedia) {
            val view = remember(native) { PromoVideoView() }
            DisposableEffect(view) {
                view.attach(native)
                onDispose { view.detach() }
            }
            UIKitView(factory = { view }, modifier = Modifier.matchParentSize())
        }
    }
}

@Composable
internal actual fun pluginVideoPreviewMedia(audioOnly: Boolean, requireLocalFiles: Boolean): PluginVideoPreviewMedia? = iosVideoPreviewMedia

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
