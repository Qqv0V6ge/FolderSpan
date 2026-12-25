package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.folderspan.plugin.graphics.host.AndroidGraphicsHostPlatformOwner
import com.folderspan.plugin.graphics.host.GraphicsHostPlatformOwner

@Composable
internal actual fun capturePluginGraphicsPlatformOwner(): GraphicsHostPlatformOwner? {
    val context = LocalContext.current
    val anchor = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val viewModelOwner = checkNotNull(LocalViewModelStoreOwner.current) { "Plugin page has no ViewModelStoreOwner" }
    return remember(context, anchor, lifecycleOwner, viewModelOwner) {
        AndroidGraphicsHostPlatformOwner(context, lifecycleOwner, viewModelOwner, anchor)
    }
}
