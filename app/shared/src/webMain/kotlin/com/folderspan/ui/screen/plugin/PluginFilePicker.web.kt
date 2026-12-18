package com.folderspan.ui.screen.plugin

import kotlinx.browser.document
import org.khronos.webgl.ArrayBuffer
import org.khronos.webgl.Int8Array
import org.khronos.webgl.toByteArray
import org.w3c.dom.HTMLInputElement
import org.w3c.files.FileReader
import kotlin.js.ExperimentalWasmJsInterop

@OptIn(ExperimentalWasmJsInterop::class)
internal actual val pluginBrowserFilePicker: PluginFilePicker? = { extension, onResult ->
    val input = document.createElement("input") as HTMLInputElement
    input.type = "file"
    input.accept = ".$extension"
    input.style.display = "none"
    var completed = false
    fun complete(result: Result<ByteArray?>) {
        if (!completed) { completed = true; input.remove(); onResult(result) }
    }
    input.addEventListener("cancel", { complete(Result.success(null)) })
    input.addEventListener("change", {
        val file = input.files?.item(0)
        if (file == null) complete(Result.success(null))
        else if (file.size.toDouble() > (if (extension == "fsplugin-key") 4096 else 20 * 1024 * 1024)) complete(Result.failure(IllegalArgumentException("Plugin archive must be at most 20 MiB")))
        else {
            val reader = FileReader()
            reader.addEventListener("load", { complete(runCatching { Int8Array(reader.result as ArrayBuffer).toByteArray() }) })
            reader.addEventListener("abort", { complete(Result.success(null)) })
            reader.addEventListener("error", { complete(Result.failure(IllegalStateException("Cannot read plugin archive"))) })
            reader.readAsArrayBuffer(file)
        }
    })
    document.body?.appendChild(input)
    input.click()
}
