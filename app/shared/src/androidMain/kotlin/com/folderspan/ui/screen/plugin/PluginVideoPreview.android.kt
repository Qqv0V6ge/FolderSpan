package com.folderspan.ui.screen.plugin

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.folderspan.plugin.AndroidPluginVideoPreview
import dev.nucleusframework.mediaplayer.util.allowMediaPlayerLogging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

@Composable
internal actual fun pluginVideoPreviewMedia(audioOnly: Boolean): PluginVideoPreviewMedia? {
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
