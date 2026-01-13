@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package app.filemanager.ui.effects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.collectAsState
import kotlinx.browser.document
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.khronos.webgl.Uint8Array
import org.khronos.webgl.get
import org.koin.compose.koinInject
import org.w3c.dom.DataTransfer
import org.w3c.dom.DataTransferItem
import org.w3c.dom.DataTransferItemList
import org.w3c.dom.DragEvent
import org.w3c.dom.events.Event
import org.w3c.files.File
import org.w3c.files.FileReader
import app.filemanager.ui.state.file.FileState
import app.filemanager.utils.WebInMemoryFileStore
import kotlin.coroutines.resume
import kotlin.js.JsAny

@Composable
fun WebDropHandlerEffect() {
    val fileState = koinInject<FileState>()
    val scope = rememberCoroutineScope()
    val currentPath by fileState.path.collectAsState()
    val latestPath by rememberUpdatedState(currentPath)

    DisposableEffect(Unit) {
        val dragOverListener: (Event) -> Unit = { event ->
            event.preventDefault()
        }
        val dropListener: (Event) -> Unit = dropListener@ { event ->
            val dragEvent = event as? DragEvent ?: return@dropListener
            dragEvent.preventDefault()
            val dataTransfer = dragEvent.dataTransfer ?: return@dropListener
            val targetPath = latestPath.ifBlank { "/" }
            scope.launch(Dispatchers.Default) {
                handleDrop(dataTransfer, targetPath)
                fileState.updateFileAndFolder()
            }
        }

        document.addEventListener("dragover", dragOverListener)
        document.addEventListener("drop", dropListener)

        onDispose {
            document.removeEventListener("dragover", dragOverListener)
            document.removeEventListener("drop", dropListener)
        }
    }
}

private suspend fun handleDrop(dataTransfer: DataTransfer, basePath: String) {
    val batch = extractUploadBatch(dataTransfer)
    if (batch.files.isEmpty() && batch.directories.isEmpty()) return

    val sortedDirs = batch.directories.sortedBy { it.trim('/').split('/').size }
    sortedDirs.forEach { relative ->
        WebInMemoryFileStore.overwriteDirectory(basePath, relative)
    }

    for (item in batch.files) {
        val bytes = readFileBytes(item.file)
        WebInMemoryFileStore.putFile(
            basePath = basePath,
            relativePath = item.relativePath,
            bytes = bytes,
            lastModified = item.file.lastModified.toLong(),
        )
    }
}

private data class UploadBatch(
    val files: List<UploadFile>,
    val directories: Set<String>,
)

private data class UploadFile(
    val file: File,
    val relativePath: String,
)

private suspend fun extractUploadBatch(dataTransfer: DataTransfer): UploadBatch {
    val files = mutableListOf<UploadFile>()
    val directories = mutableSetOf<String>()
    val items = dataTransfer.items
    if (items != null && items.length > 0) {
        extractFromItems(items, files, directories)
        if (files.isNotEmpty() || directories.isNotEmpty()) {
            return UploadBatch(files, directories)
        }
    }

    val fileList = dataTransfer.files
    if (fileList != null && fileList.length > 0) {
        for (index in 0 until fileList.length) {
            val file = fileList.item(index) ?: continue
            files.add(UploadFile(file, fileRelativePath(file)))
        }
    }
    return UploadBatch(files, directories)
}

private suspend fun extractFromItems(
    items: DataTransferItemList,
    files: MutableList<UploadFile>,
    directories: MutableSet<String>,
) {
    for (index in 0 until items.length) {
        val item = dataTransferItemAt(items, index) ?: continue
        if (item.kind != "file") continue
        val entry = webkitGetAsEntry(item)
        if (entry != null) {
            traverseEntry(entry, "", files, directories)
        } else {
            val file = item.getAsFile()
            if (file != null) {
                files.add(UploadFile(file, fileRelativePath(file)))
            }
        }
    }
}

private suspend fun traverseEntry(
    entry: FileSystemEntry,
    parentPath: String,
    files: MutableList<UploadFile>,
    directories: MutableSet<String>,
) {
    when {
        entry.isFile -> {
            val fileEntry = entry as FileSystemFileEntry
            val file = fileEntry.readFile() ?: return
            val relativePath = joinRelativePath(parentPath, entry.name.ifBlank { file.name })
            files.add(UploadFile(file, relativePath))
        }
        entry.isDirectory -> {
            val dirPath = joinRelativePath(parentPath, entry.name)
            if (dirPath.isNotBlank()) {
                directories.add(dirPath)
            }
            val dirEntry = entry as FileSystemDirectoryEntry
            val reader = dirEntry.createReader()
            val children = readAllEntries(reader)
            for (child in children) {
                traverseEntry(child, dirPath, files, directories)
            }
        }
    }
}

private suspend fun FileSystemFileEntry.readFile(): File? =
    suspendCancellableCoroutine { continuation ->
        file({ file ->
            continuation.resume(file)
        }, {
            continuation.resume(null)
        })
    }

private suspend fun readAllEntries(reader: FileSystemDirectoryReader): List<FileSystemEntry> {
    val entries = mutableListOf<FileSystemEntry>()
    while (true) {
        val batch = readEntries(reader)
        if (batch.isEmpty()) break
        entries.addAll(batch)
    }
    return entries
}

private suspend fun readEntries(reader: FileSystemDirectoryReader): Array<FileSystemEntry> =
    suspendCancellableCoroutine { continuation ->
        reader.readEntries({ batch ->
            continuation.resume(fileSystemEntriesFromJs(batch))
        }, {
            continuation.resume(emptyArray())
        })
    }

internal expect fun fileSystemEntriesFromJs(value: JsAny?): Array<FileSystemEntry>

private fun fileRelativePath(file: File): String {
    val webkitPath = webkitRelativePath(file)
    return if (webkitPath.isNotBlank()) webkitPath else file.name
}

private fun joinRelativePath(parent: String, child: String): String {
    val cleanParent = parent.trim().trimEnd('/')
    val cleanChild = child.trim().trimStart('/')
    if (cleanParent.isEmpty()) return cleanChild
    if (cleanChild.isEmpty()) return cleanParent
    return "$cleanParent/$cleanChild"
}

private suspend fun readFileBytes(file: File): ByteArray =
    suspendCancellableCoroutine { continuation ->
        val reader = FileReader()
        reader.onload = {
            val buffer = reader.result as? org.khronos.webgl.ArrayBuffer
            if (buffer == null) {
                continuation.resume(byteArrayOf())
            } else {
                val uint8 = Uint8Array(buffer)
                val result = ByteArray(uint8.length)
                for (index in 0 until uint8.length) {
                    result[index] = uint8[index]
                }
                continuation.resume(result)
            }
        }
        reader.onerror = {
            continuation.resume(byteArrayOf())
        }
        reader.readAsArrayBuffer(file)
    }

external interface FileSystemEntry : JsAny {
    val isFile: Boolean
    val isDirectory: Boolean
    val name: String
}

external interface FileSystemFileEntry : FileSystemEntry {
    fun file(success: (File) -> Unit, error: (JsAny?) -> Unit = definedExternally)
}

external interface FileSystemDirectoryEntry : FileSystemEntry {
    fun createReader(): FileSystemDirectoryReader
}

external interface FileSystemDirectoryReader {
    fun readEntries(success: (JsAny?) -> Unit, error: (JsAny?) -> Unit = definedExternally)
}

internal expect fun dataTransferItemAt(items: DataTransferItemList, index: Int): DataTransferItem?

internal expect fun webkitGetAsEntry(item: DataTransferItem): FileSystemEntry?

internal expect fun webkitRelativePath(file: File): String
