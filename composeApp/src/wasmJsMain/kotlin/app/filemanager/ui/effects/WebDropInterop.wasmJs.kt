@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package app.filemanager.ui.effects

import org.w3c.dom.DataTransferItem
import org.w3c.dom.DataTransferItemList
import org.w3c.files.File
import kotlin.js.JsAny
import kotlin.js.JsArray
import kotlin.js.toArray
import kotlin.js.unsafeCast

internal actual fun dataTransferItemAt(items: DataTransferItemList, index: Int): DataTransferItem? =
    dataTransferItemAtJs(items, index)

@JsFun("(items, index) => items && (items.item ? items.item(index) : items[index])")
private external fun dataTransferItemAtJs(items: DataTransferItemList, index: Int): DataTransferItem?

internal actual fun webkitGetAsEntry(item: DataTransferItem): FileSystemEntry? =
    webkitGetAsEntryJs(item)

@JsFun("(item) => item && item.webkitGetAsEntry ? item.webkitGetAsEntry() : null")
private external fun webkitGetAsEntryJs(item: DataTransferItem): FileSystemEntry?

internal actual fun webkitRelativePath(file: File): String =
    webkitRelativePathJs(file)

@JsFun("(file) => file && file.webkitRelativePath ? file.webkitRelativePath : ''")
private external fun webkitRelativePathJs(file: File): String

internal actual fun fileSystemEntriesFromJs(value: JsAny?): Array<FileSystemEntry> {
    if (value == null) return emptyArray()
    val jsArray = value.unsafeCast<JsArray<FileSystemEntry>>()
    return jsArray.toArray()
}
