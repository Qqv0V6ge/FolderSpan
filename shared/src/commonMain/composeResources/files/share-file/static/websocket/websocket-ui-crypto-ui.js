
/**
 * 初始化加密相关 UI 逻辑，并在 ctx 上暴露交互能力。
 * @param {Object} ctx 连接上下文与 UI 引用集合
 */
export function initCryptoUiModule(ctx) {
  const i18n = ctx.i18n || (typeof globalThis !== "undefined" ? globalThis.I18N : null);

  
  /**
   * 打开侧边栏并聚焦密钥输入框。
   */
  function openCryptoPanel() {
    const canOpenSidebar = typeof ctx.setSidebarOpen === "function";
    const isOpen = typeof ctx.isSidebarOpen === "function" ? ctx.isSidebarOpen() : false;
    if (ctx.sidebar && !isOpen) {
      if (canOpenSidebar) {
        ctx.setSidebarOpen(true);
      } else {
        ctx.sidebar.setAttribute("data-open", "true");
      }
    }
    if (ctx.cryptoKeyInput) {
      ctx.cryptoKeyInput.focus();
      ctx.cryptoKeyInput.select();
    }
  }

  
  /**
   * 设置加密状态提示与错误样式。
   * @param {string} message 提示文案
   * @param {boolean} isError 是否为错误态
   */
  function setCryptoStatus(message, isError) {
    if (!ctx.cryptoStatus) return;
    const isEnabled = !!(ctx.crypto && ctx.crypto.hasLocalKey && ctx.crypto.hasLocalKey());
    const defaultTitle = i18n.crypto.statusTitle(isEnabled);
    if (isError) {
      ctx.cryptoStatus.textContent = message || defaultTitle;
      ctx.cryptoStatus.classList.add("crypto-panel__status--error");
    } else {
      ctx.cryptoStatus.textContent = defaultTitle;
      ctx.cryptoStatus.classList.remove("crypto-panel__status--error");
    }
  }

  
  /**
   * 初始化侧边栏内的密钥面板交互。
   */
  function initCryptoPanel() {
    if (!ctx.crypto || !ctx.cryptoKeyInput || !ctx.cryptoSaveBtn) return;
    if (!ctx.crypto.available) {
      ctx.cryptoKeyInput.disabled = true;
      ctx.cryptoSaveBtn.disabled = true;
      setCryptoStatus(i18n.crypto.notSupported, true);
      return;
    }
    setCryptoStatus("", false);
    if (ctx.crypto.hasLocalKey()) {
      ctx.cryptoKeyInput.placeholder = i18n.crypto.keySaved;
    }
    ctx.cryptoSaveBtn.addEventListener("click", function() {
      const inputKey = (ctx.cryptoKeyInput.value || "").trim();
      if (inputKey) {
        ctx.crypto.setLocalKey(inputKey);
      } else {
        ctx.crypto.clearDeviceKey(ctx.selfDeviceId || "local");
      }
      setCryptoStatus("", false);
      ctx.cryptoKeyInput.value = "";
      ctx.cryptoKeyInput.placeholder = ctx.crypto.hasLocalKey()
        ? i18n.crypto.keySaved
        : i18n.crypto.keyPlaceholder;
      if (typeof ctx.sendCryptoStatus === "function") {
        ctx.sendCryptoStatus();
      }
    });
    ctx.cryptoKeyInput.addEventListener("keydown", function(event) {
      if (event.key !== "Enter") return;
      event.preventDefault();
      ctx.cryptoSaveBtn.click();
    });
  }

  
  /**
   * 初始化密钥输入弹窗逻辑。
   */
  function initCryptoPrompt() {
    if (!ctx.cryptoPromptOverlay || !ctx.cryptoPromptInput ||
      !ctx.cryptoPromptConfirm || !ctx.cryptoPromptCancel) {
      return;
    }
    let promptState = null;

    
    /**
     * 打开设备密钥输入弹窗。
     * @param {string} deviceId 设备 ID
     * @param {string} deviceName 设备名称
     * @param {string} hint 提示文案
     * @param {Function} onSuccess 成功回调
     * @returns {Promise<boolean>} 是否确认输入
     */
    function openPrompt(deviceId, deviceName, hint, onSuccess) {
      if (!deviceId) return Promise.resolve(false);
      if (promptState && typeof promptState.resolve === "function") {
        promptState.resolve(false);
      }
      return new Promise(function(resolve) {
        promptState = {
          deviceId: deviceId,
          resolve: resolve,
          onSuccess: typeof onSuccess === "function" ? onSuccess : null
        };
        if (ctx.cryptoPromptTitle) {
          ctx.cryptoPromptTitle.textContent = i18n.crypto.promptTitle(deviceName);
        }
        if (ctx.cryptoPromptHint) {
          ctx.cryptoPromptHint.textContent = hint || i18n.crypto.promptHint(deviceName);
        }
        ctx.cryptoPromptOverlay.classList.remove("hidden");
        ctx.cryptoPromptOverlay.setAttribute("aria-hidden", "false");
        ctx.cryptoPromptInput.focus();
      });
    }

    
    /**
     * 关闭弹窗并回传结果。
     * @param {boolean} allowed 是否通过
     */
    function closePrompt(allowed) {
      const current = promptState;
      promptState = null;
      if (ctx.cryptoPromptOverlay) {
        ctx.cryptoPromptOverlay.classList.add("hidden");
        ctx.cryptoPromptOverlay.setAttribute("aria-hidden", "true");
      }
      if (ctx.cryptoPromptInput) {
        ctx.cryptoPromptInput.value = "";
      }
      if (ctx.cryptoPromptHint) {
        ctx.cryptoPromptHint.textContent = i18n.crypto.promptDefaultHint;
      }
      if (current && typeof current.resolve === "function") {
        current.resolve(!!allowed);
      }
      if (allowed && current && typeof current.onSuccess === "function") {
        current.onSuccess();
      }
    }

    
    /**
     * 确认弹窗输入，保存待确认密钥。
     */
    function confirmPrompt() {
      if (!promptState || !ctx.crypto || !ctx.cryptoPromptInput) return;
      const key = (ctx.cryptoPromptInput.value || "").trim();
      if (!key) {
        if (ctx.cryptoPromptHint) {
          ctx.cryptoPromptHint.textContent = i18n.crypto.keyRequired;
        }
        return;
      }
      if (ctx.crypto.setPendingKey) {
        ctx.crypto.setPendingKey(promptState.deviceId, key);
      } else {
        ctx.crypto.setDeviceKey(promptState.deviceId, key);
      }
      closePrompt(true);
    }

    
    /**
     * 取消弹窗。
     */
    function cancelPrompt() {
      closePrompt(false);
    }

    ctx.cryptoPromptConfirm.addEventListener("click", confirmPrompt);
    ctx.cryptoPromptCancel.addEventListener("click", cancelPrompt);
    ctx.cryptoPromptOverlay.addEventListener("click", function(event) {
      if (event.target === ctx.cryptoPromptOverlay) {
        cancelPrompt();
      }
    });
    document.addEventListener("keydown", function(event) {
      if (event.key !== "Escape") return;
      if (ctx.cryptoPromptOverlay && !ctx.cryptoPromptOverlay.classList.contains("hidden")) {
        event.preventDefault();
        cancelPrompt();
      }
    });

    
    /**
     * 确保设备密钥可用，不足时弹窗引导输入。
     * @param {string} deviceId 设备 ID
     * @param {string} deviceName 设备名称
     * @param {string} hint 提示文案
     * @param {Function} onSuccess 成功回调
     * @returns {Promise<boolean>} 是否已满足条件
     */
    ctx.ensureCryptoKeyForDevice = function ensureCryptoKeyForDevice(deviceId, deviceName, hint, onSuccess) {
      if (!ctx.crypto || !deviceId) return Promise.resolve(true);
      const isEncrypted = !!(ctx.deviceCrypto && ctx.deviceCrypto.get(deviceId));
      if (!isEncrypted) return Promise.resolve(true);
      if (deviceId === ctx.selfDeviceId) {
        if (ctx.crypto.hasLocalKey()) return Promise.resolve(true);
        setCryptoStatus(i18n.crypto.setLocalKeyFirst, true);
        return Promise.resolve(false);
      }
      if (ctx.crypto.hasDeviceKey(deviceId)) return Promise.resolve(true);
      return openPrompt(deviceId, deviceName, hint, onSuccess);
    };

    
    /**
     * 直接打开密钥输入弹窗。
     * @param {string} deviceId 设备 ID
     * @param {string} deviceName 设备名称
     * @param {string} hint 提示文案
     * @param {Function} onSuccess 成功回调
     * @returns {Promise<boolean>} 是否确认输入
     */
    ctx.openCryptoPrompt = function openCryptoPrompt(deviceId, deviceName, hint, onSuccess) {
      return openPrompt(deviceId, deviceName, hint, onSuccess);
    };
  }

  
  /**
   * 初始化首次提示的加密引导弹层。
   */
  function initCryptoNotice() {
    if (!ctx.cryptoNoticeOverlay || !ctx.cryptoNoticeDismiss || !ctx.cryptoNoticeSetup) return;
    if (ctx.crypto && ctx.crypto.hasLocalKey && ctx.crypto.hasLocalKey()) return;
    let seen;
    try {
      seen = sessionStorage.getItem("filemanager.ws.crypto.notice") === "1";
    } catch (error) {
      seen = false;
    }
    if (seen) return;

    
    /**
     * 关闭引导提示并记录已读状态。
     */
    function closeNotice() {
      ctx.cryptoNoticeOverlay.classList.add("hidden");
      ctx.cryptoNoticeOverlay.setAttribute("aria-hidden", "true");
      try {
        sessionStorage.setItem("filemanager.ws.crypto.notice", "1");
      } catch (error) {
      }
    }

    ctx.cryptoNoticeDismiss.addEventListener("click", function() {
      closeNotice();
    });
    ctx.cryptoNoticeSetup.addEventListener("click", function() {
      closeNotice();
      openCryptoPanel();
    });

    ctx.cryptoNoticeOverlay.classList.remove("hidden");
    ctx.cryptoNoticeOverlay.setAttribute("aria-hidden", "false");
  }

  initCryptoPanel();
  initCryptoPrompt();
  initCryptoNotice();
}
