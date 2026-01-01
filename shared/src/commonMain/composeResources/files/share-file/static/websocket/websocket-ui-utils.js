
/**
 * 清空元素的所有子节点。
 * @param {HTMLElement} element 目标元素
 */
export function clearChildren(element) {
  if (!element) return;
  while (element.firstChild) {
    element.removeChild(element.firstChild);
  }
}


/**
 * 将数值限制在指定区间内。
 * @param {number} value 输入值
 * @param {number} min 最小值
 * @param {number} max 最大值
 * @returns {number} 结果值
 */
export function clamp(value, min, max) {
  return Math.min(Math.max(value, min), max);
}


/**
 * 从事件中提取触点坐标。
 * @param {Event} event 事件对象
 * @returns {{x: number, y: number}|null} 坐标信息
 */
export function getEventPoint(event) {
  if (event.touches && event.touches.length > 0) {
    return { x: event.touches[0].clientX, y: event.touches[0].clientY };
  }
  if (event.changedTouches && event.changedTouches.length > 0) {
    return { x: event.changedTouches[0].clientX, y: event.changedTouches[0].clientY };
  }
  if (typeof event.clientX === "number" && typeof event.clientY === "number") {
    return { x: event.clientX, y: event.clientY };
  }
  return null;
}
