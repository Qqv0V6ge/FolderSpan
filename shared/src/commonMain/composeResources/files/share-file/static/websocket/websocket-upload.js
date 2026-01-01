/**
 * 初始化上传模块，处理选择/拖拽上传与本地索引。
 * @param {Object} ctx 连接上下文与依赖集合
 */
export function initUploadModule(ctx) {
  const i18n = ctx.i18n || (typeof globalThis !== "undefined" ? globalThis.I18N : null);

  
  /**
   * 显示上传中的提示。
   */
  function showUploadSnackbar() {
    if (!ctx.showSnackbar) return;
    const message = i18n && i18n.upload && i18n.upload.uploading ? i18n.upload.uploading : "正在上传中";
    ctx.showSnackbar(message, 3000);
  }

  
  /**
   * 绑定文件/文件夹上传按钮事件。
   */
  function bindUploadButtons() {
    if (ctx.uploadFilesBtn && ctx.uploadFilesInput) {
      ctx.uploadFilesBtn.addEventListener("click", function() {
        ctx.uploadFilesInput.click();
      });
      ctx.uploadFilesInput.addEventListener("change", function() {
        handleUploadFiles(ctx.uploadFilesInput.files);
      });
    }
    if (ctx.uploadFolderBtn && ctx.uploadFolderInput) {
      ctx.uploadFolderBtn.addEventListener("click", function() {
        ctx.uploadFolderInput.click();
      });
      ctx.uploadFolderInput.addEventListener("change", function() {
        handleUploadFiles(ctx.uploadFolderInput.files);
      });
    }
  }

  
  /**
   * 判断 WebSocket 是否已连接。
   * @returns {boolean} 是否可用
   */
  function isSocketOpen() {
    return !!(ctx.socket && ctx.socket.readyState === WebSocket.OPEN);
  }

  
  /**
   * 确保待上传队列已初始化。
   */
  function ensurePendingUploadQueue() {
    if (!ctx.pendingUploadQueue) {
      ctx.pendingUploadQueue = [];
    }
  }

  
  /**
   * 加入待上传队列，并记录刷新信息。
   * @param {Array<Object>} tasks 上传任务
   * @param {Object} refreshInfo 刷新信息
   */
  function enqueuePendingUploads(tasks, refreshInfo) {
    if (!tasks || tasks.length === 0) return;
    ensurePendingUploadQueue();
    tasks.forEach(function(task) { ctx.pendingUploadQueue.push(task); });
    if (refreshInfo) {
      ctx.pendingUploadRefresh = refreshInfo;
    }
  }

  
  /**
   * 规范化上传条目为 {file, relativePath} 列表。
   * @param {FileList|Array} fileList 原始文件列表
   * @returns {Array<Object>} 规范化条目
   */
  function normalizeUploadItems(fileList) {
    if (!fileList) return [];
    if (Array.isArray(fileList)) {
      return fileList.map(function(item) {
        if (!item) return null;
        if (item.file instanceof File) {
          const relativePath = item.relativePath || item.file.webkitRelativePath || item.file.name;
          return { file: item.file, relativePath: relativePath };
        }
        if (item instanceof File) {
          return { file: item, relativePath: item.webkitRelativePath || item.name };
        }
        return null;
      }).filter(Boolean);
    }
    return Array.from(fileList).map(function(file) {
      if (!(file instanceof File)) return null;
      return { file: file, relativePath: file.webkitRelativePath || file.name };
    }).filter(Boolean);
  }

  
  /**
   * 拼接相对路径片段。
   * @param {string} parent 父路径
   * @param {string} child 子路径
   * @returns {string} 拼接结果
   */
  function joinRelativePath(parent, child) {
    if (!parent) return child;
    return parent + "/" + child;
  }

  
  /**
   * 读取目录下所有条目（递归读取 reader）。
   * @param {FileSystemDirectoryReader} reader 目录读取器
   * @returns {Promise<Array>} 条目列表
   */
  function readAllEntries(reader) {
    return new Promise(function(resolve) {
      const entries = [];
      
      function readBatch() {
        reader.readEntries(function(batch) {
          if (!batch || batch.length === 0) {
            resolve(entries);
            return;
          }
          entries.push.apply(entries, batch);
          readBatch();
        }, function() {
          resolve(entries);
        });
      }
      readBatch();
    });
  }

  
  /**
   * 递归遍历 DataTransferEntry 并收集文件。
   * @param {Object} entry 入口条目
   * @param {string} parentPath 父路径
   * @param {Array<Object>} items 收集列表
   * @returns {Promise<void>}
   */
  function traverseEntry(entry, parentPath, items) {
    if (!entry) return Promise.resolve();
    if (entry.isFile) {
      return new Promise(function(resolve) {
        entry.file(function(file) {
          const relativePath = joinRelativePath(parentPath, entry.name || file.name);
          items.push({ file: file, relativePath: relativePath });
          resolve();
        }, function() {
          resolve();
        });
      });
    }
    if (entry.isDirectory) {
      const reader = entry.createReader();
      return readAllEntries(reader).then(function(children) {
        const nextParent = joinRelativePath(parentPath, entry.name);
        const tasks = children.map(function(child) {
          return traverseEntry(child, nextParent, items);
        });
        return Promise.all(tasks).then(function() {});
      });
    }
    return Promise.resolve();
  }

  
  /**
   * 从 DataTransfer 中提取上传条目。
   * @param {DataTransfer} dataTransfer 拖拽数据
   * @returns {Promise<Array<Object>>} 上传条目
   */
  async function extractUploadItemsFromDataTransfer(dataTransfer) {
    if (!dataTransfer) return [];
    const items = [];
    const dtItems = dataTransfer.items ? Array.from(dataTransfer.items) : [];
    if (dtItems.length > 0) {
      const tasks = [];
      dtItems.forEach(function(item) {
        if (item.kind !== "file") return;
        const entry = item.webkitGetAsEntry ? item.webkitGetAsEntry() : null;
        if (entry) {
          tasks.push(traverseEntry(entry, "", items));
        } else {
          const file = item.getAsFile();
          if (file) {
            items.push({ file: file, relativePath: file.webkitRelativePath || file.name });
          }
        }
      });
      await Promise.all(tasks);
      if (items.length > 0) return items;
    }
    if (dataTransfer.files && dataTransfer.files.length > 0) {
      return Array.from(dataTransfer.files).map(function(file) {
        return { file: file, relativePath: file.webkitRelativePath || file.name };
      });
    }
    return [];
  }

  
  /**
   * 确保指定目录的本地索引存在。
   * @param {string} path 目录路径
   * @returns {{files: Map, dirs: Map}} 目录索引
   */
  function ensureDirectoryIndex(path) {
    if (!ctx.localDirectoryIndex) {
      ctx.localDirectoryIndex = new Map();
    }
    const normalized = ctx.normalizePath(path);
    if (!ctx.localDirectoryIndex.has(normalized)) {
      ctx.localDirectoryIndex.set(normalized, {
        files: new Map(),
        dirs: new Map()
      });
    }
    return ctx.localDirectoryIndex.get(normalized);
  }

  
  /**
   * 拼接路径（处理根路径）。
   * @param {string} parent 父路径
   * @param {string} child 子路径
   * @returns {string} 拼接结果
   */
  function joinPath(parent, child) {
    if (parent === "/") return "/" + child;
    return parent + "/" + child;
  }

  
  /**
   * 拆分路径为父路径与名称。
   * @param {string} path 目标路径
   * @returns {{parent: string|null, name: string}} 拆分结果
   */
  function splitPath(path) {
    const normalized = ctx.normalizePath(path);
    if (normalized === "/") return { parent: null, name: "" };
    const trimmed = normalized.replace(/^\/+/, "");
    const lastSlash = trimmed.lastIndexOf("/");
    if (lastSlash === -1) {
      return { parent: "/", name: trimmed };
    }
    const parent = "/" + trimmed.substring(0, lastSlash);
    const name = trimmed.substring(lastSlash + 1);
    return { parent: parent || "/", name: name };
  }

  
  /**
   * 将本地文件写入目录索引。
   * @param {string} logicalPath 逻辑路径
   * @param {File} file 文件对象
   */
  function indexLocalFile(logicalPath, file) {
    const normalizedPath = ctx.normalizePath(logicalPath);
    if (!normalizedPath || normalizedPath === "/") return;
    const trimmed = normalizedPath.replace(/^\/+/, "");
    if (!trimmed) return;
    const segments = trimmed.split("/");
    let current = "/";
    ensureDirectoryIndex(current);

    segments.forEach(function(seg, index) {
      if (!seg) return;
      const isLast = index === segments.length - 1;
      if (isLast) {
        const entry = ensureDirectoryIndex(current);
        entry.files.set(seg, {
          path: joinPath(current, seg),
          name: seg,
          size: typeof file.size === "number" ? file.size : 0,
          isDirectory: false
        });
        return;
      }

      const parentEntry = ensureDirectoryIndex(current);
      const dirPath = joinPath(current, seg);
      if (!parentEntry.dirs.has(seg)) {
        parentEntry.dirs.set(seg, {
          path: dirPath,
          name: seg,
          size: 0,
          isDirectory: true
        });
      }
      current = dirPath;
      ensureDirectoryIndex(current);
    });
  }

  
  /**
   * 构建目录快照列表。
   * @param {string} path 目录路径
   * @returns {Array<Object>} 目录条目
   */
  function buildDirectorySnapshot(path) {
    if (!ctx.localDirectoryIndex) return [];
    const normalized = ctx.normalizePath(path);
    const entry = ctx.localDirectoryIndex.get(normalized);
    if (!entry) return [];
    const items = [];
    entry.dirs.forEach(function(value) {
      const dirPath = ctx.normalizePath(value.path || "");
      const dirEntry = ctx.localDirectoryIndex.get(dirPath);
      const count = dirEntry ? (dirEntry.dirs.size + dirEntry.files.size) : 0;
      items.push({
        path: value.path,
        name: value.name,
        size: count,
        isDirectory: true
      });
    });
    entry.files.forEach(function(value) { items.push(value); });
    return items;
  }

  
  /**
   * 判断本地索引是否包含指定条目。
   * @param {string} path 目标路径
   * @param {boolean} isDirectory 是否为目录
   * @returns {boolean} 是否存在
   */
  function hasLocalEntry(path, isDirectory) {
    if (!ctx.localDirectoryIndex) return false;
    const normalized = ctx.normalizePath(path);
    const info = splitPath(normalized);
    if (!info.parent || !info.name) return false;
    const parentEntry = ctx.localDirectoryIndex.get(info.parent);
    if (!parentEntry) return false;
    if (isDirectory) {
      return parentEntry.dirs && parentEntry.dirs.has(info.name);
    }
    return parentEntry.files && parentEntry.files.has(info.name);
  }

  
  /**
   * 清理空目录索引节点。
   * @param {string} startPath 起始路径
   */
  function cleanupEmptyDirectories(startPath) {
    if (!ctx.localDirectoryIndex) return;
    let current = startPath;
    while (current && current !== "/") {
      const entry = ctx.localDirectoryIndex.get(current);
      if (!entry) {
        const info = splitPath(current);
        current = info.parent;
        continue;
      }
      if (entry.files.size === 0 && entry.dirs.size === 0) {
        ctx.localDirectoryIndex.delete(current);
        const info = splitPath(current);
        if (info.parent && info.name) {
          const parentEntry = ctx.localDirectoryIndex.get(info.parent);
          if (parentEntry && parentEntry.dirs) {
            parentEntry.dirs.delete(info.name);
          }
        }
        current = info.parent;
      } else {
        break;
      }
    }
    if (current === "/" && ctx.localDirectoryIndex) {
      const rootEntry = ctx.localDirectoryIndex.get("/");
      if (rootEntry && rootEntry.files.size === 0 && rootEntry.dirs.size === 0) {
        ctx.localDirectoryIndex.delete("/");
      }
    }
  }

  
  /**
   * 从本地索引中删除文件。
   * @param {string} path 文件路径
   * @returns {boolean} 是否删除成功
   */
  function removeLocalFile(path) {
    if (!ctx.localDirectoryIndex) return false;
    const normalized = ctx.normalizePath(path);
    const info = splitPath(normalized);
    if (!info.parent || !info.name) return false;
    const parentEntry = ctx.localDirectoryIndex.get(info.parent);
    if (!parentEntry || !parentEntry.files || !parentEntry.files.has(info.name)) {
      return false;
    }
    parentEntry.files.delete(info.name);
    if (ctx.localFiles) {
      ctx.localFiles.delete(normalized);
    }
    cleanupEmptyDirectories(info.parent);
    return true;
  }

  
  /**
   * 从本地索引中删除目录及其子项。
   * @param {string} path 目录路径
   * @returns {boolean} 是否删除成功
   */
  function removeLocalDirectory(path) {
    if (!ctx.localDirectoryIndex) return false;
    const normalized = ctx.normalizePath(path);
    if (normalized === "/") return false;
    const info = splitPath(normalized);
    if (!info.parent || !info.name) return false;
    const parentEntry = ctx.localDirectoryIndex.get(info.parent);
    if (!parentEntry || !parentEntry.dirs || !parentEntry.dirs.has(info.name)) {
      return false;
    }

    if (ctx.localFiles) {
      Array.from(ctx.localFiles.keys()).forEach(function(key) {
        const normalizedKey = ctx.normalizePath(key);
        if (normalizedKey === normalized || normalizedKey.startsWith(normalized + "/")) {
          ctx.localFiles.delete(key);
        }
      });
    }

    const keys = Array.from(ctx.localDirectoryIndex.keys());
    keys.forEach(function(key) {
      const normalizedKey = ctx.normalizePath(key);
      if (normalizedKey === normalized || normalizedKey.startsWith(normalized + "/")) {
        ctx.localDirectoryIndex.delete(key);
      }
    });

    parentEntry.dirs.delete(info.name);
    cleanupEmptyDirectories(info.parent);
    return true;
  }

  
  /**
   * 删除本地索引条目（文件或目录）。
   * @param {string} path 目标路径
   * @param {boolean} isDirectory 是否为目录
   * @returns {boolean} 是否删除成功
   */
  function removeLocalEntry(path, isDirectory) {
    if (!path) return false;
    if (isDirectory) {
      return removeLocalDirectory(path);
    }
    return removeLocalFile(path);
  }

  
  /**
   * 请求刷新目录列表（可切换设备）。
   * @param {Object} info 刷新信息
   */
  function requestListRefresh(info) {
    if (!info) return;
    const targetPath = info.path || "/";
    const targetDeviceId = info.deviceId || ctx.currentDeviceId;
    if (targetDeviceId && targetDeviceId !== ctx.currentDeviceId && ctx.setActiveDevice) {
      ctx.setActiveDevice(targetDeviceId, ctx.getDeviceName(targetDeviceId), true);
    }
    if (ctx.listPath) {
      ctx.listPath(targetPath);
    } else if (isSocketOpen()) {
      ctx.showFileListLoading(i18n.fileList.loadingFolder);
      ctx.socket.send(JSON.stringify({
        type: "LIST_PATH",
        deviceId: targetDeviceId || ctx.currentDeviceId,
        path: targetPath
      }));
    }
  }

  
  /**
   * 发送待上传队列中的任务。
   * @returns {boolean} 是否执行
   */
  function flushPendingUploads() {
    if (!isSocketOpen()) return false;
    ensurePendingUploadQueue();
    const pending = ctx.pendingUploadQueue.splice(0, ctx.pendingUploadQueue.length);
    const refreshInfo = ctx.pendingUploadRefresh;
    ctx.pendingUploadRefresh = null;
    if (refreshInfo) {
      requestListRefresh(refreshInfo);
    }
    if (pending.length === 0) return true;
    const shouldNotify = pending.some(function(task) {
      if (!task || !task.file) return false;
      const targetId = task.deviceId || ctx.selfDeviceId || ctx.currentDeviceId;
      if (!targetId) return false;
      return !ctx.selfDeviceId || targetId !== ctx.selfDeviceId;
    });
    if (shouldNotify) {
      showUploadSnackbar();
    }
    pending.forEach(function(task) {
      if (!task || !task.file) return;
      const targetId = task.deviceId || ctx.selfDeviceId || ctx.currentDeviceId;
      const shouldStreamToServer = !ctx.selfDeviceId || targetId !== ctx.selfDeviceId;
      if (shouldStreamToServer) {
        uploadFileChunks(task);
      }
    });
    return true;
  }

  
  /**
   * 处理选择/拖拽的上传文件。
   * @param {FileList|Array} fileList 文件列表
   * @returns {Promise<void>}
   */
  async function handleUploadFiles(fileList) {
    const uploadItems = normalizeUploadItems(fileList);
    if (uploadItems.length === 0) return;

    const uploadTargetId = ctx.selfDeviceId || ctx.currentDeviceId;
    if (!uploadTargetId) {
      console.warn(i18n.upload.deviceMissing);
      return;
    }

    const uploadTargetName = ctx.selfDeviceName || ctx.getDeviceName(uploadTargetId) || "";
    if (ctx.selfDeviceId && uploadTargetId !== ctx.currentDeviceId) {
      ctx.setActiveDevice(uploadTargetId, uploadTargetName, true);
    }

    const uploadQueue = [];

    uploadItems.forEach(function(item) {
      const file = item.file;
      const raw = item.relativePath || file.webkitRelativePath || file.name;
      const normalized = raw.split("/")
        .filter(function(seg) { return seg && seg !== "." && seg !== ".."; })
        .join("/");
      if (!normalized) return;
      const logicalPath = "/" + normalized;
      uploadQueue.push({ file: file, path: logicalPath, deviceId: uploadTargetId });
      ctx.localFiles.set(logicalPath, file);
      indexLocalFile(logicalPath, file);
    });
    if (uploadQueue.length === 0) return;

    if (ctx.uploadFilesInput) ctx.uploadFilesInput.value = "";
    if (ctx.uploadFolderInput) ctx.uploadFolderInput.value = "";

    const shouldStreamToServer = !ctx.selfDeviceId || uploadTargetId !== ctx.selfDeviceId;
    showUploadSnackbar();
    if (!isSocketOpen()) {
      enqueuePendingUploads(uploadQueue, { deviceId: uploadTargetId, path: "/" });
      return;
    }
    requestListRefresh({ deviceId: uploadTargetId, path: "/" });
    if (shouldStreamToServer) {
      uploadQueue.forEach(function(item) {
        uploadFileChunks(item);
      });
    } else {
      console.log(i18n.upload.skipUpload, uploadQueue.length);
    }
  }

  
  /**
   * 按分片上传文件数据。
   * @param {Object} task 上传任务
   * @returns {Promise<void>}
   */
  async function uploadFileChunks(task) {
    if (!task || !task.file) return;
    const file = task.file;
    const path = task.path;
    const targetDeviceId = task.deviceId || ctx.selfDeviceId || ctx.currentDeviceId;
    if (!targetDeviceId) {
      console.warn(i18n.upload.missingTarget);
      return;
    }
    const chunkSize = ctx.DEFAULT_RANGE_CHUNK;
    let offset = 0;

    while (offset < file.size) {
      const end = Math.min(offset + chunkSize, file.size);
      const blob = file.slice(offset, end);
      const buffer = await blob.arrayBuffer();
      const base64 = ctx.arrayBufferToBase64(buffer);
      ctx.socket.send(JSON.stringify({
        type: "UPLOAD_FILE_CHUNK",
        deviceId: targetDeviceId,
        path: path,
        size: file.size,
        start: offset,
        end: end,
        isLast: end >= file.size,
        data: base64
      }));
      offset = end;
    }
  }

  
  /**
   * 绑定拖拽上传事件。
   */
  function bindDragAndDrop() {
    const dropOverlay = ctx.dropOverlay;
    let dragDepth = 0;

    
    /**
     * 控制拖拽覆盖层显示/隐藏。
     * @param {boolean} isVisible 是否可见
     */
    function setOverlayVisible(isVisible) {
      if (!dropOverlay) return;
      dropOverlay.classList.toggle("drop-overlay--active", isVisible);
      dropOverlay.setAttribute("aria-hidden", isVisible ? "false" : "true");
    }

    
    /**
     * 判断事件是否包含文件传输。
     * @param {DragEvent} event 拖拽事件
     * @returns {boolean} 是否包含文件
     */
    function hasFileTransfer(event) {
      if (!event || !event.dataTransfer) return false;
      const types = event.dataTransfer.types ? Array.from(event.dataTransfer.types) : [];
      return types.includes("Files") || (event.dataTransfer.files && event.dataTransfer.files.length > 0);
    }

    
    /**
     * 处理拖拽进入。
     * @param {DragEvent} event 拖拽事件
     */
    function handleDragEnter(event) {
      if (!hasFileTransfer(event)) return;
      dragDepth += 1;
      setOverlayVisible(true);
    }

    
    /**
     * 处理拖拽悬停。
     * @param {DragEvent} event 拖拽事件
     */
    function handleDragOver(event) {
      if (!hasFileTransfer(event)) return;
      event.preventDefault();
      if (event.dataTransfer) {
        event.dataTransfer.dropEffect = "copy";
      }
    }

    
    /**
     * 处理拖拽离开。
     * @param {DragEvent} event 拖拽事件
     */
    function handleDragLeave(event) {
      if (!hasFileTransfer(event)) return;
      dragDepth = Math.max(0, dragDepth - 1);
      if (dragDepth === 0) {
        setOverlayVisible(false);
      }
    }

    
    /**
     * 处理文件拖放。
     * @param {DragEvent} event 拖拽事件
     */
    function handleDrop(event) {
      if (!hasFileTransfer(event)) return;
      event.preventDefault();
      dragDepth = 0;
      setOverlayVisible(false);

      extractUploadItemsFromDataTransfer(event.dataTransfer).then(function(items) {
        if (items.length > 0) {
          handleUploadFiles(items);
        }
      });
    }

    document.addEventListener("dragenter", handleDragEnter);
    document.addEventListener("dragover", handleDragOver);
    document.addEventListener("dragleave", handleDragLeave);
    document.addEventListener("drop", handleDrop);
    document.addEventListener("dragend", function() {
      dragDepth = 0;
      setOverlayVisible(false);
    });
  }

  
  /**
   * 响应目录列表请求（本地索引/加密）。
   * @param {Object} payload 请求参数
   * @returns {Promise<void>}
   */
  async function handleListPathRequest(payload) {
    if (!ctx.socket || ctx.socket.readyState !== WebSocket.OPEN) return;
    const rawPath = payload.currentPath || payload.filePath || payload.path || "/";
    const normalized = ctx.normalizePath(rawPath);
    const items = buildDirectorySnapshot(normalized);
    const deviceId = ctx.selfDeviceId || ctx.currentDeviceId;
    if (!deviceId) return;
    const message = {
      type: "LIST_PATH_RESULT",
      deviceId: deviceId,
      path: normalized
    };
    if (ctx.crypto && ctx.crypto.hasLocalKey && ctx.crypto.hasLocalKey()) {
      if (!ctx.crypto.available) {
        console.warn(i18n.crypto.localNotSupported);
        return;
      }
      try {
        const encoder = new TextEncoder();
        const payload = encoder.encode(JSON.stringify(items || []));
        const encrypted = await ctx.crypto.encryptBytes(deviceId, payload);
        message.data = ctx.bytesToBase64(encrypted);
        message.crypto = true;
      } catch (error) {
        console.warn(i18n.upload.encryptSnapshotFailed, error);
        return;
      }
    } else {
      message.manifest = items;
    }
    ctx.socket.send(JSON.stringify(message));
  }

  /**
   * 绑定上传按钮事件。
   * @type {Function}
   */
  ctx.bindUploadButtons = bindUploadButtons;
  /**
   * 绑定拖拽上传事件。
   * @type {Function}
   */
  ctx.bindDragAndDrop = bindDragAndDrop;
  /**
   * 处理目录列表请求。
   * @type {Function}
   */
  ctx.handleListPathRequest = handleListPathRequest;
  /**
   * 发送待上传队列。
   * @type {Function}
   */
  ctx.flushPendingUploads = flushPendingUploads;
  /**
   * 构建目录快照。
   * @type {Function}
   */
  ctx.buildDirectorySnapshot = buildDirectorySnapshot;
  /**
   * 判断本地条目是否存在。
   * @type {Function}
   */
  ctx.hasLocalEntry = hasLocalEntry;
  /**
   * 删除本地条目。
   * @type {Function}
   */
  ctx.removeLocalEntry = removeLocalEntry;
}
