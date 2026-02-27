@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalEncodingApi::class)

package app.filemanager.utils

import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise

internal object WebFileSystemApiStore {
    private val scope = MainScope()
    private val bytesCache = mutableMapOf<String, ByteArray>()
    private val loadingPaths = mutableSetOf<String>()

    init {
        ensureOpfsApi()
    }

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
                ensureOpfsApi()
                val resultAny = opfsReadBase64(normalized).await<JsAny?>()
                val result = resultAny?.toString()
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
                ensureOpfsApi()
                val base64 = Base64.encode(snapshot)
                opfsWriteBase64(normalized, base64).await<JsAny?>()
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
                ensureOpfsApi()
                opfsDeleteEntry(normalized).await<JsAny?>()
            } catch (error: Throwable) {
                LogKit.e("Web File System API 删除失败: $normalized", error)
            }
        }
    }

    fun ensureDirectory(path: String) {
        val normalized = normalizePath(path)
        scope.launch {
            try {
                ensureOpfsApi()
                opfsEnsureDirectory(normalized).await<JsAny?>()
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

    fun persistLocalFile(path: String, fileSize: Long, data: ByteArray, offset: Long) {
        if (fileSize < 0L || offset < 0L) return
        val normalized = normalizePath(path)
        if (normalized == "/") return
        val snapshot = data.copyOf()
        scope.launch {
            try {
                ensureOpfsApi()
                val base64 = Base64.encode(snapshot)
                opfsWriteLocalFile(
                    path = normalized,
                    base64 = base64,
                    fileSize = fileSize,
                    offset = offset
                ).await<JsAny?>()
            } catch (error: Throwable) {
                LogKit.e("Web Local File API 写入失败: $normalized", error)
            }
        }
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

@JsFun(
    """
    () => {
      if (globalThis.__fileManagerOpfsApi) {
        return true;
      }

      const normalizePath = (raw) => {
        const value = String(raw ?? "").trim().replace(/\\/g, "/");
        if (!value || value === "/") return "/";
        let normalized = value.startsWith("/") ? value : "/" + value;
        normalized = normalized.replace(/\/{2,}/g, "/");
        if (normalized.length > 1 && normalized.endsWith("/")) {
          normalized = normalized.slice(0, -1);
        }
        return normalized;
      };

      const splitPath = (raw) => {
        const normalized = normalizePath(raw);
        if (normalized === "/") {
          return { dirs: [], name: "" };
        }
        const parts = normalized.split("/").filter(Boolean);
        const name = parts.pop() || "";
        return { dirs: parts, name };
      };

      const ensureDir = async (root, dirs, create) => {
        let current = root;
        for (const segment of dirs) {
          current = await current.getDirectoryHandle(segment, { create });
        }
        return current;
      };

      const base64ToBytes = (base64) => {
        if (!base64) return new Uint8Array();
        const binary = atob(base64);
        const bytes = new Uint8Array(binary.length);
        for (let i = 0; i < binary.length; i += 1) {
          bytes[i] = binary.charCodeAt(i);
        }
        return bytes;
      };

      const bytesToBase64 = (bytes) => {
        if (!bytes || bytes.length === 0) return "";
        let binary = "";
        const chunkSize = 0x8000;
        for (let i = 0; i < bytes.length; i += chunkSize) {
          const chunk = bytes.subarray(i, i + chunkSize);
          binary += String.fromCharCode.apply(null, chunk);
        }
        return btoa(binary);
      };

      const localFileHandles = {};

      const resolveSuggestedName = (normalizedPath) => {
        const split = splitPath(normalizedPath);
        return split.name || "web-file-api-test.txt";
      };

      const pickLocalFileHandle = async (key, suggestedName) => {
        if (localFileHandles[key]) {
          return localFileHandles[key];
        }
        if (typeof globalThis.showSaveFilePicker !== "function") {
          throw new Error("NotSupported");
        }
        const handle = await globalThis.showSaveFilePicker({
          suggestedName,
          types: [
            {
              description: "Binary Files",
              accept: {
                "application/octet-stream": [".bin", ".dat", ".tmp", ".txt"]
              }
            }
          ]
        });
        localFileHandles[key] = handle;
        return handle;
      };

      const apiUnavailable = () => !(globalThis.navigator && navigator.storage && navigator.storage.getDirectory);

      globalThis.__fileManagerOpfsApi = {
        async writeBase64(path, base64) {
          if (apiUnavailable()) return false;
          const normalized = normalizePath(path);
          if (normalized === "/") return false;
          const root = await navigator.storage.getDirectory();
          const split = splitPath(normalized);
          if (!split.name) return false;
          const dir = await ensureDir(root, split.dirs, true);
          const fileHandle = await dir.getFileHandle(split.name, { create: true });
          const writer = await fileHandle.createWritable();
          try {
            await writer.write(base64ToBytes(base64));
          } finally {
            await writer.close();
          }
          return true;
        },

        async readBase64(path) {
          if (apiUnavailable()) return null;
          const normalized = normalizePath(path);
          if (normalized === "/") return null;
          const root = await navigator.storage.getDirectory();
          const split = splitPath(normalized);
          if (!split.name) return null;
          try {
            const dir = await ensureDir(root, split.dirs, false);
            const fileHandle = await dir.getFileHandle(split.name);
            const file = await fileHandle.getFile();
            const buffer = await file.arrayBuffer();
            return bytesToBase64(new Uint8Array(buffer));
          } catch (error) {
            return null;
          }
        },

        async deleteEntry(path) {
          if (apiUnavailable()) return false;
          const normalized = normalizePath(path);
          if (normalized === "/") return false;
          const root = await navigator.storage.getDirectory();
          const split = splitPath(normalized);
          if (!split.name) return false;
          try {
            const dir = await ensureDir(root, split.dirs, false);
            await dir.removeEntry(split.name, { recursive: true });
            return true;
          } catch (error) {
            return false;
          }
        },

        async ensureDirectory(path) {
          if (apiUnavailable()) return false;
          const normalized = normalizePath(path);
          const root = await navigator.storage.getDirectory();
          const dirs = normalized === "/" ? [] : normalized.split("/").filter(Boolean);
          try {
            await ensureDir(root, dirs, true);
            return true;
          } catch (error) {
            return false;
          }
        },

        async writeLocalFile(path, base64, fileSize, offset) {
          const normalized = normalizePath(path);
          if (normalized === "/") return false;
          const bytes = base64ToBytes(base64);
          const safeSize = Math.max(0, Math.floor(Number(fileSize) || bytes.length));
          const safeOffset = Math.max(0, Math.floor(Number(offset) || 0));
          const suggestedName = resolveSuggestedName(normalized);

          let writer = null;
          try {
            const handle = await pickLocalFileHandle(normalized, suggestedName);
            let currentSize = 0;
            try {
              const file = await handle.getFile();
              currentSize = Math.max(0, Math.floor(Number(file && file.size ? file.size : 0)));
            } catch (_) {
              currentSize = 0;
            }
            writer = await handle.createWritable({ keepExistingData: true });
            const targetSize = currentSize < safeSize ? safeSize : currentSize;
            await writer.truncate(targetSize);
            await writer.write({
              type: "write",
              position: safeOffset,
              data: bytes
            });
            await writer.close();
            return true;
          } catch (error) {
            if (writer) {
              try { await writer.close(); } catch (_) {}
            }
            return false;
          }
        }
      };

      return true;
    }
    """
)
private external fun ensureOpfsApi(): Boolean

@JsFun(
    """
    (path, base64) => {
      const api = globalThis.__fileManagerOpfsApi;
      if (!api) return Promise.resolve(false);
      return api.writeBase64(path, base64);
    }
    """
)
private external fun opfsWriteBase64(path: String, base64: String): Promise<JsAny?>

@JsFun(
    """
    (path) => {
      const api = globalThis.__fileManagerOpfsApi;
      if (!api) return Promise.resolve(null);
      return api.readBase64(path);
    }
    """
)
private external fun opfsReadBase64(path: String): Promise<JsAny?>

@JsFun(
    """
    (path) => {
      const api = globalThis.__fileManagerOpfsApi;
      if (!api) return Promise.resolve(false);
      return api.deleteEntry(path);
    }
    """
)
private external fun opfsDeleteEntry(path: String): Promise<JsAny?>

@JsFun(
    """
    (path) => {
      const api = globalThis.__fileManagerOpfsApi;
      if (!api) return Promise.resolve(false);
      return api.ensureDirectory(path);
    }
    """
)
private external fun opfsEnsureDirectory(path: String): Promise<JsAny?>

@JsFun(
    """
    (path, base64, fileSize, offset) => {
      const api = globalThis.__fileManagerOpfsApi;
      if (!api) return Promise.resolve(false);
      return api.writeLocalFile(path, base64, fileSize, offset);
    }
    """
)
private external fun opfsWriteLocalFile(
    path: String,
    base64: String,
    fileSize: Long,
    offset: Long,
): Promise<JsAny?>
