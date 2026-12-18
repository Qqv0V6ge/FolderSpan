package com.folderspan.ui.screen.plugin

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.webgl.rememberWebGLRenderTarget
import androidx.compose.ui.unit.IntSize
import com.folderspan.plugin.PendingPluginFilePicker
import com.folderspan.plugin.PluginBrowserVideoFiles
import com.folderspan.plugin.PluginFilePickerController
import com.folderspan.plugin.openBrowserVideoAddress
import dev.nucleusframework.mediaplayer.util.allowMediaPlayerLogging
import kotlinx.browser.document
import org.w3c.dom.HTMLInputElement

private val browserVideoMedia = PluginVideoPreviewMedia { request ->
    // Nucleus logs the source URI on some open failures if its optional logger is enabled.
    allowMediaPlayerLogging = false
    request.openBrowserVideoAddress()?.let { address -> PluginVideoPreviewSource(address.address, address::onClose, address::close) }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal actual fun pluginVideoPreviewMedia(audioOnly: Boolean): PluginVideoPreviewMedia? {
    // Nucleus uses this same WebGL2 canvas backend for decoded frames.
    val supportsVideo = audioOnly || rememberWebGLRenderTarget(IntSize(1, 1)) != null
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { ready = PluginBrowserVideoFiles.prepare() }
    if (!ready) return null
    return if (supportsVideo) browserVideoMedia else remember {
        object : PluginVideoPreviewMedia {
            override val unavailableReason = "WebGL2 unavailable"
            override suspend fun open(request: com.folderspan.plugin.PluginVideoPreviewRequest): PluginVideoPreviewSource? = null
        }
    }
}

@Composable
internal actual fun PluginBrowserVideoPickerButton(controller: PluginFilePickerController, request: PendingPluginFilePicker) {
    if (!PluginBrowserVideoFiles.canImport(controller, request)) return
    val chinese = currentPluginLanguage().startsWith("zh")
    var input by remember(request) { mutableStateOf<HTMLInputElement?>(null) }
    var rejected by remember(request) { mutableStateOf(false) }
    DisposableEffect(request) { onDispose { input?.remove() } }
    if (rejected) Text(if (chinese) "此视频不可选，请检查格式或选择限制。" else "This video does not meet the selection requirements.")
    TextButton(onClick = {
        val body = document.body ?: return@TextButton
        val picker = (document.createElement("input") as HTMLInputElement).apply {
            type = "file"
            accept = "video/*,audio/*,.mp4,.m4v,.webm,.mov,.ogv,.srt,.vtt,.png,.jpg,.jpeg,.webp"
            style.display = "none"
        }
        input?.remove()
        input = picker
        rejected = false
        fun remove() {
            picker.remove()
            if (input === picker) input = null
        }
        picker.addEventListener("cancel", { remove() })
        picker.addEventListener("change", listener@{ event ->
            if (!event.isTrusted || input !== picker) return@listener
            val file = picker.files?.item(0)
            remove()
            if (file != null) {
                val selected = PluginBrowserVideoFiles.importSelectedFile(controller, request, file)
                if (selected == null) rejected = true else controller.respond(request, listOf(selected))
            }
        })
        body.appendChild(picker)
        picker.click()
    }, enabled = input == null) {
        Text(if (chinese) "选择本地媒体" else "Choose local media")
    }
}
