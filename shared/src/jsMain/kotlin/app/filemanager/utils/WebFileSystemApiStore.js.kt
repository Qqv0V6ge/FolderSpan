@file:OptIn(ExperimentalEncodingApi::class)

package app.filemanager.utils

import kotlinx.coroutines.MainScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.js.Promise
import kotlin.js.unsafeCast

internal object WebFileSystemApiStore {
    private val scope = MainScope()
    private val bytesCache = mutableMapOf<String, ByteArray>()
    private val loadingPaths = mutableSetOf<String>()
    private val localPersistJobs = mutableMapOf<String, Job>()

    private val opfsApi: dynamic = js(
        """
        (function () {
          function normalizePath(raw) {
            var value = String(raw == null ? "" : raw).trim().replace(/\\/g, "/");
            if (!value || value === "/") return "/";
            var normalized = value.charAt(0) === "/" ? value : "/" + value;
            normalized = normalized.replace(/\/{2,}/g, "/");
            if (normalized.length > 1 && normalized.charAt(normalized.length - 1) === "/") {
              normalized = normalized.substring(0, normalized.length - 1);
            }
            return normalized;
          }

          function splitPath(raw) {
            var normalized = normalizePath(raw);
            if (normalized === "/") return { dirs: [], name: "" };
            var parts = normalized.split("/").filter(function (item) { return !!item; });
            var name = parts.pop() || "";
            return { dirs: parts, name: name };
          }

          function ensureDir(root, dirs, create) {
            var current = Promise.resolve(root);
            for (var i = 0; i < dirs.length; i += 1) {
              (function (segment) {
                current = current.then(function (dir) {
                  return dir.getDirectoryHandle(segment, { create: create });
                });
              })(dirs[i]);
            }
            return current;
          }

          function base64ToBytes(base64) {
            if (!base64) return new Uint8Array();
            var binary = atob(base64);
            var bytes = new Uint8Array(binary.length);
            for (var i = 0; i < binary.length; i += 1) {
              bytes[i] = binary.charCodeAt(i);
            }
            return bytes;
          }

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

          function apiUnavailable() {
            return !(globalThis.navigator && navigator.storage && navigator.storage.getDirectory);
          }

          function withRoot() {
            return Promise.resolve().then(function () {
              return navigator.storage.getDirectory();
            });
          }

          var localFileHandles = {};
          var localFileWriters = {};
          var localFileWriteQueues = {};
          var localFileCommitTimers = {};
          var localFileCommitTokens = {};
          var localFileTargetSizes = {};

          function cleanupLocalFileState(key) {
            if (localFileCommitTimers[key]) {
              clearTimeout(localFileCommitTimers[key]);
              delete localFileCommitTimers[key];
            }
            delete localFileCommitTokens[key];
            delete localFileWriters[key];
            delete localFileTargetSizes[key];
          }

          function enqueueLocalWrite(key, task) {
            var tail = localFileWriteQueues[key] || Promise.resolve();
            var next = tail.then(task, task);
            localFileWriteQueues[key] = next.catch(function () {});
            return next;
          }

          function closeLocalWriterNow(key) {
            return enqueueLocalWrite(key, function () {
              var writer = localFileWriters[key];
              cleanupLocalFileState(key);
              if (!writer) return Promise.resolve(true);
              return Promise.resolve(writer.close())
                .then(function () { return true; })
                .catch(function () { return false; });
            });
          }

          function scheduleLocalCommit(key) {
            if (localFileCommitTimers[key]) {
              clearTimeout(localFileCommitTimers[key]);
            }
            var token = String(Date.now()) + "_" + String(Math.random());
            localFileCommitTokens[key] = token;
            localFileCommitTimers[key] = setTimeout(function () {
              if (localFileCommitTokens[key] !== token) return;
              enqueueLocalWrite(key, function () {
                if (localFileCommitTokens[key] !== token) return Promise.resolve(true);
                var writer = localFileWriters[key];
                cleanupLocalFileState(key);
                if (!writer) return Promise.resolve(true);
                return Promise.resolve(writer.close())
                  .then(function () { return true; })
                  .catch(function () { return false; });
              });
            }, 300);
          }

          function resolveSuggestedName(normalizedPath) {
            var split = splitPath(normalizedPath);
            return split.name || "web-file-api-test.txt";
          }

          function pickLocalFileHandle(key, suggestedName) {
            if (localFileHandles[key]) {
              return Promise.resolve(localFileHandles[key]);
            }
            var picker = globalThis.showSaveFilePicker;
            if (typeof picker !== "function") {
              return Promise.reject(new Error("NotSupported"));
            }
            return Promise.resolve(
              picker({
                suggestedName: suggestedName,
                types: [
                  {
                    description: "Binary Files",
                    accept: {
                      "application/octet-stream": [".bin", ".dat", ".tmp", ".txt"]
                    }
                  }
                ]
              })
            ).then(function (handle) {
              localFileHandles[key] = handle;
              return handle;
            });
          }

          return {
            writeBase64: function (path, base64) {
              if (apiUnavailable()) return Promise.resolve(false);
              var normalized = normalizePath(path);
              if (normalized === "/") return Promise.resolve(false);
              var split = splitPath(normalized);
              if (!split.name) return Promise.resolve(false);
              return withRoot()
                .then(function (root) { return ensureDir(root, split.dirs, true); })
                .then(function (dir) { return dir.getFileHandle(split.name, { create: true }); })
                .then(function (fileHandle) { return fileHandle.createWritable(); })
                .then(function (writer) {
                  var bytes = base64ToBytes(base64);
                  return Promise.resolve(writer.write(bytes))
                    .then(function () { return writer.close(); })
                    .then(function () { return true; });
                })
                .catch(function () { return false; });
            },

            readBase64: function (path) {
              if (apiUnavailable()) return Promise.resolve(null);
              var normalized = normalizePath(path);
              if (normalized === "/") return Promise.resolve(null);
              var split = splitPath(normalized);
              if (!split.name) return Promise.resolve(null);
              return withRoot()
                .then(function (root) { return ensureDir(root, split.dirs, false); })
                .then(function (dir) { return dir.getFileHandle(split.name); })
                .then(function (fileHandle) { return fileHandle.getFile(); })
                .then(function (file) { return file.arrayBuffer(); })
                .then(function (buffer) { return bytesToBase64(new Uint8Array(buffer)); })
                .catch(function () { return null; });
            },

            deleteEntry: function (path) {
              if (apiUnavailable()) return Promise.resolve(false);
              var normalized = normalizePath(path);
              if (normalized === "/") return Promise.resolve(false);
              var split = splitPath(normalized);
              if (!split.name) return Promise.resolve(false);
              return withRoot()
                .then(function (root) { return ensureDir(root, split.dirs, false); })
                .then(function (dir) { return dir.removeEntry(split.name, { recursive: true }); })
                .then(function () { return true; })
                .catch(function () { return false; });
            },

            ensureDirectory: function (path) {
              if (apiUnavailable()) return Promise.resolve(false);
              var normalized = normalizePath(path);
              var dirs = normalized === "/" ? [] : normalized.split("/").filter(function (item) { return !!item; });
              return withRoot()
                .then(function (root) { return ensureDir(root, dirs, true); })
                .then(function () { return true; })
                .catch(function () { return false; });
            },

            writeLocalFile: function (path, base64, fileSize, offset) {
              var normalized = normalizePath(path);
              if (normalized === "/") return Promise.resolve(false);
              var bytes = base64ToBytes(base64);
              var safeSize = Number(fileSize);
              if (!isFinite(safeSize) || safeSize < 0) {
                safeSize = bytes.length;
              }
              safeSize = Math.floor(safeSize);
              var safeOffset = Number(offset);
              if (!isFinite(safeOffset) || safeOffset < 0) {
                safeOffset = 0;
              }
              safeOffset = Math.floor(safeOffset);
              var suggestedName = resolveSuggestedName(normalized);

              return pickLocalFileHandle(normalized, suggestedName)
                .then(function (fileHandle) {
                  return enqueueLocalWrite(normalized, function () {
                    var writer = localFileWriters[normalized];
                    var targetSize = safeSize;
                    var endSize = safeOffset + bytes.length;
                    if (endSize > targetSize) targetSize = endSize;

                    var prepareWriter = Promise.resolve(writer);
                    if (!writer) {
                      prepareWriter = Promise.resolve(fileHandle.createWritable({ keepExistingData: true }))
                        .then(function (newWriter) {
                          localFileWriters[normalized] = newWriter;
                          return Promise.resolve(fileHandle.getFile())
                            .then(function (file) {
                              var currentSize = Number(file && file.size ? file.size : 0);
                              if (!isFinite(currentSize) || currentSize < 0) currentSize = 0;
                              localFileTargetSizes[normalized] = Math.floor(currentSize);
                              return newWriter;
                            })
                            .catch(function () {
                              localFileTargetSizes[normalized] = 0;
                              return newWriter;
                            });
                        });
                    }

                    return prepareWriter.then(function (activeWriter) {
                      var knownSize = Number(localFileTargetSizes[normalized] || 0);
                      if (!isFinite(knownSize) || knownSize < 0) knownSize = 0;
                      var nextSize = targetSize > knownSize ? targetSize : knownSize;
                      var resizePromise = Promise.resolve();
                      if (nextSize !== knownSize) {
                        resizePromise = Promise.resolve(activeWriter.truncate(nextSize)).then(function () {
                          localFileTargetSizes[normalized] = nextSize;
                        });
                      }
                      return resizePromise
                        .then(function () {
                          return activeWriter.write({
                            type: "write",
                            position: safeOffset,
                            data: bytes
                          });
                        })
                        .then(function () {
                          var isTailChunk = safeOffset + bytes.length >= safeSize;
                          if (!isTailChunk) {
                            scheduleLocalCommit(normalized);
                            return true;
                          }
                          return Promise.resolve(activeWriter.close())
                            .then(function () {
                              cleanupLocalFileState(normalized);
                              return true;
                            })
                            .catch(function () {
                              cleanupLocalFileState(normalized);
                              return false;
                            });
                        });
                    });
                  }).catch(function () {
                    return closeLocalWriterNow(normalized)
                      .then(function () { return false; })
                      .catch(function () { return false; });
                  });
                })
                .catch(function () { return false; });
            }
          };
        })()
        """
    )

    fun readCached(path: String): ByteArray? {
        val normalized = normalizePath(path)
        return bytesCache[normalized]?.copyOf()
    }

    fun requestRead(path: String) {
        val normalized = normalizePath(path)
        if (normalized == "/" || bytesCache.containsKey(normalized) || loadingPaths.contains(normalized)) {
            return
        }
        loadingPaths.add(normalized)
        scope.launch {
            try {
                val result = opfsApi.readBase64(normalized).unsafeCast<Promise<String?>>().await()
                val decoded = result?.takeIf { item -> item.isNotEmpty() }?.let { item ->
                    runCatching { Base64.decode(item) }.getOrNull()
                } ?: if (result == "") byteArrayOf() else null
                if (decoded != null) {
                    bytesCache[normalized] = decoded
                }
            } catch (error: Throwable) {
                LogKit.e("Web File System API 读取失败: $normalized", error)
            } finally {
                loadingPaths.remove(normalized)
            }
        }
    }

    fun cacheAndPersist(path: String, bytes: ByteArray) {
        val normalized = normalizePath(path)
        val snapshot = bytes.copyOf()
        bytesCache[normalized] = snapshot
        scope.launch {
            try {
                val base64 = Base64.encode(snapshot)
                opfsApi.writeBase64(normalized, base64).unsafeCast<Promise<Boolean>>().await()
            } catch (error: Throwable) {
                LogKit.e("Web File System API 写入失败: $normalized", error)
            }
        }
    }

    fun delete(path: String) {
        val normalized = normalizePath(path)
        bytesCache.keys.removeAll { item ->
            item == normalized || item.startsWith("$normalized/")
        }
        scope.launch {
            try {
                opfsApi.deleteEntry(normalized).unsafeCast<Promise<Boolean>>().await()
            } catch (error: Throwable) {
                LogKit.e("Web File System API 删除失败: $normalized", error)
            }
        }
    }

    fun ensureDirectory(path: String) {
        val normalized = normalizePath(path)
        scope.launch {
            try {
                opfsApi.ensureDirectory(normalized).unsafeCast<Promise<Boolean>>().await()
            } catch (error: Throwable) {
                LogKit.e("Web File System API 创建目录失败: $normalized", error)
            }
        }
    }

    fun rename(basePath: String, oldName: String, newName: String) {
        val normalizedBase = normalizePath(basePath)
        val oldPath = normalizePath("$normalizedBase/$oldName")
        val newPath = normalizePath("$normalizedBase/$newName")
        val cached = bytesCache.remove(oldPath)
        if (cached != null) {
            cacheAndPersist(newPath, cached)
        }
        delete(oldPath)
    }

    suspend fun persistLocalFile(path: String, fileSize: Long, data: ByteArray, offset: Long) {
        if (fileSize < 0L || offset < 0L) return
        val normalized = normalizePath(path)
        if (normalized == "/") return
        val snapshot = data.copyOf()
        val previous = localPersistJobs[normalized]
        val current = scope.launch {
            previous?.join()
            try {
                val base64 = Base64.encode(snapshot)
                opfsApi
                    .writeLocalFile(normalized, base64, fileSize, offset)
                    .unsafeCast<Promise<Boolean>>()
                    .await()
            } catch (error: Throwable) {
                LogKit.e("Web Local File API 写入失败: $normalized", error)
            }
        }
        localPersistJobs[normalized] = current
        current.invokeOnCompletion {
            if (localPersistJobs[normalized] === current) {
                localPersistJobs.remove(normalized)
            }
        }
        current.join()
    }

    private fun normalizePath(path: String): String {
        val trimmed = path.trim().replace('\\', '/')
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        var normalized = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
        normalized = normalized.replace(Regex("/{2,}"), "/")
        if (normalized.length > 1 && normalized.endsWith("/")) {
            normalized = normalized.dropLast(1)
        }
        return normalized
    }
}
