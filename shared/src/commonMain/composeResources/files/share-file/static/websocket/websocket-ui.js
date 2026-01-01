import { initLayoutModule } from "./websocket-ui-layout.js";
import { initSnackbar } from "./websocket-ui-snackbar.js";
import { initRipple } from "./websocket-ui-ripple.js";
import { initFileListModule } from "./websocket-ui-file-list.js";
import { initCryptoUiModule } from "./websocket-ui-crypto-ui.js";
import { initDeviceListModule } from "./websocket-ui-device-list.js";

/**
 * 初始化 WebSocket 页面 UI 模块。
 * @param {Object} ctx UI 上下文与依赖集合
 */
export function initUiModule(ctx) {
  initLayoutModule(ctx);
  initSnackbar(ctx);
  initRipple();
  initFileListModule(ctx);
  initCryptoUiModule(ctx);
  initDeviceListModule(ctx);
}
