package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.folderspan.plugin.PendingPluginFilePicker
import com.folderspan.plugin.PluginFilePickerController
import com.folderspan.plugin.PluginVideoPreviewRequest
import dev.nucleusframework.mediaplayer.VideoPlayerState
import dev.nucleusframework.mediaplayer.VideoPlayerSurface
import java.util.logging.Level
import java.util.logging.Logger

internal actual val pluginBrowserFilePicker: PluginFilePicker? = null

@Volatile
private var desktopPreviewMedia: PluginVideoPreviewMedia? = null
private val desktopMediaLogger = Logger.getLogger("dev.nucleusframework.mediaplayer")

/** Only the plugin-enabled Tao launcher installs a desktop media adapter. */
fun configureDesktopPluginVideoPreview(unavailableReason: String?) {
    // Nucleus 3.0.4 ignores its media log switch on JVM and uses this JUL logger instead.
    desktopMediaLogger.level = Level.OFF
    desktopPreviewMedia = object : PluginVideoPreviewMedia {
        override val unavailableReason = unavailableReason

        override suspend fun open(request: PluginVideoPreviewRequest): PluginVideoPreviewSource? =
            if (unavailableReason == null) openJvmPreviewLoopback(request) else null
    }
}

@Composable
internal actual fun MarketplacePromoVideoSurface(player: VideoPlayerState, modifier: Modifier) {
    VideoPlayerSurface(player, modifier)
}

@Composable
internal actual fun pluginVideoPreviewMedia(audioOnly: Boolean, requireLocalFiles: Boolean): PluginVideoPreviewMedia? = desktopPreviewMedia

@Composable
internal actual fun PluginBrowserVideoPickerButton(controller: PluginFilePickerController, request: PendingPluginFilePicker) = Unit
