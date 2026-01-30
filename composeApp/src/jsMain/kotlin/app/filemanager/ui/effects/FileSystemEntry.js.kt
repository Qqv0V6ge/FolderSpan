@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package app.filemanager.ui.effects

import kotlin.js.JsAny

external interface FileSystemEntry : JsAny {
    val isFile: Boolean?
    val isDirectory: Boolean?
    val name: String?
    val fullPath: String?
}
