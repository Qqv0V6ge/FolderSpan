@file:OptIn(ExperimentalWasmJsInterop::class)

package com.folderspan.ui.effects

import strings.AppStrings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.file.ShareListDropRegistry
import com.folderspan.ui.state.file.ShareListDropResourceRegistry
import com.folderspan.ui.state.file.normalizeShareListDropFiles
import com.folderspan.utils.LogKit
import com.folderspan.utils.WebExternalFileSource
import com.folderspan.utils.WebInMemoryFileStore
import kotlinx.browser.document
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import org.w3c.dom.DataTransfer
import org.w3c.dom.DragEvent
import org.w3c.dom.events.Event
import kotlin.io.encoding.Base64
import kotlin.js.Promise
import kotlin.time.Clock

private external interface DroppedWebItem : JsAny {
    val relativePath: String?
    val isDirectory: Boolean?
    val size: Double?
    val lastModified: Double?
    val source: JsAny?
}

@Composable
fun ExternalFileDropEffect(fileState: FileState) {
    val scope = rememberCoroutineScope()

    DisposableEffect(fileState) {
        val dragOverListener: (Event) -> Unit = { rawEvent ->
            val event = rawEvent.unsafeCast<DragEvent>()
            val dataTransfer = event.dataTransfer
            if (dataTransfer != null && hasFilePayload(dataTransfer)) {
                event.preventDefault()
                event.stopPropagation()
                dataTransfer.dropEffect = "copy"
            }
        }

        val dropListener: (Event) -> Unit = { rawEvent ->
            val event = rawEvent.unsafeCast<DragEvent>()
            val dataTransfer = event.dataTransfer
            if (dataTransfer != null && hasFilePayload(dataTransfer)) {
                event.preventDefault()
                event.stopPropagation()
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    runCatching {
                        val droppedItems = extractDroppedItems(dataTransfer)
                        applyDroppedItems(fileState, droppedItems)
                    }.onFailure { error ->
                        LogKit.e(AppStrings.ui_web_drag_drop_import_failed, error)
                    }
                }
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

private fun hasFilePayload(dataTransfer: DataTransfer): Boolean {
    val items = dataTransfer.items
    for (index in 0 until items.length) {
        val item = dataTransferItemAt(items, index) ?: continue
        if (item.kind == "file") {
            return true
        }
    }
    return dataTransfer.files.length > 0
}

private suspend fun extractDroppedItems(dataTransfer: DataTransfer): List<DroppedWebItem> {
    val rawItems = runCatching {
        extractDroppedItemsPromise(dataTransfer).await()
    }.onFailure { error ->
        LogKit.e(AppStrings.ui_web_drag_drop_parsing_failed, error)
    }.getOrNull() ?: return emptyList()
    return rawItems.unsafeCast<Array<DroppedWebItem>>().toList()
}

private suspend fun applyDroppedItems(fileState: FileState, droppedItems: List<DroppedWebItem>) {
    if (droppedItems.isEmpty()) {
        LogKit.w(AppStrings.ui_share_drop_no_importable_content)
        return
    }
    val deliverToShareList = ShareListDropRegistry.hasReceiver()
    val dropRootName = ".folderspan-share-drop-${Clock.System.now().toEpochMilliseconds()}"
    val basePath = if (deliverToShareList) "/$dropRootName" else fileState.path.value.ifBlank { "/" }
    if (deliverToShareList) {
        WebInMemoryFileStore.overwriteDirectory("/", dropRootName)
    }

    val directories = droppedItems
        .asSequence()
        .filter { item -> item.isDirectory == true }
        .mapNotNull { item -> normalizeRelativePath(item.relativePath) }
        .toSet()
        .sortedWith(
            compareBy<String> { path -> path.count { char -> char == '/' } }
                .thenBy { path -> path }
        )
    directories.forEach { relativePath ->
        WebInMemoryFileStore.overwriteDirectory(basePath, relativePath)
    }

    droppedItems.forEach { item ->
        if (item.isDirectory == true) return@forEach
        val relativePath = normalizeRelativePath(item.relativePath) ?: return@forEach
        val size = item.size?.toLong()?.coerceAtLeast(0L) ?: 0L
        val lastModified = item.lastModified?.toLong()?.takeIf { value -> value > 0L }
        val source = item.source?.let { source -> BrowserFileSource(source) }
        WebInMemoryFileStore.putFile(basePath, relativePath, size, lastModified, source)
    }

    if (deliverToShareList) {
        val topLevelFiles = normalizeShareListDropFiles(
            WebInMemoryFileStore.list(basePath).getOrDefault(emptyList())
        )
        if (topLevelFiles.isEmpty()) {
            WebInMemoryFileStore.delete(basePath)
            LogKit.w(AppStrings.ui_share_drop_no_importable_content)
            return
        }
        if (ShareListDropRegistry.deliver(topLevelFiles)) {
            ShareListDropResourceRegistry.register(topLevelFiles.map { item -> item.path }) {
                WebInMemoryFileStore.delete(basePath)
            }
        } else {
            WebInMemoryFileStore.delete(basePath)
        }
    } else {
        fileState.updateFileAndFolder()
    }
}

private fun normalizeRelativePath(raw: String?): String? {
    val value = raw?.trim()?.replace('\\', '/') ?: return null
    if (value.isBlank()) return null
    var normalized = value.trimStart('/').replace(Regex("/{2,}"), "/")
    while (normalized.length > 1 && normalized.endsWith("/")) {
        normalized = normalized.dropLast(1)
    }
    return normalized.takeIf { item -> item.isNotBlank() }
}

private class BrowserFileSource(
    private val source: JsAny,
) : WebExternalFileSource {
    override suspend fun readRange(start: Long, endExclusive: Long): Result<ByteArray> {
        if (start !in 0L..endExclusive) return Result.failure(Exception("无效的范围"))
        val base64 = runCatching {
            readBrowserFileRangeBase64(source, start.toDouble(), endExclusive.toDouble()).await()
        }.getOrElse { error ->
            return Result.failure(error)
        }
        return runCatching { Base64.decode(base64) }
    }
}

private fun readBrowserFileRangeBase64(source: JsAny, start: Double, endExclusive: Double): Promise<String> {
    val reader = js(
        """
        (function (source, start, endExclusive) {
          function bytesToBase64(bytes) {
            if (!bytes || bytes.length === 0) return "";
            var binary = "";
            var chunkSize = 0x8000;
            for (var i = 0; i < bytes.length; i += chunkSize) {
              var chunk = bytes.subarray(i, i + chunkSize);
              binary += String.fromCharCode.apply(null, chunk);
            }
            return btoa(binary);
          }

          var safeStart = Math.max(0, Math.floor(Number(start) || 0));
          var safeEnd = Math.max(safeStart, Math.floor(Number(endExclusive) || safeStart));
          if (!source || !source.slice || !source.arrayBuffer) {
            return Promise.reject(new Error(AppStrings.ui_file_object_not_readable));
          }
          return source.slice(safeStart, safeEnd)
            .arrayBuffer()
            .then(function (buffer) {
              return bytesToBase64(new Uint8Array(buffer));
            });
        })
        """
    )
    return reader(source, start, endExclusive).unsafeCast<Promise<String>>()
}

private fun extractDroppedItemsPromise(dataTransfer: DataTransfer): Promise<JsAny?> {
    val extractor = js(
        """
        (function (dataTransfer) {
          function joinRelativePath(parent, child) {
            return parent ? parent + "/" + child : child;
          }

          function filePayload(file) {
            return fileToPayload(file, (file && (file.webkitRelativePath || file.name)) || "");
          }

          function fileToPayload(file, relativePath) {
            return {
              relativePath: relativePath || (file && (file.webkitRelativePath || file.name)) || "",
              isDirectory: false,
              size: file && typeof file.size === "number" ? file.size : 0,
              lastModified: file && typeof file.lastModified === "number" ? file.lastModified : null,
              source: file || null
            };
          }

          function readAllEntries(reader) {
            return new Promise(function (resolve) {
              var entries = [];
              function readBatch() {
                reader.readEntries(
                  function (batch) {
                    if (!batch || batch.length === 0) {
                      resolve(entries);
                      return;
                    }
                    Array.prototype.push.apply(entries, batch);
                    readBatch();
                  },
                  function () { resolve(entries); }
                );
              }
              readBatch();
            });
          }

          function traverseEntry(entry, parentPath, output) {
            if (!entry) return Promise.resolve();
            if (entry.isFile) {
              return new Promise(function (resolve) {
                entry.file(
                  function (file) {
                    output.push(fileToPayload(file, joinRelativePath(parentPath, entry.name || (file && file.name) || "")));
                    resolve();
                  },
                  function () { resolve(); }
                );
              });
            }
            if (entry.isDirectory) {
              var nextParent = joinRelativePath(parentPath, entry.name || "");
              if (nextParent) {
                output.push({
                  relativePath: nextParent,
                  isDirectory: true,
                  size: 0,
                  lastModified: null
                });
              }
              var reader = entry.createReader ? entry.createReader() : null;
              if (!reader) return Promise.resolve();
              return readAllEntries(reader).then(function (children) {
                var tasks = children.map(function (child) {
                  return traverseEntry(child, nextParent, output);
                });
                return Promise.all(tasks).then(function () {});
              });
            }
            return Promise.resolve();
          }

          function traverseHandle(handle, parentPath, output) {
            if (!handle) return;
            if (handle.kind === "file") {
              if (!handle.getFile) return Promise.resolve();
              return handle.getFile().then(function (file) {
                output.push(fileToPayload(file, joinRelativePath(parentPath, handle.name || (file && file.name) || "")));
              }).catch(function () {});
            }
            if (handle.kind === "directory") {
              var nextParent = joinRelativePath(parentPath, handle.name || "");
              if (nextParent) {
                output.push({
                  relativePath: nextParent,
                  isDirectory: true,
                  size: 0,
                  lastModified: null
                });
              }
              if (!handle.entries) return Promise.resolve();
              return Promise.resolve(handle.entries()).then(function (iterator) {
                if (!iterator || typeof iterator.next !== "function") return;
                function iterateEntries() {
                  return iterator.next().then(function (step) {
                    if (!step || step.done) return;
                    var pair = step.value;
                    var childHandle = pair && pair.length > 1 ? pair[1] : null;
                    return Promise.resolve(traverseHandle(childHandle, nextParent, output)).then(iterateEntries);
                  }, function () { return; });
                }
                return iterateEntries();
              }).catch(function () {});
            }
            return Promise.resolve();
          }

          function traverseLegacyItem(item, output) {
            var entry = item.webkitGetAsEntry ? item.webkitGetAsEntry() : null;
            if (entry) return traverseEntry(entry, "", output);
            var file = item.getAsFile ? item.getAsFile() : null;
            if (file) output.push(filePayload(file));
            return Promise.resolve();
          }

          if (!dataTransfer) return Promise.resolve([]);

          var output = [];
          var items = dataTransfer.items ? Array.from(dataTransfer.items) : [];
          if (items.length > 0) {
            var tasks = [];
            items.forEach(function (item) {
              if (!item || item.kind !== "file") return;
              if (item.getAsFileSystemHandle) {
                tasks.push(
                  item.getAsFileSystemHandle()
                    .then(function (handle) {
                      if (handle) return traverseHandle(handle, "", output);
                      return traverseLegacyItem(item, output);
                    })
                    .catch(function () {
                      return traverseLegacyItem(item, output);
                    })
                );
                return;
              }
              tasks.push(traverseLegacyItem(item, output));
            });
            return Promise.all(tasks).then(function () {
              if (output.length > 0) return output;
              var files = dataTransfer.files ? Array.from(dataTransfer.files) : [];
              return files.map(filePayload);
            });
          }

          var files = dataTransfer.files ? Array.from(dataTransfer.files) : [];
          return Promise.resolve(files.map(filePayload));
        })
        """
    )
    return extractor(dataTransfer).unsafeCast<Promise<JsAny?>>()
}
