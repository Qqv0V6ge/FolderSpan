const i18n = typeof globalThis !== "undefined" ? globalThis.I18N : null;


export function createWebSocketContext() {
  const ctx = {
    menuToggle: document.getElementById("menuToggle"),
    sidebar: document.getElementById("sidebar"),
    mainContent: document.getElementById("mainContent"),
    currentDeviceTitle: document.getElementById("currentDevice"),
    breadcrumbPath: document.getElementById("breadcrumbPath"),
    searchForm: document.getElementById("searchForm"),
    searchInput: document.getElementById("searchInput"),
    dropOverlay: document.getElementById("dropOverlay"),
    wsStatusOverlay: document.getElementById("wsStatusOverlay"),
    wsStatusTitle: document.getElementById("wsStatusTitle"),
    wsStatusHint: document.getElementById("wsStatusHint"),
    fabContainer: document.querySelector(".fab-container"),
    uploadFilesBtn: document.getElementById("btnUploadFiles"),
    uploadFolderBtn: document.getElementById("btnUploadFolder"),
    uploadFilesInput: document.getElementById("inputUploadFiles"),
    uploadFolderInput: document.getElementById("inputUploadFolder"),
    cryptoKeyInput: document.getElementById("cryptoKeyInput"),
    cryptoSaveBtn: document.getElementById("cryptoSaveBtn"),
    cryptoStatus: document.getElementById("cryptoStatus"),
    cryptoNoticeOverlay: document.getElementById("cryptoNoticeOverlay"),
    cryptoNoticeSetup: document.getElementById("cryptoNoticeSetup"),
    cryptoNoticeDismiss: document.getElementById("cryptoNoticeDismiss"),
    cryptoPromptOverlay: document.getElementById("cryptoPromptOverlay"),
    cryptoPromptTitle: document.getElementById("cryptoPromptTitle"),
    cryptoPromptHint: document.getElementById("cryptoPromptHint"),
    cryptoPromptInput: document.getElementById("cryptoPromptInput"),
    cryptoPromptConfirm: document.getElementById("cryptoPromptConfirm"),
    cryptoPromptCancel: document.getElementById("cryptoPromptCancel"),
    downloadTaskMeta: new Map(),
    localFiles: new Map(),
    localDirectoryIndex: new Map(),
    pendingSnapshotResolvers: new Map(),
    supportsNativeFileSave: typeof window.showSaveFilePicker === "function",
    downloadWorker: null,
    downloadWorkerUrl: null,
    folderZipWorker: null,
    folderZipWorkerUrl: null,
    folderDownloadTask: null,
    folderArchiveCache: new Map(),
    streamDownloadTasks: new Map(),
    streamSaverPromise: null,
    streamSaverSwReady: false,
    pendingUploadQueue: [],
    pendingUploadRefresh: null,
    selfDeviceId: document.body ? document.body.getAttribute("data-client-device-id") : null,
    selfDeviceName: document.body ? document.body.getAttribute("data-client-device-name") : null,
    hostDeviceId: null,
    localDeviceAuthorized: false,
    localDeviceName: null,
    autoSwitchLocalPending: true,
    DEFAULT_RANGE_CHUNK: 512 * 1024,
    socket: null,
    currentDeviceId: null,
    currentDeviceName: null,
    currentPath: "/",
    rawFiles: [],
    i18n: i18n,
    ROOT_LABEL: i18n && i18n.labels ? i18n.labels.root : "",
    deviceCrypto: new Map()
  };

  
  ctx.normalizePath = function normalizePath(path) {
    if (!path || path === "/") return "/";
    let normalized = path;
    if (!normalized.startsWith("/")) normalized = "/" + normalized;
    if (normalized.length > 1 && normalized.endsWith("/")) {
      normalized = normalized.slice(0, -1);
    }
    return normalized;
  };

  return ctx;
}
