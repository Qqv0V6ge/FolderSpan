/**
 * 从路径中提取文件名，失败时返回默认值。
 * @param {string} path 路径
 * @returns {string} 文件名
 */
function getFileNameFromPath(path) {
    if (!path) return "download.bin";
    const segments = path.split("/").filter(function(seg) { return seg; });
    return segments.length > 0 ? segments[segments.length - 1] : "download.bin";
}

/**
 * 初始化下载模块，注入分片/下载相关能力。
 * @param {Object} ctx 连接上下文与回调集合
 */
export function initDownloadModule(ctx) {
    const i18n = ctx.i18n || (typeof globalThis !== "undefined" ? globalThis.I18N : null);

    
    /**
     * 将 ArrayBuffer/Uint8Array 转为 base64 字符串。
     * @param {ArrayBuffer|Uint8Array} buffer 数据
     * @returns {string} base64 字符串
     */
    ctx.arrayBufferToBase64 = function arrayBufferToBase64(buffer) {
        if (!buffer) return "";
        const bytes = buffer instanceof Uint8Array ? buffer : new Uint8Array(buffer);
        let binary = "";
        const chunk = 0x8000;
        for (let i = 0; i < bytes.length; i += chunk) {
            binary += String.fromCharCode.apply(null, bytes.subarray(i, i + chunk));
        }
        return btoa(binary);
    };

    
    /**
     * 将 Uint8Array 转为 base64 字符串。
     * @param {Uint8Array} bytes 字节数据
     * @returns {string} base64 字符串
     */
    ctx.bytesToBase64 = function bytesToBase64(bytes) {
        if (!bytes) return "";
        return ctx.arrayBufferToBase64(bytes);
    };

    
    /**
     * 规范化分片数据，支持数组/base64 字符串/Uint8Array。
     * @param {Array|Uint8Array|string} raw 原始数据
     * @returns {Uint8Array} 分片字节数据
     */
    ctx.normalizeChunkData = function normalizeChunkData(raw) {
        if (!raw) return new Uint8Array();
        if (Array.isArray(raw)) return new Uint8Array(raw);
        if (typeof raw === "string") {
            const binary = atob(raw);
            const arr = new Uint8Array(binary.length);
            for (let i = 0; i < binary.length; i++) {
                arr[i] = binary.charCodeAt(i);
            }
            return arr;
        }
        return new Uint8Array();
    };

    if (!ctx.rangeDownloadTasks) {
        ctx.rangeDownloadTasks = new Map();
    }

    let fileRangeQueue = Promise.resolve();
    
    /**
     * 串行处理分片消息，避免并发乱序。
     * @param {Object} payload 分片消息
     */
    ctx.enqueueFileRange = function enqueueFileRange(payload) {
        fileRangeQueue = fileRangeQueue
            .then(function() { return handleFileRange(payload); })
            .catch(function(error) {
                console.warn(i18n.download.chunkProcessFailed, error);
            });
    };

    
    /**
     * 发送读取文件分片请求。
     * @param {string} deviceId 设备 ID
     * @param {string} path 文件路径
     * @param {number} start 起始偏移
     * @param {number} end 结束偏移
     * @param {number} chunkSize 分片大小
     * @returns {boolean} 是否成功发送
     */
    function sendReadFileRange(deviceId, path, start, end, chunkSize) {
        if (!ctx.socket || ctx.socket.readyState !== WebSocket.OPEN) return false;
        if (!deviceId || !path) return false;
        const safeChunkSize = typeof chunkSize === "number" && chunkSize > 0 ? chunkSize : ctx.DEFAULT_RANGE_CHUNK;
        const safeStart = typeof start === "number" && start > 0 ? start : 0;
        let safeEnd = typeof end === "number" ? end : (safeStart + safeChunkSize);
        if (typeof safeEnd !== "number" || safeEnd < safeStart) {
            safeEnd = safeStart + safeChunkSize;
        }
        ctx.socket.send(JSON.stringify({
            type: "READ_FILE_RANGE",
            deviceId: deviceId,
            path: path,
            start: safeStart,
            end: safeEnd,
            chunkSize: safeChunkSize
        }));
        return true;
    }

    
    /**
     * 根据偏移请求下一段分片。
     * @param {string} deviceId 设备 ID
     * @param {string} path 文件路径
     * @param {number} offset 当前偏移
     * @param {number|null} totalSize 文件大小
     * @param {number} chunkSize 分片大小
     * @returns {boolean} 是否成功发送
     */
    function requestNextRange(deviceId, path, offset, totalSize, chunkSize) {
        const safeChunkSize = typeof chunkSize === "number" && chunkSize > 0 ? chunkSize : ctx.DEFAULT_RANGE_CHUNK;
        const safeOffset = typeof offset === "number" && offset > 0 ? offset : 0;
        const limit = typeof totalSize === "number" && totalSize >= 0 ? totalSize : null;
        if (limit != null && safeOffset >= limit) return false;
        const end = limit != null ? Math.min(safeOffset + safeChunkSize, limit) : (safeOffset + safeChunkSize);
        return sendReadFileRange(deviceId, path, safeOffset, end, safeChunkSize);
    }

    
    /**
     * 注册 StreamSaver Service Worker。
     * @returns {Promise<boolean>} 是否注册成功
     */
    function ensureStreamSaverSw() {
        if (!("serviceWorker" in navigator)) return Promise.resolve(false);
        if (ctx.streamSaverSwReady) return Promise.resolve(true);
        return navigator.serviceWorker.register("/static/streamsaver/sw.js", { scope: "/" })
            .then(function() {
                ctx.streamSaverSwReady = true;
                return true;
            })
            .catch(function(error) {
                console.warn(i18n.download.streamSaverRegisterFailed, error);
                ctx.streamSaverSwReady = false;
                return false;
            });
    }

    
    /**
     * 加载 StreamSaver 与 WritableStream polyfill。
     * @returns {Promise<Object|null>} streamSaver 实例
     */
    function loadStreamSaver() {
        if (ctx.streamSaverPromise) return ctx.streamSaverPromise;
        ctx.streamSaverPromise = new Promise(function(resolve) {
            const loadPolyfill = new Promise(function(resolvePoly) {
                if (typeof WritableStream !== "undefined") {
                    resolvePoly(true);
                    return;
                }
                const poly = document.createElement("script");
                poly.src = "/static/streamsaver/polyfill.min.js";
                poly.async = true;
                
                poly.onload = function() { resolvePoly(true); };
                
                poly.onerror = function() { resolvePoly(false); };
                document.head.appendChild(poly);
            });

            loadPolyfill.then(function() {
                if (window.streamSaver) {
                    resolve(window.streamSaver);
                    return;
                }
                const script = document.createElement("script");
                script.src = "/static/streamsaver/StreamSaver.js";
                script.async = true;
                
                script.onload = function() { resolve(window.streamSaver); };
                
                script.onerror = function() { resolve(null); };
                document.head.appendChild(script);
            });
        }).then(function(streamSaver) {
            if (streamSaver) {
                const origin = window.location.origin || "";
                streamSaver.mitm = origin + "/static/streamsaver/mitm.html";
            }
            return streamSaver;
        });
        return ctx.streamSaverPromise;
    }

    
    /**
     * 初始化 StreamSaver 下载任务。
     * @param {string} taskKey 任务标识
     * @param {string} fileName 文件名
     * @param {number|null} fileSize 文件大小
     * @returns {Promise<Object|null>} 下载任务对象
     */
    async function initStreamSaverTask(taskKey, fileName, fileSize) {
        const swReady = await ensureStreamSaverSw();
        if (!swReady) return null;
        const streamSaver = await loadStreamSaver();
        if (!streamSaver || typeof streamSaver.createWriteStream !== "function") {
            return null;
        }
        try {
            const stream = streamSaver.createWriteStream(fileName || "download.bin", {
                size: typeof fileSize === "number" ? fileSize : undefined
            });
            const writer = stream && stream.getWriter ? stream.getWriter() : null;
            if (!writer) return null;
            const task = {
                mode: "streamsaver",
                writer: writer,
                
                close: function() {
                    try { writer.close(); } catch (e) {}
                    ctx.streamDownloadTasks.delete(taskKey);
                    ctx.downloadTaskMeta.delete(taskKey);
                    ctx.rangeDownloadTasks.delete(taskKey);
                },
                
                abort: function(message) {
                    try { writer.abort(message || "cancelled"); } catch (e) {}
                    ctx.streamDownloadTasks.delete(taskKey);
                    ctx.downloadTaskMeta.delete(taskKey);
                    ctx.rangeDownloadTasks.delete(taskKey);
                }
            };
            ctx.streamDownloadTasks.set(taskKey, task);
            return task;
        } catch (error) {
            console.warn(i18n.download.streamSaverInitFailed, error);
            return null;
        }
    }

    
    /**
     * 请求单文件下载（优先本地/HTTP，失败则走分片）。
     * @param {Object} file 文件元数据
     * @returns {Promise<void>}
     */
    async function requestFileDownload(file) {
        if (!file || !ctx.socket || ctx.socket.readyState !== WebSocket.OPEN || !ctx.currentDeviceId) {
            console.warn(i18n.download.unavailable);
            return;
        }
        const rawPath = file.path || ("/" + file.name);
        const path = ctx.normalizePath(rawPath);
        if (!path) return;

        const cached = ctx.localFiles.get(path) || ctx.localFiles.get(rawPath);
        if (cached) {
            try {
                await downloadFromLocalFile();
                return;
            } catch (error) {
                console.warn(i18n.download.localReadFailed, error && error.message ? error.message : error);
                ctx.localFiles.delete(path);
                ctx.localFiles.delete(rawPath);
            }
        }

        if (canUseDirectHttpDownload(file)) {
            startHttpDownload(path, file.name || getFileNameFromPath(path));
            return;
        }

        const fileName = file.name || getFileNameFromPath(path);
        const workerPrepared = await setupWorkerDownload(path, fileName, file.size);
        if (!workerPrepared) {
            console.warn(i18n.download.initFailedCanceled);
            return;
        }

        const sourceDeviceId = ctx.currentDeviceId;
        const chunkSize = ctx.DEFAULT_RANGE_CHUNK;
        const fileSize = typeof file.size === "number" ? file.size : null;
        if (fileSize === 0) {
            dispatchChunkToWriter(path, new Uint8Array(), {
                declaredSize: 0,
                chunkEnd: 0,
                isLast: true
            });
            return;
        }
        ctx.rangeDownloadTasks.delete(path);
        ctx.rangeDownloadTasks.set(path, {
            deviceId: sourceDeviceId,
            fileSize: fileSize,
            chunkSize: chunkSize,
            nextOffset: 0
        });
        const end = fileSize != null ? Math.min(chunkSize, fileSize) : chunkSize;
        sendReadFileRange(sourceDeviceId, path, 0, end, chunkSize);
    }

    
    /**
     * 请求目录下载并打包为 zip。
     * @param {Object} file 目录元数据
     * @returns {Promise<*>} 打包结果
     */
    async function requestFolderDownload(file) {
        if (!file || !file.isDirectory) {
            console.warn(i18n.download.selectFolder);
            return;
        }
        if (!ctx.socket || ctx.socket.readyState !== WebSocket.OPEN || !ctx.currentDeviceId) {
            console.warn(i18n.download.folderUnavailable);
            return;
        }
        if (ctx.folderDownloadTask) {
            console.warn(i18n.download.folderBusy);
            return;
        }
        const rawPath = file.path || ("/" + file.name);
        const path = ctx.normalizePath(rawPath);
        if (!path) return;
        const folderName = file.name || getFileNameFromPath(path);
        const worker = ensureFolderZipWorker();
        if (!worker) {
            console.warn(i18n.download.folderWorkerInitFailed);
            return;
        }
        const label = sanitizeArchiveLabel(folderName);
        const taskKey = path + "::" + Date.now();
        const folderChunkSize = ctx.DEFAULT_RANGE_CHUNK;
        let resolvePack = null;
        let rejectPack = null;
        const packPromise = new Promise(function(resolve, reject) {
            resolvePack = resolve;
            rejectPack = reject;
        });
        ctx.folderDownloadTask = {
            key: taskKey,
            path: path,
            deviceId: ctx.currentDeviceId,
            chunkSize: folderChunkSize,
            folderName: folderName,
            archiveName: label + ".zip",
            files: [],
            directories: [],
            fileIndex: -1,
            currentFile: null,
            mode: "download",
            sentLastChunk: false,
            finalized: false,
            resolve: resolvePack,
            reject: rejectPack
        };
        try {
            const downloadPrepared = await setupWorkerDownload(taskKey, label + ".zip", null);
            if (!downloadPrepared) {
                console.warn(i18n.download.initFailedCanceled);
                ctx.folderDownloadTask = null;
                if (rejectPack) {
                    rejectPack(new Error(i18n.download.initFailed));
                }
                return packPromise;
            }
            const traversal = await collectFolderEntries(path);
            ctx.folderDownloadTask.files = traversal.files;
            ctx.folderDownloadTask.directories = traversal.directories;
            worker.postMessage({
                type: "INIT_FOLDER_TASK",
                key: taskKey,
                archiveName: ctx.folderDownloadTask.archiveName,
                rootPrefix: label,
                fileCount: traversal.files.length
            });
            traversal.directories.forEach(function(dir) {
                if (!dir.relativePath) return;
                worker.postMessage({
                    type: "REGISTER_DIRECTORY",
                    key: taskKey,
                    relativePath: dir.relativePath
                });
            });
            if (traversal.files.length === 0) {
                worker.postMessage({
                    type: "FINALIZE_FOLDER_TASK",
                    key: taskKey
                });
                return packPromise;
            }
            startNextFolderFile();
        } catch (error) {
            console.error(i18n.download.folderWalkFailed, error);
            abortActiveFolderDownload(i18n.download.folderWalkAbort);
            if (rejectPack) {
                rejectPack(error);
            }
        }
        return packPromise;
    }

    
    /**
     * 遍历目录，收集文件与目录条目。
     * @param {string} rootPath 根路径
     * @returns {Promise<{files: Array, directories: Array}>} 条目集合
     */
    async function collectFolderEntries(rootPath) {
        const normalizedRoot = ctx.normalizePath(rootPath);
        const visited = new Set();
        const queue = [normalizedRoot];
        const files = [];
        const directories = [];

        while (queue.length > 0) {
            const current = queue.shift();
            if (visited.has(current)) continue;
            visited.add(current);

            const relativeDir = buildRelativePath(current, normalizedRoot, true);
            directories.push({
                path: current,
                relativePath: relativeDir
            });

            let children = [];
            children = await requestPathEntries(current);

            children.forEach(function(child) {
                const childPath = resolveChildPath(current, child);
                if (!childPath) return;
                if (child.isDirectory) {
                    queue.push(childPath);
                } else {
                    const relativePath = buildRelativePath(childPath, normalizedRoot, false);
                    files.push({
                        path: childPath,
                        relativePath: relativePath || (child.name || getFileNameFromPath(childPath)),
                        size: typeof child.size === "number" ? child.size : null
                    });
                }
            });
        }

        return { files: files, directories: directories };
    }

    
    /**
     * 请求目录列表。
     * @param {string} path 目录路径
     * @returns {Promise<Array>} 目录条目
     */
    function requestPathEntries(path) {
        if (!ctx.socket || ctx.socket.readyState !== WebSocket.OPEN || !ctx.currentDeviceId) {
            return Promise.reject(new Error(i18n.download.connectionUnavailable));
        }
        const normalized = ctx.normalizePath(path);
        return new Promise(function(resolve, reject) {
            const existing = ctx.pendingSnapshotResolvers.get(normalized);
            if (existing && typeof existing.reject === "function") {
                try {
                    existing.reject(new Error(i18n.download.dirRequestOverridden));
                } catch (error) {
                    console.warn(i18n.download.cleanupOldRequestFailed, error);
                }
            }
            const timer = setTimeout(function() {
                const resolver = ctx.pendingSnapshotResolvers.get(normalized);
                if (resolver) {
                    ctx.pendingSnapshotResolvers.delete(normalized);
                }
                reject(new Error(i18n.download.listTimeout));
            }, 10000);
            ctx.pendingSnapshotResolvers.set(normalized, {
                
                resolve: function(files) {
                    clearTimeout(timer);
                    resolve(files || []);
                },
                
                reject: function(error) {
                    clearTimeout(timer);
                    reject(error || new Error(i18n.download.listCanceled));
                }
            });
            ctx.socket.send(JSON.stringify({
                type: "LIST_PATH",
                deviceId: ctx.currentDeviceId,
                path: normalized
            }));
        });
    }

    
    /**
     * 解析子项完整路径。
     * @param {string} parentPath 父路径
     * @param {Object} file 子项
     * @returns {string} 子项路径
     */
    function resolveChildPath(parentPath, file) {
        if (file && typeof file.path === "string" && file.path.length > 0) {
            return ctx.normalizePath(file.path);
        }
        const parent = ctx.normalizePath(parentPath);
        const name = (file && typeof file.name === "string") ? file.name : "";
        if (!name) return parent;
        const cleanName = name.replace(/^\/+/, "");
        if (parent === "/") {
            return "/" + cleanName;
        }
        return (parent.endsWith("/") ? parent : parent + "/") + cleanName;
    }

    
    /**
     * 构建相对路径，目录可追加斜杠。
     * @param {string} targetPath 目标路径
     * @param {string} rootPath 根路径
     * @param {boolean} forDirectory 是否为目录
     * @returns {string} 相对路径
     */
    function buildRelativePath(targetPath, rootPath, forDirectory) {
        const normalizedTarget = ctx.normalizePath(targetPath);
        const normalizedRoot = ctx.normalizePath(rootPath);
        if (normalizedTarget === normalizedRoot) {
            return "";
        }
        if (normalizedRoot === "/") {
            const trimmed = normalizedTarget.replace(/^\/+/, "");
            if (forDirectory && trimmed && !trimmed.endsWith("/")) {
                return trimmed + "/";
            }
            return trimmed;
        }
        const prefix = normalizedRoot.endsWith("/") ? normalizedRoot : normalizedRoot + "/";
        const relative = normalizedTarget.startsWith(prefix)
            ? normalizedTarget.slice(prefix.length)
            : normalizedTarget.replace(/^\/+/, "");
        if (forDirectory && relative && !relative.endsWith("/")) {
            return relative + "/";
        }
        return relative;
    }

    
    /**
     * 清理归档名称，移除非法字符。
     * @param {string} input 原始名称
     * @returns {string} 清理后的名称
     */
    function sanitizeArchiveLabel(input) {
        if (!input) return "folder";
        const trimmed = String(input).trim();
        const sanitized = trimmed.replace(/[\\/:*?"<>|]+/g, "_");
        const collapsed = sanitized.replace(/\s+/g, "_");
        return collapsed || "folder";
    }

    
    /**
     * 推进目录下载到下一个文件。
     */
    function startNextFolderFile() {
        const task = ctx.folderDownloadTask;
        if (!task || !Array.isArray(task.files)) return;
        if (!ctx.socket || ctx.socket.readyState !== WebSocket.OPEN) {
            console.warn(i18n.download.folderCancelConnection);
            abortActiveFolderDownload(i18n.download.connectionUnavailable);
            return;
        }
        const nextIndex = typeof task.fileIndex === "number" ? task.fileIndex + 1 : 0;
        if (nextIndex >= task.files.length) {
            const worker = ensureFolderZipWorker();
            if (worker) {
                worker.postMessage({
                    type: "FINALIZE_FOLDER_TASK",
                    key: task.key
                });
            }
            task.currentFile = null;
            return;
        }
        task.fileIndex = nextIndex;
        const entry = task.files[nextIndex];
        const normalizedEntryPath = ctx.normalizePath(entry.path);
        task.currentFile = {
            path: entry.path,
            normalizedPath: normalizedEntryPath,
            relativePath: entry.relativePath,
            size: entry.size,
            offset: 0
        };
        const worker = ensureFolderZipWorker();
        if (worker) {
            worker.postMessage({
                type: "BEGIN_FILE_ENTRY",
                key: task.key,
                filePath: entry.path,
                relativePath: entry.relativePath,
                size: entry.size
            });
        }
        const taskDeviceId = task.deviceId || ctx.currentDeviceId;
        const chunkSize = task.chunkSize || ctx.DEFAULT_RANGE_CHUNK;
        const expectedSize = typeof entry.size === "number" ? entry.size : null;
        if (expectedSize === 0) {
            dispatchChunkToFolderWorker(task.key, entry.path, new Uint8Array(), { isLast: true });
            task.currentFile = null;
            startNextFolderFile();
            return;
        }
        const end = expectedSize != null ? Math.min(chunkSize, expectedSize) : chunkSize;
        sendReadFileRange(taskDeviceId, entry.path, 0, end, chunkSize);
    }

    
    /**
     * 根据路径推断分片所属设备 ID。
     * @param {string} path 文件路径
     * @returns {string} 设备 ID
     */
    function resolveDeviceIdForPath(path) {
        const normalizedPath = ctx.normalizePath(path || "/");
        const folderTask = ctx.folderDownloadTask;
        if (folderTask && folderTask.currentFile &&
            ctx.normalizePath(folderTask.currentFile.path) === normalizedPath) {
            return folderTask.deviceId || ctx.currentDeviceId;
        }
        const rangeTask = ctx.rangeDownloadTasks.get(normalizedPath);
        if (rangeTask && rangeTask.deviceId) {
            return rangeTask.deviceId;
        }
        return ctx.currentDeviceId;
    }

    
    /**
     * 处理接收到的文件分片。
     * @param {Object} payload 分片消息
     * @returns {Promise<void>}
     */
    async function handleFileRange(payload) {
        const path = payload.filePath || payload.path;
        if (!path) return;

        let chunk = ctx.normalizeChunkData(payload.data);
        if (!chunk || chunk.length === 0) return;

        if (payload.crypto === true) {
            if (!ctx.crypto || !ctx.crypto.available) {
                console.warn(i18n.download.decryptUnsupported);
                cancelRangeDownload(path, i18n.download.decryptUnavailable);
                if (ctx.folderDownloadTask) {
                    abortActiveFolderDownload(i18n.download.decryptUnavailable);
                }
                return;
            }
            const deviceId = resolveDeviceIdForPath(path);
            try {
                chunk = await ctx.crypto.decryptBytes(deviceId, chunk);
            } catch (error) {
                console.warn(i18n.download.decryptChunkFailed, error);
                if (ctx.crypto && ctx.crypto.clearDeviceKey && deviceId &&
                    deviceId !== ctx.selfDeviceId) {
                    ctx.crypto.clearDeviceKey(deviceId);
                }
                if (ctx.showCryptoError) {
                    const deviceName = ctx.getDeviceName ? ctx.getDeviceName(deviceId) : "";
                    ctx.showCryptoError(deviceId, deviceName, i18n.crypto.decryptFailedDetailed);
                }
                cancelRangeDownload(path, i18n.crypto.decryptFailedShort);
                if (ctx.folderDownloadTask) {
                    abortActiveFolderDownload(i18n.crypto.decryptFailedShort);
                }
                return;
            }
        }

        const expectedSize = typeof payload.fileSize === "number" ? payload.fileSize : (typeof payload.size === "number" ? payload.size : null);
        const rangeStart = typeof payload.rangeStart === "number" ? payload.rangeStart : (typeof payload.start === "number" ? payload.start : 0);
        const chunkEnd = typeof payload.rangeEnd === "number" ? payload.rangeEnd : (typeof payload.end === "number" ? payload.end : (rangeStart + chunk.length));
        const isLastChunk = payload.isLast === true || (expectedSize != null && chunkEnd >= expectedSize);

        const normalizedPath = ctx.normalizePath(path);
        const activeFolderFile = ctx.folderDownloadTask && ctx.folderDownloadTask.currentFile;
        if (activeFolderFile && activeFolderFile.normalizedPath === normalizedPath) {
            dispatchChunkToFolderWorker(ctx.folderDownloadTask.key, activeFolderFile.path, chunk, {
                isLast: isLastChunk
            });
            if (isLastChunk) {
                ctx.folderDownloadTask.currentFile = null;
                startNextFolderFile();
            } else {
                activeFolderFile.offset = chunkEnd;
                if (expectedSize != null && (typeof activeFolderFile.size !== "number" || activeFolderFile.size !== expectedSize)) {
                    activeFolderFile.size = expectedSize;
                }
                const task = ctx.folderDownloadTask;
                if (task && task.currentFile && task.currentFile.normalizedPath === normalizedPath) {
                    const deviceId = task.deviceId || ctx.currentDeviceId;
                    const chunkSizeToUse = task.chunkSize || ctx.DEFAULT_RANGE_CHUNK;
                    requestNextRange(deviceId, task.currentFile.path, chunkEnd, expectedSize, chunkSizeToUse);
                }
            }
            return;
        }

        dispatchChunkToWriter(normalizedPath, chunk, {
            declaredSize: expectedSize,
            chunkEnd: chunkEnd,
            isLast: isLastChunk
        });

        const rangeTask = ctx.rangeDownloadTasks.get(normalizedPath);
        if (!rangeTask) return;
        if (expectedSize != null && (typeof rangeTask.fileSize !== "number" || rangeTask.fileSize !== expectedSize)) {
            rangeTask.fileSize = expectedSize;
        }
        if (isLastChunk) {
            ctx.rangeDownloadTasks.delete(normalizedPath);
            return;
        }
        rangeTask.nextOffset = chunkEnd;
        requestNextRange(rangeTask.deviceId || ctx.currentDeviceId, normalizedPath, chunkEnd, rangeTask.fileSize, rangeTask.chunkSize);
    }

    
    /**
     * 响应对端的文件分片请求。
     * @param {Object} payload 分片请求
     * @returns {Promise<void>}
     */
    async function handleFileRangeRequest(payload) {
        const rawPath = payload.filePath || payload.path;
        const targetDeviceId = payload.targetDeviceId || payload.deviceId;
        if (!rawPath || !targetDeviceId) return;
        if (!ctx.socket || ctx.socket.readyState !== WebSocket.OPEN) return;
        const path = ctx.normalizePath(rawPath);
        const file = ctx.localFiles.get(path) || ctx.localFiles.get(rawPath);
        if (!file) {
            console.warn(i18n.download.localFileMissing, path);
            return;
        }

        const totalSize = file.size;
        const start = typeof payload.rangeStart === "number" ? payload.rangeStart : (payload.start || 0);
        const requestedEnd = typeof payload.rangeEnd === "number" ? payload.rangeEnd : payload.end;
        const safeStart = Math.max(0, start || 0);
        const maxEnd = safeStart + ctx.DEFAULT_RANGE_CHUNK;
        const safeEnd = Math.min(
            typeof requestedEnd === "number" ? requestedEnd : maxEnd,
            maxEnd,
            totalSize
        );
        if (safeStart >= totalSize || safeEnd <= safeStart) return;

        const blob = file.slice(safeStart, safeEnd);
        const buffer = await blob.arrayBuffer();
        let payloadBytes = new Uint8Array(buffer);
        let cryptoEnabled = false;
        if (ctx.crypto && ctx.crypto.hasLocalKey && ctx.crypto.hasLocalKey()) {
            if (!ctx.crypto.available) {
                console.warn(i18n.crypto.localNotSupported);
                return;
            }
            try {
                payloadBytes = await ctx.crypto.encryptBytes(ctx.selfDeviceId, payloadBytes);
                cryptoEnabled = true;
            } catch (error) {
                console.warn(i18n.download.encryptChunkFailed, error);
                return;
            }
        }
        const base64 = ctx.bytesToBase64(payloadBytes);
        ctx.socket.send(JSON.stringify({
            type: "FILE_RANGE",
            deviceId: ctx.selfDeviceId || ctx.currentDeviceId,
            targetDeviceId: targetDeviceId,
            path: path,
            start: safeStart,
            end: safeEnd,
            fileSize: totalSize,
            data: base64,
            crypto: cryptoEnabled
        }));
    }

    
    /**
     * 初始化下载任务（StreamSaver/原生保存/Worker）。
     * @param {string} taskKey 任务标识
     * @param {string} fileName 文件名
     * @param {number|null} fileSize 文件大小
     * @returns {Promise<boolean>} 是否准备成功
     */
    async function setupWorkerDownload(taskKey, fileName, fileSize) {
        const meta = { fileName: fileName, path: taskKey };
        ctx.downloadTaskMeta.set(taskKey, meta);

        const streamTask = await initStreamSaverTask(taskKey, fileName, fileSize);
        if (streamTask) {
            return true;
        }

        if (ctx.supportsNativeFileSave) {
            const worker = ensureDownloadWorker();
            if (!worker) return false;
            let fileHandle = null;
            try {
                fileHandle = await window.showSaveFilePicker({
                    suggestedName: fileName || "download.bin"
                });
            } catch (error) {
                console.warn(i18n.download.saveCanceled, error);
                return false;
            }
            worker.postMessage({
                type: "INIT_DOWNLOAD",
                key: taskKey,
                fileName: fileName,
                size: typeof fileSize === "number" ? fileSize : null,
                useStream: true,
                fileHandle: fileHandle
            });
            return true;
        }

        const worker = ensureDownloadWorker();
        if (!worker) return false;
        worker.postMessage({
            type: "INIT_DOWNLOAD",
            key: taskKey,
            fileName: fileName,
            size: typeof fileSize === "number" ? fileSize : null,
            useStream: false
        });
        return true;
    }

    
    /**
     * 创建或复用下载 Worker。
     * @returns {Worker|null} Worker 实例
     */
    function ensureDownloadWorker() {
        if (ctx.downloadWorker) return ctx.downloadWorker;
        const workerSource = `const downloadTasks = new Map();


self.onmessage = (event) => {
  const data = event.data || {};
  if (data.type === "INIT_DOWNLOAD") {
    initDownloadTask(data);
    return;
  }
  if (data.type === "WRITE_CHUNK") {
    writeChunk(data);
    return;
  }
  if (data.type === "ABORT_DOWNLOAD") {
    abortTask(data.key);
  }
};


async function initDownloadTask(data) {
  const entry = {
    size: typeof data.size === "number" ? data.size : null,
    received: 0,
    fileName: data.fileName || "download.bin",
    useStream: !!data.useStream,
    writer: null,
    chunks: data.useStream ? null : [],
    finalizing: false
  };
  downloadTasks.set(data.key, entry);
  if (entry.useStream && data.fileHandle) {
    try {
      entry.writer = await data.fileHandle.createWritable();
    } catch (error) {
      downloadTasks.delete(data.key);
      self.postMessage({ type: "WORKER_ERROR", key: data.key, message: error && error.message ? error.message : ${JSON.stringify(i18n.download.openFileFailed)} });
    }
  }
}


async function writeChunk(data) {
  const entry = downloadTasks.get(data.key);
  if (!entry) return;
  if (typeof data.declaredSize === "number" && entry.size == null) {
    entry.size = data.declaredSize;
  }
  const chunk = data.chunk ? new Uint8Array(data.chunk) : new Uint8Array();
  try {
    if (entry.useStream && entry.writer) {
      await entry.writer.write(chunk);
    } else if (entry.chunks) {
      entry.chunks.push(chunk);
    }
    entry.received += chunk.byteLength;
    const totalSize = entry.size;
    const reachedSize = typeof totalSize === "number" && entry.received >= totalSize;
    const chunkEnd = typeof data.chunkEnd === "number" ? data.chunkEnd : null;
    const reachedByEnd = typeof totalSize === "number" && chunkEnd !== null && chunkEnd >= totalSize;
    if (reachedSize || reachedByEnd || data.isLast === true) {
      await finalizeTask(data.key, entry);
    }
  } catch (error) {
    downloadTasks.delete(data.key);
    self.postMessage({ type: "WORKER_ERROR", key: data.key, message: error && error.message ? error.message : ${JSON.stringify(i18n.download.writeFailed)} });
  }
}


async function finalizeTask(key, entry) {
  if (entry.finalizing) return;
  entry.finalizing = true;
  if (entry.useStream && entry.writer) {
    await entry.writer.close();
    self.postMessage({ type: "DOWNLOAD_COMPLETE", key, useStream: true, fileName: entry.fileName });
  } else if (entry.chunks) {
    const total = entry.chunks.reduce((sum, chunk) => sum + chunk.byteLength, 0);
    const merged = new Uint8Array(total);
    let offset = 0;
    for (const chunk of entry.chunks) {
      merged.set(chunk, offset);
      offset += chunk.byteLength;
    }
    self.postMessage({ type: "DOWNLOAD_COMPLETE", key, useStream: false, fileName: entry.fileName, buffer: merged.buffer }, [merged.buffer]);
  }
  downloadTasks.delete(key);
}


function abortTask(key) {
  if (!downloadTasks.has(key)) return;
  downloadTasks.delete(key);
  self.postMessage({ type: "WORKER_ERROR", key, message: ${JSON.stringify(i18n.download.downloadCanceled)} });
}`;
        const blob = new Blob([workerSource], { type: "text/javascript" });
        ctx.downloadWorkerUrl = URL.createObjectURL(blob);
        ctx.downloadWorker = new Worker(ctx.downloadWorkerUrl);
        ctx.downloadWorker.onmessage = handleDownloadWorkerMessage;
        
        ctx.downloadWorker.onerror = function(error) {
            console.error(i18n.download.workerFailure, error.message || error);
        };
        return ctx.downloadWorker;
    }

    
    /**
     * 处理下载 Worker 的消息。
     * @param {MessageEvent} event 消息事件
     */
    function handleDownloadWorkerMessage(event) {
        const data = event.data || {};
        if (data.type === "DOWNLOAD_COMPLETE") {
            const meta = ctx.downloadTaskMeta.get(data.key);
            if (!data.useStream && data.buffer) {
                const bytes = new Uint8Array(data.buffer);
                const customName = (data && data.fileName) || (meta ? meta.fileName : null);
                triggerBrowserDownload(meta ? meta.path : data.key, bytes, customName);
            }
            ctx.downloadTaskMeta.delete(data.key);
            ctx.rangeDownloadTasks.delete(data.key);
        } else if (data.type === "WORKER_ERROR") {
            console.warn(i18n.download.workerError, data.message || data);
            ctx.downloadTaskMeta.delete(data.key);
            ctx.rangeDownloadTasks.delete(data.key);
        }
    }

    
    /**
     * 向下载 Worker 写入分片。
     * @param {string} taskKey 任务标识
     * @param {Uint8Array} chunk 分片数据
     * @param {Object} meta 元信息
     */
    function dispatchChunkToWorker(taskKey, chunk, meta) {
        const worker = ensureDownloadWorker();
        if (!worker) return;
        const buffer = chunk.buffer.slice(chunk.byteOffset, chunk.byteOffset + chunk.byteLength);
        worker.postMessage({
            type: "WRITE_CHUNK",
            key: taskKey,
            chunk: buffer,
            chunkEnd: meta && typeof meta.chunkEnd === "number" ? meta.chunkEnd : null,
            declaredSize: meta && typeof meta.declaredSize === "number" ? meta.declaredSize : null,
            isLast: meta ? !!meta.isLast : false
        }, [buffer]);
    }

    
    /**
     * 向 StreamSaver 或 Worker 写入分片。
     * @param {string} taskKey 任务标识
     * @param {Uint8Array} chunk 分片数据
     * @param {Object} meta 元信息
     */
    function dispatchChunkToWriter(taskKey, chunk, meta) {
        const streamTask = ctx.streamDownloadTasks.get(taskKey);
        if (streamTask && streamTask.mode === "streamsaver" && streamTask.writer) {
            streamTask.writer.write(chunk).catch(function(error) {
                console.warn(i18n.download.streamSaverWriteFailed, error);
                streamTask.abort(i18n.download.writeFailed);
            });
            if (meta && meta.isLast) {
                streamTask.close();
            }
            return;
        }
        dispatchChunkToWorker(taskKey, chunk, meta);
    }

    
    /**
     * 创建或复用目录打包 Worker。
     * @returns {Worker|null} Worker 实例
     */
    function ensureFolderZipWorker() {
        if (ctx.folderZipWorker) return ctx.folderZipWorker;
        ctx.folderZipWorkerUrl = null;
        try {
            ctx.folderZipWorker = new Worker("/static/workers/folder-zip-worker.js");
        } catch (error) {
            console.error(i18n.download.folderWorkerCreateFailed, error);
            return null;
        }
        ctx.folderZipWorker.onmessage = handleFolderZipWorkerMessage;
        
        ctx.folderZipWorker.onerror = function(error) {
            console.error(i18n.download.folderWorkerError, error && error.message ? error.message : error);
        };
        return ctx.folderZipWorker;
    }

    
    /**
     * 完成目录归档并释放任务。
     * @param {Object} task 归档任务
     */
    function finalizeFolderArchive(task) {
        if (!task || task.finalized) return;
        task.finalized = true;
        const archiveName = task.archiveName || "folder.zip";
        if (task.mode === "download") {
            if (!task.sentLastChunk) {
                dispatchChunkToWriter(task.key, new Uint8Array(), { isLast: true });
            }
            if (typeof task.resolve === "function") {
                task.resolve(archiveName);
            }
            console.info(i18n.download.folderArchiveDone, archiveName);
            ctx.folderDownloadTask = null;
            return;
        }
        const archive = typeof File === "function"
            ? new File(task.chunks || [], archiveName, { type: "application/zip" })
            : new Blob(task.chunks || [], { type: "application/zip" });
        ctx.folderArchiveCache.set(task.path, {
            key: task.key,
            name: archiveName,
            archive: archive,
            size: archive.size,
            createdAt: Date.now()
        });
        if (typeof task.resolve === "function") {
            task.resolve(archive);
        }
        console.info(i18n.download.folderArchived, archiveName, archive.size);
        ctx.folderDownloadTask = null;
    }

    
    /**
     * 标记目录归档失败并清理任务。
     * @param {Object} task 归档任务
     * @param {string} message 失败原因
     */
    function failFolderArchive(task, message) {
        if (!task) return;
        if (typeof task.reject === "function") {
            task.reject(new Error(message || i18n.common.canceled));
        }
        ctx.folderDownloadTask = null;
        cancelRangeDownload(task.key, message || i18n.common.canceled);
    }

    
    /**
     * 处理目录打包 Worker 的消息。
     * @param {MessageEvent} event 消息事件
     */
    function handleFolderZipWorkerMessage(event) {
        const data = event.data || {};
        if (data.type === "FOLDER_ZIP_CHUNK") {
            const task = ctx.folderDownloadTask;
            if (task && data.key === task.key) {
                if (data.chunk) {
                    const bytes = new Uint8Array(data.chunk);
                    if (task.mode === "download") {
                        dispatchChunkToWriter(task.key, bytes, { isLast: !!data.isLast });
                        if (data.isLast) {
                            task.sentLastChunk = true;
                            finalizeFolderArchive(task);
                        }
                        return;
                    }
                    if (bytes.byteLength && task.chunks) {
                        task.chunks.push(bytes);
                        task.packedSize = (task.packedSize || 0) + bytes.byteLength;
                    }
                }
                if (data.isLast) {
                    finalizeFolderArchive(task);
                }
            }
            return;
        }
        if (data.type === "FOLDER_ZIP_DONE") {
            const task = ctx.folderDownloadTask;
            if (task && data.key === task.key) {
                finalizeFolderArchive(task);
            }
            return;
        }
        if (data.type === "FOLDER_ZIP_ERROR") {
            const task = ctx.folderDownloadTask;
            if (!data.key || (task && data.key === task.key)) {
                console.warn(i18n.download.folderArchiveFailed, data.message || data);
                if (task) {
                    failFolderArchive(task, data.message || i18n.common.canceled);
                }
            } else {
                console.warn(i18n.download.folderCompressError, data.message || data);
            }
        }
    }

    
    /**
     * 向目录打包 Worker 投递分片数据。
     * @param {string} taskKey 任务标识
     * @param {string} filePath 文件路径
     * @param {Uint8Array} chunk 分片数据
     * @param {Object} meta 元信息
     */
    function dispatchChunkToFolderWorker(taskKey, filePath, chunk, meta) {
        const worker = ensureFolderZipWorker();
        if (!worker) return;
        const buffer = chunk.buffer.slice(chunk.byteOffset, chunk.byteOffset + chunk.byteLength);
        worker.postMessage({
            type: "FOLDER_FILE_CHUNK",
            key: taskKey,
            filePath: filePath,
            chunk: buffer,
            isLast: meta ? !!meta.isLast : false
        }, [buffer]);
    }

    
    /**
     * 从本地缓存触发浏览器下载。
     * @param {string} taskKey 任务标识
     * @param {Uint8Array} uint8Data 数据
     * @param {string} [overrideName] 自定义文件名
     * @returns {Promise<void>}
     */
    async function downloadFromLocalFile(taskKey, uint8Data, overrideName) {
        const buffer = new Uint8Array(await file.arrayBuffer());
        triggerBrowserDownload(path, buffer, overrideName);
    }

    
    /**
     * 通过 Blob 触发浏览器下载。
     * @param {string} taskKey 任务标识
     * @param {Uint8Array} uint8Data 文件数据
     * @param {string} [overrideName] 自定义文件名
     */
    function triggerBrowserDownload(taskKey, uint8Data, overrideName) {
        const blob = new Blob([uint8Data], { type: "application/octet-stream" });
        const url = URL.createObjectURL(blob);
        const fileName = overrideName || taskKey.split("/").filter(function(seg) { return seg; }).pop() || "download.bin";
        const anchor = document.createElement("a");
        anchor.href = url;
        anchor.download = fileName;
        document.body.appendChild(anchor);
        anchor.click();
        document.body.removeChild(anchor);
        setTimeout(function() { URL.revokeObjectURL(url); }, 1000);
    }

    
    /**
     * 判断是否可走直连 HTTP 下载。
     * @param {Object} file 文件元数据
     * @returns {boolean} 是否可直连
     */
    function canUseDirectHttpDownload(file) {
        if (!file || !file.path) return false;
        if (!ctx.currentDeviceId || !ctx.hostDeviceId || !ctx.selfDeviceId) return false;
        const isHostClient = ctx.selfDeviceId === ctx.hostDeviceId;
        return isHostClient && ctx.currentDeviceId === ctx.hostDeviceId;
    }

    
    /**
     * 通过 HTTP 触发下载。
     * @param {string} path 文件路径
     * @param {string} fileName 文件名
     */
    function startHttpDownload(path, fileName) {
        if (!path) return;
        const normalized = path.startsWith("/") ? path : "/" + path;
        const url = new URL(normalized, window.location.origin);
        const currentQuery = window.location.search;
        if (currentQuery && !url.search) {
            url.search = currentQuery;
        }
        const anchor = document.createElement("a");
        anchor.href = url.toString();
        anchor.download = fileName || getFileNameFromPath(path);
        anchor.style.display = "none";
        document.body.appendChild(anchor);
        anchor.click();
        document.body.removeChild(anchor);
    }

    
    /**
     * 消费等待中的目录快照请求。
     * @param {string} snapshotPath 快照路径
     * @param {Array} files 文件列表
     * @returns {boolean} 是否已消费
     */
    function consumePendingSnapshot(snapshotPath, files) {
        if (!snapshotPath) return false;
        const resolver = ctx.pendingSnapshotResolvers.get(snapshotPath);
        if (!resolver) return false;
        ctx.pendingSnapshotResolvers.delete(snapshotPath);
        try {
            resolver.resolve(files || []);
        } catch (error) {
            console.warn(i18n.download.snapshotProcessFailed, error);
        }
        return true;
    }

    
    /**
     * 拒绝所有待处理的目录快照请求。
     * @param {string} message 取消原因
     */
    function rejectAllPendingSnapshots(message) {
        const entries = Array.from(ctx.pendingSnapshotResolvers.values());
        ctx.pendingSnapshotResolvers.clear();
        entries.forEach(function(resolver) {
            if (resolver && typeof resolver.reject === "function") {
                try {
                    resolver.reject(new Error(message || i18n.download.listRequestCanceled));
                } catch (error) {
                    console.warn(i18n.download.listRequestNotifyFailed, error);
                }
            }
        });
    }

    
    /**
     * 中止目录下载任务并清理。
     * @param {string} reason 取消原因
     */
    function abortActiveFolderDownload(reason) {
        if (!ctx.folderDownloadTask) return;
        const task = ctx.folderDownloadTask;
        if (typeof task.reject === "function") {
            task.reject(new Error(reason || i18n.common.canceled));
        }
        if (ctx.folderZipWorker) {
            try {
                ctx.folderZipWorker.postMessage({
                    type: "ABORT_FOLDER_TASK",
                    key: task.key,
                    message: reason || i18n.common.canceled
                });
            } catch (error) {
                console.warn(i18n.download.cancelFolderCompressFailed, error);
            }
        }
        cancelRangeDownload(task.key, reason || i18n.common.canceled);
        ctx.folderDownloadTask = null;
    }

    
    /**
     * 取消单个分片下载任务。
     * @param {string} taskKey 任务标识
     * @param {string} reason 取消原因
     */
    function cancelRangeDownload(taskKey, reason) {
        const key = ctx.normalizePath(taskKey || "");
        if (!key || key === "/") return;
        ctx.rangeDownloadTasks.delete(key);
        const streamTask = ctx.streamDownloadTasks.get(key);
        if (streamTask && typeof streamTask.abort === "function") {
            streamTask.abort(reason || "cancelled");
        }
        if (ctx.downloadWorker) {
            try {
                ctx.downloadWorker.postMessage({ type: "ABORT_DOWNLOAD", key: key });
            } catch (error) {}
        }
        ctx.downloadTaskMeta.delete(key);
    }

    
    /**
     * 取消全部分片下载任务。
     * @param {string} reason 取消原因
     */
    function cancelAllRangeDownloads(reason) {
        const keys = Array.from(ctx.rangeDownloadTasks.keys());
        keys.forEach(function(key) {
            cancelRangeDownload(key, reason);
        });
        ctx.rangeDownloadTasks.clear();
    }

    ctx.requestFileDownload = requestFileDownload;
    ctx.requestFolderDownload = requestFolderDownload;
    ctx.handleFileRange = handleFileRange;
    ctx.handleFileRangeRequest = handleFileRangeRequest;
    ctx.consumePendingSnapshot = consumePendingSnapshot;
    ctx.rejectAllPendingSnapshots = rejectAllPendingSnapshots;
    ctx.abortActiveFolderDownload = abortActiveFolderDownload;
    ctx.cancelRangeDownload = cancelRangeDownload;
    ctx.cancelAllRangeDownloads = cancelAllRangeDownloads;
}
