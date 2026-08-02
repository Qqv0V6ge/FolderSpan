importScripts("/static/i18n.js");

const i18n = self.I18N;
const folderTasks = new Map();
const MAX_PENDING_ZIP_OUTPUT_BYTES = 8 * 1024 * 1024;
const MAX_PENDING_TASK_ACKS = 128;


/**
 * 准备 CommonJS 导出兼容层，方便 fflate 在 Worker 内加载。
 * @returns {{moduleRef: Object, exportsRef: Object}} 导出引用
 */
function prepareExportsShim() {
  let moduleRef = self.module;
  let exportsRef = self.exports;
  if (!moduleRef || typeof moduleRef !== "object") {
    moduleRef = { exports: {} };
  }
  if (!exportsRef || typeof exportsRef !== "object") {
    exportsRef = moduleRef.exports || {};
    moduleRef.exports = exportsRef;
  }
  self.module = moduleRef;
  self.exports = exportsRef;
  return { moduleRef: moduleRef, exportsRef: exportsRef };
}


/**
 * 尝试加载 fflate，并返回加载结果。
 * @returns {{ok: boolean, error: Error|null}} 加载结果
 */
function loadFflate() {
  const sources = ["fflate.min.js", "/static/workers/fflate.min.js"];
  let lastError = null;
  const shim = prepareExportsShim();
  for (let i = 0; i < sources.length; i += 1) {
    try {
      importScripts(sources[i]);
    } catch (error) {
      lastError = error;
    }
    if (!self.fflate && shim.moduleRef && shim.moduleRef.exports) {
      self.fflate = shim.moduleRef.exports;
    }
    if (self.fflate && self.fflate.Zip && self.fflate.ZipPassThrough) {
      return { ok: true, error: null };
    }
  }
  return { ok: false, error: lastError };
}

const loadResult = loadFflate();
const ZipClass = loadResult.ok ? self.fflate.Zip : null;
const ZipPassThroughClass = loadResult.ok ? self.fflate.ZipPassThrough : null;
const loadErrorMessage = loadResult.error && loadResult.error.message
  ? loadResult.error.message
  : null;


/**
 * 校验并规范化 ZIP 相对路径。
 * @param {string} path 原始路径
 * @param {boolean} allowEmpty 是否允许空路径
 * @returns {string} 规范化路径
 */
function normalizeRelative(path, allowEmpty) {
  const raw = String(path == null ? "" : path);
  if (new TextEncoder().encode(raw).byteLength > 4096) {
    throw new Error("ZIP entry path is too long");
  }
  for (let index = 0; index < raw.length; index += 1) {
    const code = raw.charCodeAt(index);
    if (code < 32 || code === 127) {
      throw new Error("ZIP entry path contains control characters");
    }
  }
  const value = raw.split("\\").join("/");
  if (!value) {
    if (allowEmpty === true) return "";
    throw new Error("ZIP entry path is empty");
  }
  if (value.startsWith("/") || /^[A-Za-z]:/.test(value)) {
    throw new Error("ZIP entry path must be relative");
  }
  const segments = value.split("/");
  if (segments.some((segment) => !segment || segment === "." || segment === "..")) {
    throw new Error("ZIP entry path contains traversal segments");
  }
  return segments.join("/");
}


/**
 * 构建 zip 条目的完整名称。
 * @param {Object} task 打包任务
 * @param {string} relativePath 相对路径
 * @param {boolean} isDirectory 是否为目录
 * @returns {string} 条目名称
 */
function buildEntryName(task, relativePath, isDirectory) {
  const rel = normalizeRelative(relativePath || "", isDirectory === true);
  let prefix = normalizeRelative(task.rootPrefix || "", true);
  if (prefix && !prefix.endsWith("/")) {
    prefix += "/";
  }
  if (isDirectory) {
    if (!rel) return prefix ? prefix : "";
    return prefix + (rel.endsWith("/") ? rel : rel + "/");
  }
  return prefix ? (rel ? prefix + rel : prefix.slice(0, -1)) : rel;
}


/**
 * Worker 消息入口，根据类型路由任务。
 * @param {MessageEvent} event 消息事件
 */
self.onmessage = function(event) {
  const data = event.data || {};
  if (!ZipClass || !ZipPassThroughClass) {
    if (data.key) {
      const message = i18n.worker.zipModuleUnavailable(loadErrorMessage);
      self.postMessage({ type: "FOLDER_ZIP_ERROR", key: data.key, message: message });
    }
    return;
  }
  switch (data.type) {
    case "INIT_FOLDER_TASK":
      initFolderTask(data);
      return;
    case "REGISTER_DIRECTORY":
      registerDirectoryEntry(data);
      return;
    case "BEGIN_FILE_ENTRY":
      beginFileEntry(data);
      return;
    case "FOLDER_FILE_CHUNK":
      handleFolderFileChunk(data);
      return;
    case "FOLDER_ZIP_CHUNK_ACK":
      acknowledgeZipChunk(data);
      return;
    case "FINALIZE_FOLDER_TASK":
      finalizeFolderTask(data.key);
      return;
    case "ABORT_FOLDER_TASK":
      abortFolderTask(data.key, data.message);
      return;
    default:
      return;
  }
};


/**
 * 初始化目录打包任务。
 * @param {Object} data 初始化参数
 */
function initFolderTask(data) {
  const key = data.key;
  if (!key) return;
  let rootPrefix;
  try {
    rootPrefix = normalizeRelative(data.rootPrefix || "", true);
  } catch (error) {
    self.postMessage({
      type: "FOLDER_ZIP_ERROR",
      key: key,
      message: error && error.message ? error.message : "Invalid ZIP entry path"
    });
    return;
  }
  const zip = new ZipClass(function(err, chunk, final) {
    const task = folderTasks.get(key);
    if (!task) return;
    if (err) {
      failFolderTask(key, err && err.message ? err.message : i18n.worker.zipFailed);
      return;
    }
    const output = chunk ? (chunk instanceof Uint8Array ? chunk : new Uint8Array(chunk)) : null;
    if (output && output.byteLength) {
      const buffer = output.buffer && typeof output.buffer.slice === "function"
        ? output.buffer.slice(output.byteOffset, output.byteOffset + output.byteLength)
        : new Uint8Array(output).buffer;
      enqueueZipOutput(task, buffer, final === true);
    } else if (final) {
      enqueueZipOutput(task, null, true);
    }
  });
  folderTasks.set(key, {
    key: key,
    zip: zip,
    entries: new Map(),
    rootPrefix: rootPrefix,
    pendingFinalize: false,
    outputQueue: [],
    outputInFlight: null,
    pendingOutputBytes: 0,
    nextOutputId: 1,
    pendingAckIds: []
  });
  if (!data.fileCount) {
    zip.end();
  }
}


/**
 * 注册目录条目到 zip 中。
 * @param {Object} data 目录信息
 */
function registerDirectoryEntry(data) {
  const task = folderTasks.get(data.key);
  if (!task) return;
  let entryName;
  try {
    entryName = buildEntryName(task, data.relativePath, true);
  } catch (error) {
    folderTasks.delete(data.key);
    self.postMessage({
      type: "FOLDER_ZIP_ERROR",
      key: data.key,
      message: error && error.message ? error.message : "Invalid ZIP entry path"
    });
    return;
  }
  if (!entryName) {
    queueTaskAck(task, data.messageId);
    return;
  }
  const entry = new ZipPassThroughClass(entryName.endsWith("/") ? entryName : entryName + "/");
  task.zip.add(entry);
  entry.push(new Uint8Array(), true);
  queueTaskAck(task, data.messageId);
}


/**
 * 开始写入文件条目。
 * @param {Object} data 文件信息
 */
function beginFileEntry(data) {
  const task = folderTasks.get(data.key);
  if (!task) return;
  let entryName;
  try {
    entryName = buildEntryName(task, data.relativePath, false);
  } catch (error) {
    folderTasks.delete(data.key);
    self.postMessage({
      type: "FOLDER_ZIP_ERROR",
      key: data.key,
      message: error && error.message ? error.message : "Invalid ZIP entry path"
    });
    return;
  }
  const entry = new ZipPassThroughClass(entryName);
  task.zip.add(entry);
  task.entries.set(data.filePath, entry);
  queueTaskAck(task, data.messageId);
}


/**
 * 写入文件分片数据。
 * @param {Object} data 分片信息
 */
function handleFolderFileChunk(data) {
  const task = folderTasks.get(data.key);
  if (!task) return;
  const entry = task.entries.get(data.filePath);
  if (!entry) return;
  const chunk = data.chunk ? new Uint8Array(data.chunk) : new Uint8Array();
  entry.push(chunk, data.isLast === true);
  if (data.isLast) {
    task.entries.delete(data.filePath);
    if (task.pendingFinalize && task.entries.size === 0) {
      task.zip.end();
    }
  }
  queueTaskAck(task, data.messageId);
}


/**
 * 结束目录打包任务。
 * @param {string} key 任务标识
 */
function finalizeFolderTask(key) {
  const task = folderTasks.get(key);
  if (!task) return;
  task.pendingFinalize = true;
  if (task.entries.size === 0) {
    task.zip.end();
  }
}


/**
 * 中止目录打包任务。
 * @param {string} key 任务标识
 * @param {string} message 取消原因
 */
function abortFolderTask(key, message) {
  if (!folderTasks.has(key)) return;
  folderTasks.delete(key);
  self.postMessage({ type: "FOLDER_ZIP_ERROR", key: key, message: message || i18n.common.canceled });
}


/**
 * 将 ZIP 输出加入有界队列。主线程每完成一次磁盘写入才会授予下一份输出额度。
 * @param {Object} task 打包任务
 * @param {ArrayBuffer|null} buffer ZIP 输出
 * @param {boolean} isLast 是否为最后一块
 */
function enqueueZipOutput(task, buffer, isLast) {
  const byteLength = buffer ? buffer.byteLength : 0;
  if (task.pendingOutputBytes + byteLength > MAX_PENDING_ZIP_OUTPUT_BYTES) {
    failFolderTask(task.key, "ZIP output exceeded the pending byte budget");
    return;
  }
  task.pendingOutputBytes += byteLength;
  task.outputQueue.push({
    outputId: task.nextOutputId++,
    buffer: buffer,
    byteLength: byteLength,
    isLast: isLast === true
  });
  drainZipOutput(task);
}


/**
 * 仅发送一个未确认的 ZIP 输出块，防止 Worker 到写盘之间无限堆积。
 * @param {Object} task 打包任务
 */
function drainZipOutput(task) {
  if (!folderTasks.has(task.key) || task.outputInFlight) return;
  const output = task.outputQueue.shift();
  if (!output) {
    flushTaskAcks(task);
    return;
  }
  if (!output.buffer && output.isLast) {
    task.pendingOutputBytes = Math.max(0, task.pendingOutputBytes - output.byteLength);
    folderTasks.delete(task.key);
    self.postMessage({ type: "FOLDER_ZIP_DONE", key: task.key });
    return;
  }
  task.outputInFlight = output;
  self.postMessage({
    type: "FOLDER_ZIP_CHUNK",
    key: task.key,
    outputId: output.outputId,
    chunk: output.buffer,
    isLast: output.isLast
  }, [output.buffer]);
}


/**
 * 确认主线程已经把一个 ZIP 输出块写入磁盘，并释放下一份输出额度。
 * @param {Object} data 确认消息
 */
function acknowledgeZipChunk(data) {
  const task = folderTasks.get(data.key);
  if (!task || !task.outputInFlight) return;
  const output = task.outputInFlight;
  if (data.outputId !== output.outputId) {
    failFolderTask(data.key, "Invalid ZIP output acknowledgement");
    return;
  }
  task.outputInFlight = null;
  task.pendingOutputBytes = Math.max(0, task.pendingOutputBytes - output.byteLength);
  if (output.isLast && task.outputQueue.length === 0) {
    folderTasks.delete(data.key);
    self.postMessage({ type: "FOLDER_ZIP_DONE", key: data.key });
    return;
  }
  drainZipOutput(task);
}


/**
 * 输入消息只有在其产生的 ZIP 输出全部写盘后才确认，从源头形成背压。
 * @param {Object} task 打包任务
 * @param {number} messageId 输入消息标识
 */
function queueTaskAck(task, messageId) {
  if (!Number.isSafeInteger(messageId) || messageId <= 0) {
    failFolderTask(task.key, "Invalid ZIP input message identifier");
    return;
  }
  if (task.pendingAckIds.length >= MAX_PENDING_TASK_ACKS) {
    failFolderTask(task.key, "Too many pending ZIP input acknowledgements");
    return;
  }
  task.pendingAckIds.push(messageId);
  flushTaskAcks(task);
}


/**
 * 仅在输出队列和写盘中的输出都为空时确认输入。
 * @param {Object} task 打包任务
 */
function flushTaskAcks(task) {
  if (task.outputInFlight || task.outputQueue.length > 0) return;
  while (task.pendingAckIds.length > 0) {
    self.postMessage({
      type: "FOLDER_INPUT_ACK",
      key: task.key,
      messageId: task.pendingAckIds.shift()
    });
  }
}


/**
 * 失败时统一销毁任务并通知主线程，使所有等待中的 Promise 都能结束。
 * @param {string} key 任务标识
 * @param {string} message 错误信息
 */
function failFolderTask(key, message) {
  if (!folderTasks.has(key)) return;
  folderTasks.delete(key);
  self.postMessage({
    type: "FOLDER_ZIP_ERROR",
    key: key,
    message: message || i18n.worker.zipFailed
  });
}
