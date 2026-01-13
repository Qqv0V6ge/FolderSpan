package app.filemanager.ui.effects

import org.w3c.dom.DataTransferItem
import org.w3c.dom.DataTransferItemList
import org.w3c.files.File
import kotlin.js.JsAny
import kotlin.js.unsafeCast

internal actual fun dataTransferItemAt(items: DataTransferItemList, index: Int): DataTransferItem? {
    val dynamicItems = items.asDynamic()
    val item = dynamicItems.item?.invoke(index) ?: dynamicItems[index]
    return item as? DataTransferItem
}

internal actual fun webkitGetAsEntry(item: DataTransferItem): FileSystemEntry? {
    val dynamicItem = item.asDynamic()
    return dynamicItem.webkitGetAsEntry?.invoke() as? FileSystemEntry
}

internal actual fun webkitRelativePath(file: File): String {
    val dynamicFile = file.asDynamic()
    return (dynamicFile.webkitRelativePath as? String) ?: ""
}

internal actual fun fileSystemEntriesFromJs(value: JsAny?): Array<FileSystemEntry> =
    value?.unsafeCast<Array<FileSystemEntry>>() ?: emptyArray()
