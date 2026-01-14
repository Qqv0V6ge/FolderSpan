@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package app.filemanager.ui.effects

import org.w3c.dom.DataTransferItem
import org.w3c.dom.DataTransferItemList
import org.w3c.files.File
import kotlin.js.JsAny
import kotlin.js.jsTypeOf
import kotlin.js.unsafeCast

internal actual fun dataTransferItemAt(items: DataTransferItemList, index: Int): DataTransferItem? {
    val dynamicItems = items.asDynamic()
    val item = if (jsTypeOf(dynamicItems.item) == "function") {
        dynamicItems.item(index)
    } else {
        dynamicItems[index]
    }
    if (item == null) return null
    return item.unsafeCast<DataTransferItem>()
}

internal actual fun webkitGetAsEntry(item: DataTransferItem): FileSystemEntry? {
    val dynamicItem = item.asDynamic()
    if (jsTypeOf(dynamicItem.webkitGetAsEntry) != "function") return null
    val entry = dynamicItem.webkitGetAsEntry()
    if (entry == null) return null
    return entry.unsafeCast<FileSystemEntry>()
}

internal actual fun webkitRelativePath(file: File): String {
    val dynamicFile = file.asDynamic()
    return (dynamicFile.webkitRelativePath as? String) ?: ""
}

internal actual fun fileSystemEntriesFromJs(value: JsAny?): Array<FileSystemEntry> =
    value?.unsafeCast<Array<FileSystemEntry>>() ?: emptyArray()
