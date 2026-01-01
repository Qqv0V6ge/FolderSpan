import { createDeviceIcon, getDeviceIcon } from "./websocket-ui-icons.js";
import { clearChildren } from "./websocket-ui-utils.js";

/**
 * 初始化设备列表模块与相关交互。
 * @param {Object} ctx UI 上下文与依赖集合
 */
export function initDeviceListModule(ctx) {
  const i18n = ctx.i18n || (typeof globalThis !== "undefined" ? globalThis.I18N : null);

  
  /**
   * 根据当前设备切换上传按钮可见性。
   */
  function updateUploadVisibility() {
    if (!ctx.fabContainer) return;
    const isLocal = !!ctx.selfDeviceId && ctx.currentDeviceId === ctx.selfDeviceId;
    ctx.fabContainer.hidden = !isLocal;
    ctx.fabContainer.style.display = isLocal ? "" : "none";
  }

  
  /**
   * 设置当前激活设备，并更新 UI。
   * @param {string} deviceId 设备 ID
   * @param {string} deviceName 设备名称
   * @param {boolean} resetPath 是否重置路径
   */
  function setActiveDevice(deviceId, deviceName, resetPath) {
    if (!deviceId) return;
    ctx.currentDeviceId = deviceId;

    const deviceItems = document.querySelectorAll('[data-role="device-item"]');
    deviceItems.forEach(function(item) {
      if (item.getAttribute("data-device") === deviceId) {
        item.setAttribute("data-active", "true");
      } else {
        item.removeAttribute("data-active");
      }
    });

    if (resetPath) {
      ctx.currentPath = "/";
    }
    if (ctx.currentDeviceTitle) {
      const resolvedName = (deviceName || getDeviceName(deviceId) || ctx.currentDeviceName || "")
        .replace(i18n.device.pendingSuffix, "")
        .replace(i18n.device.rejectedSuffix, "");
      if (resolvedName) {
        ctx.currentDeviceName = resolvedName;
      }
      ctx.currentDeviceTitle.textContent = ctx.currentDeviceName || ctx.ROOT_LABEL;
    }
    updateUploadVisibility();
    if (ctx.updateBreadcrumb) {
      ctx.updateBreadcrumb();
    }
  }

  
  /**
   * 根据设备 ID 获取显示名称。
   * @param {string} deviceId 设备 ID
   * @returns {string} 设备名称
   */
  function getDeviceName(deviceId) {
    if (!deviceId) return "";
    const deviceItems = document.querySelectorAll('[data-role="device-item"]');
    for (let i = 0; i < deviceItems.length; i++) {
      const item = deviceItems[i];
      if (item.getAttribute("data-device") === deviceId) {
        const nameEl = item.querySelector('[data-part="device-name"]');
        return nameEl ? nameEl.textContent : "";
      }
    }
    return "";
  }

  
  /**
   * 绑定设备列表点击/键盘事件。
   */
  function bindDeviceListEvents() {
    const deviceItems = document.querySelectorAll('[data-role="device-item"]');
    
    /**
     * 切换到指定设备并通知服务端。
     * @param {string} deviceId 设备 ID
     * @param {string} deviceName 设备名称
     */
    function activateDevice(deviceId, deviceName) {
      setActiveDevice(deviceId, deviceName, true);
      if (ctx.showFileListLoading) {
        ctx.showFileListLoading();
      }
      if (ctx.closeSidebarOnMobile) {
        ctx.closeSidebarOnMobile();
      }
      if (ctx.socket && ctx.socket.readyState === WebSocket.OPEN) {
        ctx.socket.send(JSON.stringify({
          type: "SWITCH_DEVICE",
          deviceId: deviceId
        }));
      }
    }
    deviceItems.forEach(function(item) {
      item.addEventListener("click", function() {
        const type = item.getAttribute("data-type");
        if (type === "separator" || type === "empty") {
          return;
        }

        const nameEl = item.querySelector('[data-part="device-name"]');
        const deviceName = nameEl ? nameEl.textContent : "";
        const deviceId = item.getAttribute("data-device");
        const isEncrypted = item.getAttribute("data-encrypted") === "true";
        if (isEncrypted && typeof ctx.ensureCryptoKeyForDevice === "function") {
          Promise.resolve(ctx.ensureCryptoKeyForDevice())
            .then(function(allowed) {
              if (!allowed) return;
              activateDevice(deviceId, deviceName);
            });
          return;
        }
        activateDevice(deviceId, deviceName);
      });

      item.addEventListener("keydown", function(event) {
        if (event.key !== "Enter" && event.key !== " ") return;
        event.preventDefault();
        item.click();
      });
    });
  }

  
  /**
   * 渲染设备列表并绑定交互。
   * @param {Array<Object>} devices 设备列表
   */
  ctx.updateDeviceList = function updateDeviceList(devices) {
    const deviceListEl = document.getElementById("deviceList");
    if (!deviceListEl) return;

    clearChildren(deviceListEl);

    if (!devices || devices.length === 0) {
      const li = document.createElement("li");
      li.setAttribute("data-role", "device-item");
      li.setAttribute("data-type", "empty");
      li.className = "nav-drawer__empty";
      li.textContent = i18n.device.empty;
      deviceListEl.appendChild(li);
      updateUploadVisibility();
      return;
    }

    const localDeviceId = ctx.selfDeviceId || null;
    const authorizedDevices = devices.filter(function(d) { return d.isAuthorized && !d.isSelf; });
    const selfDevice = devices.find(function(d) { return d.isSelf; });
    const pendingDevices = devices.filter(function(d) { return d.isPending; });
    const rejectedDevices = devices.filter(function(d) { return d.isRejected; });

    
    /**
     * 判断设备是否启用加密。
     * @param {Object} device 设备信息
     * @returns {boolean} 是否加密
     */
    function isDeviceEncrypted(device) {
      if (!device || !device.id) return false;
      const localEncrypted = !!(ctx.crypto && ctx.crypto.hasLocalKey &&
        device.id === ctx.selfDeviceId && ctx.crypto.hasLocalKey());
      return !!device.isEncrypted || localEncrypted;
    }

    if (ctx.deviceCrypto) {
      ctx.deviceCrypto.clear();
      devices.forEach(function(device) {
        if (!device || !device.id) return;
        ctx.deviceCrypto.set(device.id, isDeviceEncrypted(device));
      });
    }

    
    /**
     * 追加分隔条。
     */
    function appendSeparator() {
      const separator = document.createElement("li");
      separator.setAttribute("data-role", "device-item");
      separator.setAttribute("data-type", "separator");
      separator.setAttribute("role", "separator");
      separator.className = "nav-drawer__divider";
      deviceListEl.appendChild(separator);
    }

    
    /**
     * 生成设备状态文本。
     * @param {Object} device 设备信息
     * @param {string} fallback 兜底状态文案
     * @returns {string} 状态文本
     */
    function resolveStatusText(device, fallback) {
      const parts = [];
      if (fallback) {
        parts.push(fallback);
      }
      if (localDeviceId && device.id === localDeviceId && fallback !== i18n.device.local) {
        parts.push(i18n.device.local);
      }
      if (isDeviceEncrypted(device)) {
        parts.push(i18n.device.encrypted);
      }
      return parts.join(" · ");
    }

    
    /**
     * 追加设备项到列表。
     * @param {Object} device 设备信息
     * @param {string} type 设备类型
     * @param {string} iconText 图标文本
     * @param {string} statusText 状态文案
     * @returns {HTMLElement} 设备项元素
     */
    function appendDeviceItem(device, type, iconText, statusText) {
      const li = document.createElement("li");
      li.setAttribute("data-role", "device-item");
      li.setAttribute("data-type", type);
      li.setAttribute("data-device", device.id);
      li.setAttribute("role", "button");
      li.setAttribute("tabindex", "0");
      if (isDeviceEncrypted(device)) {
        li.setAttribute("data-encrypted", "true");
      }
      li.className = "nav-drawer__item";

      const icon = document.createElement("span");
      icon.className = "nav-drawer__icon";
      icon.setAttribute("data-part", "device-icon");
      if (iconText) {
        icon.textContent = iconText;
      } else {
        const fallback = createDeviceIcon();
        if (fallback) {
          icon.appendChild(fallback);
        }
      }

      const text = document.createElement("span");
      text.className = "nav-drawer__text";

      const name = document.createElement("span");
      name.className = "nav-drawer__label";
      name.setAttribute("data-part", "device-name");
      name.textContent = device.name || "";

      text.appendChild(name);
      if (statusText) {
        const supporting = document.createElement("span");
        supporting.className = "nav-drawer__supporting";
        supporting.textContent = statusText;
        text.appendChild(supporting);
      }

      li.appendChild(icon);
      li.appendChild(text);
      deviceListEl.appendChild(li);
      return li;
    }

    if (selfDevice) {
      if (!ctx.currentDeviceId) {
        ctx.currentDeviceId = selfDevice.id;
      }
      const hostStatus = localDeviceId && selfDevice.id === localDeviceId ? i18n.device.local : i18n.device.server;
      const li = appendDeviceItem(selfDevice, "self", getDeviceIcon(selfDevice.type), resolveStatusText(selfDevice, hostStatus));
      if (ctx.currentDeviceId === selfDevice.id) {
        li.setAttribute("data-active", "true");
        ctx.currentDeviceName = selfDevice.name;
      }

      if (ctx.currentDeviceTitle) {
        ctx.currentDeviceTitle.textContent = selfDevice.name;
      }
    }

    if (authorizedDevices.length > 0 && selfDevice) {
      appendSeparator();
    }

    authorizedDevices.forEach(function(device) {
      const li = appendDeviceItem(device, "authorized", getDeviceIcon(device.type), resolveStatusText(device, ""));

      if (ctx.currentDeviceId === device.id) {
        ctx.currentDeviceName = device.name;
        li.setAttribute("data-active", "true");
      }
    });

    if ((pendingDevices.length > 0 || rejectedDevices.length > 0) && authorizedDevices.length > 0) {
      appendSeparator();
    }

    pendingDevices.forEach(function(device) {
      appendDeviceItem(device, "pending", getDeviceIcon(device.type), resolveStatusText(device, i18n.device.pending));
    });

    rejectedDevices.forEach(function(device) {
      appendDeviceItem(device, "rejected", getDeviceIcon(device.type), resolveStatusText(device, i18n.device.rejected));
    });

    if (ctx.currentDeviceId) {
      setActiveDevice(ctx.currentDeviceId);
    }
    updateUploadVisibility();

    bindDeviceListEvents();
  };

  /**
   * 设置当前激活设备。
   * @type {Function}
   */
  ctx.setActiveDevice = setActiveDevice;
  /**
   * 获取设备名称。
   * @type {Function}
   */
  ctx.getDeviceName = getDeviceName;
}
