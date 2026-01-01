import { createWebSocketContext } from "./websocket-context.js";
import { initCryptoModule } from "./websocket-crypto.js";
import { initUiModule } from "./websocket-ui.js";
import { initDownloadModule } from "./websocket-download.js";
import { initUploadModule } from "./websocket-upload.js";
import { initConnectionModule } from "./websocket-connection.js";

const ctx = createWebSocketContext();
initCryptoModule(ctx);
initUiModule(ctx);
initDownloadModule(ctx);
initUploadModule(ctx);
initConnectionModule(ctx);

ctx.bindUploadButtons();
ctx.bindDragAndDrop();
ctx.connectWs();
