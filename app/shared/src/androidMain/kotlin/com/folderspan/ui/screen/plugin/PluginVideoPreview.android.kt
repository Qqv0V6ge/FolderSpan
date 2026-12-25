package com.folderspan.ui.screen.plugin

import android.app.Activity
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.folderspan.plugin.AndroidPluginVideoPreview
import dev.nucleusframework.mediaplayer.InternalMediaPlayerApi
import dev.nucleusframework.mediaplayer.VideoPlayerState
import dev.nucleusframework.mediaplayer.android.AndroidVideoOutput
import dev.nucleusframework.mediaplayer.util.allowMediaPlayerLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

@OptIn(InternalMediaPlayerApi::class)
@Composable
internal actual fun MarketplacePromoVideoSurface(player: VideoPlayerState, modifier: Modifier) {
    // Nucleus 3.0.4 waits for hasMedia before attaching its view. Switching surfaces then can leave Android 15 black.
    val context = LocalContext.current
    val surface = remember(context) { SurfaceView(context) }
    val nativePlayer = (player.playback.videoOutput as? AndroidVideoOutput)?.player
    DisposableEffect(nativePlayer, surface) {
        nativePlayer?.setVideoSurfaceView(surface)
        onDispose { nativePlayer?.clearVideoSurfaceView(surface) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val ratio = player.aspectRatio.takeIf { it.isFinite() && it > 0f } ?: (16f / 9f)
        AndroidView(factory = { surface }, modifier = Modifier.aspectRatio(ratio))
    }
}

@Composable
internal actual fun pluginVideoPreviewMedia(audioOnly: Boolean, requireLocalFiles: Boolean): PluginVideoPreviewMedia? {
    val context = LocalContext.current.applicationContext
    val windowOwner = LocalView.current.rootView.findViewTreeLifecycleOwner()
    return remember(context, windowOwner) {
        PluginVideoPreviewMedia { request ->
            val activity = windowOwner as? Activity
            allowMediaPlayerLogging = false
            val owner = currentCoroutineContext()
            val session = AndroidPluginVideoPreview.open(context, request, owner[Job])
            var revoked = false
            var stop: (() -> Unit)? = null
            val watcher = CoroutineScope(owner).launch(Dispatchers.Main.immediate, start = CoroutineStart.UNDISPATCHED) {
                request.awaitClosed()
                revoked = true
                session.close()
                stop?.invoke()
            }
            // A finishing document can remain STARTED throughout its exit animation.
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE && activity?.isFinishing == true) request.close()
            }
            windowOwner?.lifecycle?.addObserver(observer)
            if (activity?.isFinishing == true) request.close()
            PluginVideoPreviewSource(session.uri.toString(), { action ->
                if (revoked) action() else stop = action
            }) {
                windowOwner?.lifecycle?.removeObserver(observer)
                watcher.cancel()
                session.close()
            }
        }
    }
}
