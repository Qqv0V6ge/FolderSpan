@file:OptIn(ExperimentalWasmJsInterop::class)

package com.folderspan.ui.screen.plugin

import com.folderspan.plugin.PLUGIN_SHARE_FILE_MAX_BYTES
import com.folderspan.plugin.isPluginShareFileName
import com.folderspan.plugin.isPluginShareText
import kotlinx.coroutines.suspendCancellableCoroutine
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toInt8Array
import kotlin.coroutines.resume
import kotlin.js.ExperimentalWasmJsInterop

internal actual object PluginSystemShare {
    actual val textSupported: Boolean get() = canShare(file = false)
    actual val fileSupported: Boolean get() = canShare(file = true)

    actual suspend fun shareText(text: String): String {
        if (!isPluginShareText(text)) return "failed"
        return share(text, null, null, null)
    }

    actual suspend fun shareFile(name: String, bytes: ByteArray): String {
        if (!isPluginShareFileName(name) || bytes.size > PLUGIN_SHARE_FILE_MAX_BYTES) return "failed"
        return share(null, name, bytes.toInt8Array(), mimeType(name))
    }

    private suspend fun share(text: String?, name: String?, bytes: Int8Array?, type: String?): String =
        suspendCancellableCoroutine { continuation ->
            // Keep navigator.share in the trusted click's synchronous call stack.
            if (continuation.isActive) invokeShare(text, name, bytes, type) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }
}

private fun canShare(file: Boolean): Boolean = js("""(function() {
    try {
        if (typeof navigator === "undefined" || typeof navigator.share !== "function" ||
            typeof navigator.canShare !== "function") return false;
        return file ? typeof File === "function" &&
            navigator.canShare({files: [new File([""], "test.png", {type: "image/png"})]}) :
            navigator.canShare({text: "test"});
    } catch (_) { return false; }
})()""")

private fun invokeShare(
    text: String?,
    name: String?,
    bytes: Int8Array?,
    type: String?,
    complete: (String) -> Unit,
): Unit = js("""(function() {
    function rejected(error) {
        complete(error && error.name === "AbortError" ? "cancelled" : "failed");
    }
    try {
        if (typeof navigator === "undefined" || typeof navigator.share !== "function" ||
            typeof navigator.canShare !== "function" || (bytes && typeof File !== "function")) {
            complete("unsupported");
            return;
        }
        var data = bytes ? {files: [new File([bytes], name, {type: type})]} : {text: text};
        if (!navigator.canShare(data)) {
            complete("unsupported");
            return;
        }
        navigator.share(data).then(function() { complete("handedOff"); }, rejected);
    } catch (error) { rejected(error); }
})()""")

private fun mimeType(name: String) = when (name.substringAfterLast('.', "").lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "avif" -> "image/avif"
    "pdf" -> "application/pdf"
    "txt" -> "text/plain"
    "csv" -> "text/csv"
    "mp3" -> "audio/mpeg"
    "wav" -> "audio/wav"
    "mp4" -> "video/mp4"
    "webm" -> "video/webm"
    else -> "application/octet-stream"
}
