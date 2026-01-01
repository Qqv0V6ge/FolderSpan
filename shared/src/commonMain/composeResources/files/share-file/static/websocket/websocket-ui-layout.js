
/**
 * 初始化布局模块，控制侧边栏与连接状态提示。
 * @param {Object} ctx UI 上下文与依赖集合
 */
export function initLayoutModule(ctx) {
  const i18n = ctx.i18n || (typeof globalThis !== "undefined" ? globalThis.I18N : null);
  const wsStatusClasses = ["ws-status--connecting", "ws-status--reconnecting", "ws-status--disconnected"];
  const wsStatusCopy = {
    connecting: i18n.ws.status.connecting,
    reconnecting: i18n.ws.status.reconnecting,
    disconnected: i18n.ws.status.disconnected
  };

  /**
   * 打开或关闭侧边栏。
   * @param {boolean} isOpen 是否打开
   */
  function setSidebarOpen(isOpen) {
    if (!ctx.sidebar) return;
    if (isOpen) {
      ctx.sidebar.setAttribute("data-open", "true");
    } else {
      ctx.sidebar.removeAttribute("data-open");
    }
    if (ctx.menuToggle) {
      ctx.menuToggle.setAttribute("aria-expanded", isOpen ? "true" : "false");
      ctx.menuToggle.setAttribute("aria-label", isOpen ? i18n.ws.sidebar.close : i18n.ws.sidebar.open);
    }
  }

  /**
   * 判断侧边栏是否打开。
   * @returns {boolean} 是否打开
   */
  function isSidebarOpen() {
    return !!(ctx.sidebar && ctx.sidebar.getAttribute("data-open") === "true");
  }

  /**
   * 移动端点击内容区时关闭侧边栏。
   */
  function closeSidebarOnMobile() {
    if (window.innerWidth <= 960 && isSidebarOpen()) {
      setSidebarOpen(false);
    }
  }

  /**
   * 更新 WebSocket 状态提示。
   * @param {string} state 状态标识
   * @param {string} [title] 标题
   * @param {string} [hint] 提示文案
   */
  function setWsStatus(state, title, hint) {
    if (!ctx.wsStatusOverlay) return;
    const normalized = (state || "").toLowerCase();
    wsStatusClasses.forEach(function(cls) {
      ctx.wsStatusOverlay.classList.remove(cls);
    });
    if (!normalized || normalized === "connected") {
      ctx.wsStatusOverlay.classList.remove("ws-status--active");
      ctx.wsStatusOverlay.setAttribute("aria-hidden", "true");
      return;
    }
    const config = wsStatusCopy[normalized];
    if (!config) {
      ctx.wsStatusOverlay.classList.remove("ws-status--active");
      ctx.wsStatusOverlay.setAttribute("aria-hidden", "true");
      return;
    }
    ctx.wsStatusOverlay.classList.add("ws-status--active");
    ctx.wsStatusOverlay.classList.add("ws-status--" + normalized);
    ctx.wsStatusOverlay.setAttribute("aria-hidden", "false");
    if (ctx.wsStatusTitle) {
      ctx.wsStatusTitle.textContent = title || config.title;
    }
    if (ctx.wsStatusHint) {
      ctx.wsStatusHint.textContent = hint == null ? config.hint : hint;
    }
  }

  /**
   * 设置侧边栏开关状态。
   * @type {Function}
   */
  ctx.setSidebarOpen = setSidebarOpen;
  /**
   * 获取侧边栏开关状态。
   * @type {Function}
   */
  ctx.isSidebarOpen = isSidebarOpen;
  /**
   * 关闭移动端侧边栏。
   * @type {Function}
   */
  ctx.closeSidebarOnMobile = closeSidebarOnMobile;
  /**
   * 设置 WebSocket 状态提示。
   * @type {Function}
   */
  ctx.setWsStatus = setWsStatus;

  if (ctx.menuToggle) {
    ctx.menuToggle.addEventListener("click", function(event) {
      event.stopPropagation();
      setSidebarOpen(!isSidebarOpen());
    });
  }

  if (ctx.mainContent) {
    ctx.mainContent.addEventListener("click", closeSidebarOnMobile);
  }

  if (ctx.sidebar) {
    ctx.sidebar.addEventListener("click", function(event) {
      event.stopPropagation();
    });
  }

  window.addEventListener("resize", function() {
    if (window.innerWidth > 960) {
      setSidebarOpen(false);
    }
  });
}
