
/**
 * 初始化 Snackbar 提示组件。
 * @param {Object} ctx UI 上下文与依赖集合
 * @returns {{showSnackbar: Function}} Snackbar API
 */
export function initSnackbar(ctx) {
  let snackbarTimer = null;
  let snackbarEl = null;

  
  /**
   * 创建或获取 Snackbar 元素。
   * @returns {HTMLElement} Snackbar 元素
   */
  function ensureSnackbar() {
    if (snackbarEl) return snackbarEl;
    snackbarEl = document.createElement("div");
    snackbarEl.className = "snackbar";
    snackbarEl.setAttribute("role", "status");
    snackbarEl.setAttribute("aria-live", "polite");
    const text = document.createElement("span");
    text.className = "snackbar__text";
    snackbarEl.appendChild(text);
    document.body.appendChild(snackbarEl);
    return snackbarEl;
  }

  
  /**
   * 显示 Snackbar 提示。
   * @param {string} message 文案
   * @param {number} [durationMs] 显示时长
   */
  function showSnackbar(message, durationMs) {
    if (!message) return;
    const el = ensureSnackbar();
    const text = el.querySelector(".snackbar__text");
    if (text) {
      text.textContent = message;
    }
    el.classList.add("snackbar--visible");
    if (snackbarTimer) {
      clearTimeout(snackbarTimer);
    }
    const duration = typeof durationMs === "number" && durationMs > 0 ? durationMs : 2400;
    snackbarTimer = setTimeout(function() {
      el.classList.remove("snackbar--visible");
    }, duration);
  }

  /**
   * 显示 Snackbar 提示。
   * @type {Function}
   */
  ctx.showSnackbar = showSnackbar;
  return { showSnackbar: showSnackbar };
}
