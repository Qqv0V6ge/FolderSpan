package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.plugin.PluginFilePickerController
import com.folderspan.plugin.PluginVideoPreviewHost
import com.folderspan.plugin.PluginVideoPreviewRequest
import dev.nucleusframework.mediaplayer.InitialPlayerState
import dev.nucleusframework.mediaplayer.VideoPlayerState
import dev.nucleusframework.mediaplayer.VideoPlayerSurface
import dev.nucleusframework.mediaplayer.createVideoPlayerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation

/** This address is only passed to the host's media engine, never to the plugin. */
internal class PluginVideoPreviewSource(
    val address: String,
    val bindStop: (() -> Unit) -> Unit,
    private val release: () -> Unit,
) : AutoCloseable {
    override fun close() = release()
}

internal fun interface PluginVideoPreviewMedia {
    val unavailableReason: String? get() = null
    suspend fun open(request: PluginVideoPreviewRequest): PluginVideoPreviewSource?
}

@Composable
internal expect fun pluginVideoPreviewMedia(
    audioOnly: Boolean = false,
    requireLocalFiles: Boolean = true,
): PluginVideoPreviewMedia?

@Composable
internal fun PluginVideoPreviewPresenter(controller: PluginFilePickerController, hostId: String) {
    val media = pluginVideoPreviewMedia() ?: return
    val unavailableReason = media.unavailableReason
    var host by remember(controller, hostId, media) { mutableStateOf<PluginVideoPreviewHost?>(null) }
    LaunchedEffect(controller, hostId, media, unavailableReason) {
        // The picker SideEffect has registered this container before the presenter attaches.
        val attached = controller.videoPreview.attach(hostId, unavailableReason) ?: return@LaunchedEffect
        host = attached
        try {
            awaitCancellation()
        } finally {
            host = null
            attached.close()
        }
    }
    val requests = host?.requests?.collectAsState()?.value.orEmpty()
    requests.firstOrNull()?.let { request -> key(request) { PluginVideoPreview(request, media) } }
}

private data class Playback(val player: VideoPlayerState, val source: PluginVideoPreviewSource)

@Composable
private fun PluginVideoPreview(request: PluginVideoPreviewRequest, media: PluginVideoPreviewMedia) {
    var playback by remember(request) { mutableStateOf<Playback?>(null) }
    LaunchedEffect(request, media) {
        try {
            val source = media.open(request) ?: return@LaunchedEffect
            try {
                val player = createVideoPlayerState()
                var stopped = false
                fun stop() {
                    if (stopped) return
                    stopped = true
                    // Revocation must stop buffered playback, not just remove its address.
                    try { player.pause() } finally { player.dispose() }
                }
                try {
                    source.bindStop(::stop)
                    if (stopped) return@LaunchedEffect
                    playback = Playback(player, source)
                    request.awaitClosed()
                } finally {
                    stop()
                }
            } finally {
                source.close()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Do not release engine exceptions that may include a media address.
        } finally {
            playback = null
            request.close()
        }
    }
    val current = playback ?: return
    var surfaceAttached by remember(current) { mutableStateOf(false) }
    var receivedFocus by remember(current) { mutableStateOf(false) }
    var openFailed by remember(current) { mutableStateOf(false) }
    var expanded by remember(current) { mutableStateOf(false) }
    val ready = videoPreviewSurfaceReady(PlatformType, surfaceAttached, receivedFocus)
    LaunchedEffect(current, ready) {
        if (ready && request.confirmMounted()) {
            try {
                current.player.openUri(current.source.address, InitialPlayerState.PAUSE)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                openFailed = true
            }
        }
    }

    Dialog(
        onDismissRequest = { if (expanded) expanded = false else request.close() },
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        val panelFocus = remember { FocusRequester() }
        LaunchedEffect(panelFocus, surfaceAttached) {
            if (surfaceAttached && PlatformType != DeviceType.IOS && PlatformType != DeviceType.Android) {
                panelFocus.requestFocus()
            }
        }
        PluginVideoPreviewPanel(
            player = current.player,
            fileName = request.displayName,
            chinese = currentPluginLanguage().startsWith("zh"),
            failed = openFailed || current.player.error != null,
            expanded = expanded,
            onClose = request::close,
            onToggleExpanded = { expanded = !expanded },
            modifier = Modifier.focusRequester(panelFocus).onFocusChanged {
                if (it.isFocused) receivedFocus = true
            },
        ) {
            VideoPlayerSurface(current.player, Modifier.fillMaxSize().onGloballyPositioned {
                if (it.isAttached && it.size.width > 0 && it.size.height > 0) surfaceAttached = true
            })
        }
    }
}

// A mounted touch dialog can be usable before it receives Compose keyboard focus.
internal fun videoPreviewSurfaceReady(platform: DeviceType, hasSurface: Boolean, hasFocus: Boolean): Boolean =
    hasSurface && (hasFocus || platform == DeviceType.IOS || platform == DeviceType.Android)
