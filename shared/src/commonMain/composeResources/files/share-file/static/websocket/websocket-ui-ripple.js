import { clamp, getEventPoint } from "./websocket-ui-utils.js";

/**
 * 初始化涟漪动效事件监听。
 */
export function initRipple() {
  /**
   * 计算并写入涟漪动画需要的 CSS 变量。
   * @param {Event} event 指针/鼠标/触摸事件
   */
  function handleRippleStart(event) {
    const rippleEl = event.target.closest(".ripple");
    if (!rippleEl) return;

    const rect = rippleEl.getBoundingClientRect();
    const point = getEventPoint(event);
    const x = point ? clamp(point.x - rect.left, 0, rect.width) : rect.width / 2;
    const y = point ? clamp(point.y - rect.top, 0, rect.height) : rect.height / 2;
    const size = Math.max(rect.width, rect.height) * 2.8;

    rippleEl.style.setProperty("--ripple-x", x + "px");
    rippleEl.style.setProperty("--ripple-y", y + "px");
    rippleEl.style.setProperty("--ripple-size", size + "px");
  }

  if (window.PointerEvent) {
    document.addEventListener("pointerdown", handleRippleStart);
  } else {
    document.addEventListener("mousedown", handleRippleStart);
    document.addEventListener("touchstart", handleRippleStart, { passive: true });
  }
}
