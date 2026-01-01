
/**
 * 初始化 WebSocket 连接相关能力，并把连接函数挂到 ctx 上。
 * @param {Object} ctx 连接上下文与回调集合
 */
export function initConnectionModule(ctx) {
  const i18n = ctx.i18n || (typeof globalThis !== "undefined" ? globalThis.I18N : null);
  let reconnectTimer = null;

  /**
   * 统一设置连接状态，兼容 ctx 未提供回调的情况。
   * @param {string} state 状态标识
   * @param {string} [message] 状态标题
   * @param {string} [hint] 状态提示
   */
  function setWsStatus(state, message, hint) {
    if (ctx.setWsStatus) {
      ctx.setWsStatus(state, message, hint);
    }
  }

  /**
   * 延迟重连，避免频繁重试。
   */
  function scheduleReconnect() {
    if (reconnectTimer) {
      clearTimeout(reconnectTimer);
      reconnectTimer = null;
    }
    reconnectTimer = setTimeout(function() {
      connectWs(true);
    }, 5000);
  }

  /**
   * 绑定离开页面前提示，降低传输中断风险。
   */
  function bindBeforeUnload() {
    window.addEventListener("beforeunload", function(event) {
      event.preventDefault();
      event.returnValue = i18n.ws.beforeUnload;
      return event.returnValue;
    });
  }

  /**
   * 根据设备列表更新本机设备授权状态与名称。
   * @param {Array<Object>} devices 设备列表
   */
  function updateLocalDeviceState(devices) {
    const localId = ctx.selfDeviceId;
    if (!localId) {
      ctx.localDeviceAuthorized = false;
      ctx.localDeviceName = null;
      ctx.autoSwitchLocalPending = false;
      return;
    }
    const localDevice = (devices || []).find(function(device) {
      return device && device.id === localId;
    });
    ctx.localDeviceAuthorized = !!(localDevice && (localDevice.isAuthorized || localDevice.isSelf));
    if (localDevice && localDevice.name) {
      ctx.localDeviceName = localDevice.name;
    }
  }

  /**
   * 自动切换到本机设备（在授权且待切换时）。
   */
  function autoSwitchToLocalDevice() {
    if (!ctx.autoSwitchLocalPending || !ctx.localDeviceAuthorized) {
      return;
    }
    const localId = ctx.selfDeviceId;
    if (!localId) {
      ctx.autoSwitchLocalPending = false;
      return;
    }
    if (ctx.currentDeviceId === localId) {
      ctx.autoSwitchLocalPending = false;
      return;
    }
    ctx.autoSwitchLocalPending = false;
    const name =
      ctx.localDeviceName ||
      ctx.selfDeviceName ||
      (ctx.getDeviceName ? ctx.getDeviceName(localId) : "");
    if (ctx.setActiveDevice) {
      ctx.setActiveDevice(localId, name, true);
    } else {
      ctx.currentDeviceId = localId;
    }
    if (ctx.showFileListLoading) {
      ctx.showFileListLoading();
    }
    if (ctx.socket && ctx.socket.readyState === WebSocket.OPEN) {
      ctx.socket.send(JSON.stringify({
        type: "SWITCH_DEVICE",
        deviceId: localId
      }));
    }
  }

  /**
   * 建立或重连 WebSocket。
   * @param {boolean} isReconnect 是否为重连
   */
  function connectWs(isReconnect) {
    if (reconnectTimer) {
      clearTimeout(reconnectTimer);
      reconnectTimer = null;
    }
    const scheme = window.location.protocol === "https:" ? "wss" : "ws";
    const url = scheme + "://" + window.location.host + "/ws";
    if (isReconnect) {
      setWsStatus("reconnecting", i18n.ws.status.reconnecting.title, i18n.ws.status.reconnecting.hint);
    } else {
      setWsStatus("connecting", i18n.ws.status.connecting.title, i18n.ws.status.connecting.hint);
    }
    ctx.socket = new WebSocket(url);

    /**
     * 连接建立后刷新状态并处理待发送任务。
     */
    ctx.socket.onopen = function() {
      console.log("WebSocket connected");
      setWsStatus("connected");
      if (ctx.sendCryptoStatus) {
        ctx.sendCryptoStatus();
      }
      if (ctx.flushPendingUploads) {
        ctx.flushPendingUploads();
      }
    };

    /**
     * 接收消息并分发处理。
     * @param {MessageEvent} event 消息事件
     */
    ctx.socket.onmessage = function(event) {
      console.log("Message received:", event.data);
      try {
        const data = JSON.parse(event.data);
        handleWebSocketMessage(data);
      } catch (error) {
        console.error("Failed to parse message:", error);
      }
    };

    /**
     * 连接错误处理。
     */
    ctx.socket.onerror = function() {
      console.error("WebSocket error");
      setWsStatus("disconnected", i18n.ws.status.error.title, i18n.ws.status.error.hint);
    };

    /**
     * 连接关闭处理并触发重连。
     */
    ctx.socket.onclose = function() {
      console.log("WebSocket closed");
      setWsStatus("disconnected", i18n.ws.status.closed.title, i18n.ws.status.closed.hint);
      if (ctx.rejectAllPendingSnapshots) {
        ctx.rejectAllPendingSnapshots(i18n.ws.status.closed.title);
      }
      if (ctx.abortActiveFolderDownload) {
        ctx.abortActiveFolderDownload(i18n.ws.status.closed.title);
      }
      if (ctx.cancelAllRangeDownloads) {
        ctx.cancelAllRangeDownloads(i18n.ws.status.closed.title);
      }
      scheduleReconnect();
    };
  }

  /**
   * 根据消息类型路由处理逻辑。
   * @param {Object} data 服务端消息
   */
  function handleWebSocketMessage(data) {
    const type = (data.type || "").toUpperCase();
    if (type === "DEVICES" && data.devices) {
      ctx.updateDeviceList(data.devices);
      const host = data.devices.find(function(d) { return d.isSelf; });
      if (host) {
        ctx.hostDeviceId = host.id;
      }
      updateLocalDeviceState(data.devices);
    }
    if (type === "SNAPSHOT") {
      Promise.resolve(handleSnapshot(data));
    }
    if (type === "FILE_RANGE" && ctx.enqueueFileRange) {
      ctx.enqueueFileRange(data);
    } else if (type === "FILE_RANGE" && ctx.handleFileRange) {
      ctx.handleFileRange(data);
    }
    if (type === "FILE_RANGE_REQUEST" && ctx.handleFileRangeRequest) {
      ctx.handleFileRangeRequest(data);
    }
    if (type === "LIST_PATH_REQUEST" && ctx.handleListPathRequest) {
      ctx.handleListPathRequest(data);
    }
    if (type === "ERROR") {
      console.warn("WebSocket error:", data.message || data);
    }
    if (type === "UPLOAD_ACK") {
      const ackDeviceId = data.deviceId || null;
      if (ackDeviceId && ackDeviceId !== ctx.currentDeviceId) {
        ctx.setActiveDevice(ackDeviceId, data.deviceName || ctx.getDeviceName(ackDeviceId), true);
      }
      const refreshDeviceId = ackDeviceId || ctx.currentDeviceId;
      if (ctx.socket && ctx.socket.readyState === WebSocket.OPEN && refreshDeviceId) {
        ctx.socket.send(JSON.stringify({
          type: "SWITCH_DEVICE",
          deviceId: refreshDeviceId
        }));
      }
    }
    if (type === "SELECTION" && data.selection) {
      console.log("Remote selection:", data.selection);
    }
  }

  /**
   * 处理目录快照，含加密数据解密。
   * @param {Object} data 快照消息
   * @returns {Promise<void>}
   */
  async function handleSnapshot(data) {
    console.log(i18n.logs.snapshotReceived, {
      deviceId: data.deviceId,
      deviceName: data.deviceName,
      fileCount: (data.files || []).length,
      files: data.files,
      currentPath: data.currentPath
    });
    const snapshotPath = ctx.normalizePath(data.currentPath || "/");
    let files = data.files || [];
    if (data.crypto && data.data) {
      if (!ctx.crypto || !ctx.crypto.available) {
        if (ctx.showFileListMessage) {
          ctx.showFileListMessage(i18n.crypto.deviceEncryptedUnsupported);
        }
        return;
      }
      try {
        const bytes = ctx.normalizeChunkData ? ctx.normalizeChunkData(data.data) : null;
        if (!bytes || bytes.length === 0) {
          throw new Error("empty payload");
        }
        const decrypted = await ctx.crypto.decryptBytes(data.deviceId, bytes);
        const text = new TextDecoder().decode(decrypted);
        const parsed = JSON.parse(text);
        files = Array.isArray(parsed) ? parsed : (parsed && Array.isArray(parsed.files) ? parsed.files : []);
      } catch (error) {
        console.warn(i18n.crypto.decryptSnapshotFailed, error);
        if (ctx.crypto && ctx.crypto.clearDeviceKey && data.deviceId &&
          data.deviceId !== ctx.selfDeviceId) {
          ctx.crypto.clearDeviceKey(data.deviceId);
        }
        if (ctx.showCryptoError) {
          ctx.showCryptoError(data.deviceId, data.deviceName, i18n.crypto.decryptFailedDetailed);
        } else if (ctx.showFileListMessage) {
          ctx.showFileListMessage(i18n.crypto.decryptFailedDetailed);
        }
        return;
      }
    }
    if (ctx.consumePendingSnapshot && ctx.consumePendingSnapshot(snapshotPath, files)) {
      return;
    }
    ctx.currentPath = snapshotPath;
    if (data.deviceId) {
      ctx.setActiveDevice(data.deviceId, data.deviceName, false);
    } else {
      ctx.updateBreadcrumb();
    }
    if (files && files.length > 0) {
      ctx.updateFileList(files);
    } else {
      ctx.updateFileList([]);
    }
    autoSwitchToLocalDevice();
  }

  bindBeforeUnload();
  ctx.connectWs = connectWs;
}
