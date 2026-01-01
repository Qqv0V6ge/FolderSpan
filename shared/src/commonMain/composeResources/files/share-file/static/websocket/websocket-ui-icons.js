const SVG_NS = "http://www.w3.org/2000/svg";
const i18n = typeof globalThis !== "undefined" ? globalThis.I18N : null;
const DEVICE_ICON_PATH =
  "M400-560ZM160-160q-33 0-56.5-23.5T80-240v-480q0-33 23.5-56.5T160-800h640q33 0 56.5 23.5T880-720H160v480h80v80h-80Zm640-80v-320H640v320h160Zm-180 80q-25 0-42.5-17.5T560-220v-360q0-25 17.5-42.5T620-640h200q25 0 42.5 17.5T880-580v360q0 25-17.5 42.5T820-160H620Zm100-300q13 0 21.5-9t8.5-21q0-13-8.5-21.5T720-520q-12 0-21 8.5t-9 21.5q0 12 9 21t21 9ZM340-160l-20-70q-19-17-29.5-40T280-320q0-27 10.5-50t29.5-40l20-70h120l20 70q19 17 29.5 40t10.5 50q0 27-10.5 50T480-230l-20 70H340Zm60-100q26 0 43-17.5t17-42.5q0-25-18-42.5T400-380q-24 0-42 17t-18 43q0 26 17 43t43 17Zm320-140Z";
const SVG_ICONS = {
  folder: {
    viewBox: "0 -960 960 960",
    paths: [
      "M160-160q-33 0-56.5-23.5T80-240v-480q0-33 23.5-56.5T160-800h240l80 80h320q33 0 56.5 23.5T880-640v400q0 33-23.5 56.5T800-160H160Z"
    ]
  },
  file: {
    viewBox: "0 -960 960 960",
    paths: [
      "M320-240h320v-80H320v80Zm0-160h320v-80H320v80ZM240-80q-33 0-56.5-23.5T160-160v-640q0-33 23.5-56.5T240-880h320l240 240v480q0 33-23.5 56.5T720-80H240Zm280-520h200L520-800v200Z"
    ]
  },
  download: {
    viewBox: "0 -960 960 960",
    paths: [
      "M160-80v-80h640v80H160Zm320-160L200-600h160v-280h240v280h160L480-240Z"
    ]
  },
  home: {
    viewBox: "0 -960 960 960",
    paths: [
      "M160-120v-480l320-240 320 240v480H560v-280H400v280H160Z"
    ]
  },
  chevronRight: {
    viewBox: "0 -960 960 960",
    paths: [
      "M504-480 320-664l56-56 240 240-240 240-56-56 184-184Z"
    ]
  },
  moreVert: {
    viewBox: "0 -960 960 960",
    paths: [
      "M480-160q-33 0-56.5-23.5T400-240q0-33 23.5-56.5T480-320q33 0 56.5 23.5T560-240q0 33-23.5 56.5T480-160Zm0-240q-33 0-56.5-23.5T400-480q0-33 23.5-56.5T480-560q33 0 56.5 23.5T560-480q0 33-23.5 56.5T480-400Zm0-240q-33 0-56.5-23.5T400-720q0-33 23.5-56.5T480-800q33 0 56.5 23.5T560-720q0 33-23.5 56.5T480-640Z"
    ]
  },
  delete: {
    viewBox: "0 -960 960 960",
    paths: [
      "M280-120q-33 0-56.5-23.5T200-200v-520h-40v-80h200v-40h240v40h200v80h-40v520q0 33-23.5 56.5T680-120H280Zm400-600H280v520h400v-520ZM360-280h80v-360h-80v360Zm160 0h80v-360h-80v360ZM280-720v520-520Z"
    ]
  },
  info: {
    viewBox: "0 -960 960 960",
    paths: [
      "M440-280h80v-240h-80v240Zm40-320q17 0 28.5-11.5T520-640q0-17-11.5-28.5T480-680q-17 0-28.5 11.5T440-640q0 17 11.5 28.5T480-600Zm0 520q-83 0-156-31.5T197-197q-54-54-85.5-127T80-480q0-83 31.5-156T197-763q54-54 127-85.5T480-880q83 0 156 31.5T763-763q54 54 85.5 127T880-480q0 83-31.5 156T763-197q-54 54-127 85.5T480-80Z"
    ]
  }
};


/**
 * 获取设备图标标识（当前为占位实现）。
 * @returns {string} 图标标识
 */
export function getDeviceIcon() {
  return "";
}


/**
 * 创建默认设备 SVG 图标元素。
 * @returns {SVGSVGElement} SVG 元素
 */
export function createDeviceIcon() {
  const svg = document.createElementNS(SVG_NS, "svg");
  svg.setAttribute("viewBox", "0 -960 960 960");
  svg.setAttribute("xmlns", SVG_NS);
  svg.setAttribute("fill", "currentColor");
  svg.setAttribute("role", "img");
  svg.setAttribute("aria-hidden", "true");
  svg.setAttribute("focusable", "false");
  svg.setAttribute("width", "24px");
  svg.setAttribute("height", "24px");
  const path = document.createElementNS(SVG_NS, "path");
  path.setAttribute("d", DEVICE_ICON_PATH);
  svg.appendChild(path);
  return svg;
}


/**
 * 根据图标 key 创建 SVG 图标元素。
 * @param {string} iconKey 图标标识
 * @param {string} [extraClass] 额外样式类
 * @returns {SVGSVGElement|null} SVG 元素
 */
export function createSvgIcon(iconKey, extraClass) {
  const def = SVG_ICONS[iconKey];
  if (!def) return null;
  const svg = document.createElementNS(SVG_NS, "svg");
  const className = "icon" + (extraClass ? " " + extraClass : "");
  svg.setAttribute("class", className);
  svg.setAttribute("viewBox", def.viewBox);
  svg.setAttribute("xmlns", SVG_NS);
  svg.setAttribute("fill", "currentColor");
  svg.setAttribute("role", "img");
  svg.setAttribute("aria-hidden", "true");
  svg.setAttribute("focusable", "false");
  svg.setAttribute("width", "1em");
  svg.setAttribute("height", "1em");
  def.paths.forEach(function(pathData) {
    const path = document.createElementNS(SVG_NS, "path");
    path.setAttribute("d", pathData);
    svg.appendChild(path);
  });
  return svg;
}


/**
 * 格式化文件大小为人类可读文本。
 * @param {number} bytes 字节数
 * @returns {string} 格式化文本
 */
function formatFileSize(bytes) {
  if (typeof bytes !== "number" || !isFinite(bytes)) return "";
  if (bytes <= 0) return "0 B";
  const units = ["B", "KB", "MB", "GB", "TB"];
  let value = bytes;
  let unitIndex = 0;
  while (value >= 1024 && unitIndex < units.length - 1) {
    value /= 1024;
    unitIndex += 1;
  }
  const precision = value >= 100 || unitIndex === 0 ? 0 : (value >= 10 ? 1 : 2);
  return value.toFixed(precision) + " " + units[unitIndex];
}


/**
 * 解析数量值为非负整数。
 * @param {number|string|bigint} value 原始数量
 * @returns {number|null} 解析后的数量
 */
function parseCount(value) {
  if (typeof value === "number" && isFinite(value)) {
    return Math.max(0, Math.floor(value));
  }
  if (typeof value === "bigint") {
    return value >= 0n ? Number(value) : 0;
  }
  if (typeof value === "string") {
    const match = value.match(/-?\d+(\.\d+)?/);
    if (match) {
      const parsed = Number(match[0]);
      if (isFinite(parsed)) {
        return Math.max(0, Math.floor(parsed));
      }
    }
  }
  return null;
}


/**
 * 获取文件/目录的辅助信息展示文本。
 * @param {Object} file 文件或目录对象
 * @returns {string} 描述文本
 */
export function getFileMeta(file) {
  if (!file) return "";
  if (file.isDirectory) {
    const count = parseCount(
      file.size ?? file.count ?? file.childrenCount ?? file.itemsCount ?? file.description
    );
    const safeCount = count ?? 0;
    if (i18n && i18n.labels && typeof i18n.labels.itemCount === "function") {
      return i18n.labels.itemCount(safeCount);
    }
    return String(safeCount);
  }
  return formatFileSize(file.size);
}
