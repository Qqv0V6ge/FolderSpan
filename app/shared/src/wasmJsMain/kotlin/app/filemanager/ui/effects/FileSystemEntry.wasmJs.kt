@file:OptIn(ExperimentalWasmJsInterop::class)

package app.filemanager.ui.effects

external interface FileSystemEntry : JsAny {
    val isFile: Boolean?
    val isDirectory: Boolean?
    val name: String?
    val fullPath: String?
}
