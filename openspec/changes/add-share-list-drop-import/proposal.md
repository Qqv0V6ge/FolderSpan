## Why

`FileShareScreen` 目前只能通过 FAB 打开的 `FileShareSelectFilesDialog`、或从文件页/首页调用 `updateIncomingFiles` 来往分享列表里加内容。应用四个平台上都已经存在外部拖入管道（Android 的 `setOnDragListener`、桌面的 AWT `DropTarget`、Web 的 DOM `drop` 监听、iOS 的 SwiftUI `onDrop`），但它们全部只写入 `FileState`。结果是：用户停在分享页往窗口里拖文件，得到的是文件浏览器跳转路径或启动一个复制任务，被动地拽离了当前页面 —— 比没有反应更糟。

## What Changes

- 当 `FileShareScreen` 位于导航栈顶时，外部拖入的文件与文件夹进入**分享列表**，而不是文件浏览器。其他页面上的拖入行为完全保持现状。
- 拖入落地复用现有的 `FileShareState.updateIncomingFiles` 通道，因此沿用 `FileShareMergeDialog`：列表非空且内容不同时，询问用户「替换 / 追加 / 取消」。
- 四个平台各自把原生 payload 归一化为 `List<FileSimpleInfo>`：
  - 桌面：`java.io.File` → `FileProtocol.Local` 真实路径。
  - Android：`content://` URI → 经 `SharedUriFileRegistry` 登记为 `FileProtocol.Share`（`SYSTEM_SHARE_DESK_ID`），并延长 `DragAndDropPermissions` 持有期至分享列表不再引用这些 URI。
  - iOS：暂存文件 → `FileProtocol.Local`，并跳过现有的复制后暂存清理（分享列表持续引用该路径）。
  - Web（js / wasmJs）：浏览器 `File` → 写入 `WebInMemoryFileStore` 后以其路径入列。
- 不能被链接分享的条目（`filterShareableFiles` 判定 `menuPermission.share != true`）仍然进入分享列表，但由现有的授权同步逻辑过滤，行为与 FAB 选择路径一致。
- 拖入完成后不新增同步代码：`FileShareScreen` 现有的 `LaunchedEffect(currentShareFiles, …)` 已负责按 `easyFileShareAutoUpdateLinkShareFiles` / `easyFileShareAutoUpdateDeviceShareFiles` 同步给已授权设备，并在自动更新关闭时提示 snackbar。

## Capabilities

### New Capabilities
- `share-list-drop-import`: 分享页可见时，外部拖入的文件与文件夹进入分享列表的路由规则、平台 payload 归一化、合并语义与权限存活期要求。

### Modified Capabilities
（无。现有 spec 未描述任何外部拖入行为，链接分享同步与系统分享的既有要求不变。）

## Impact

- **共享 UI**：`app/shared/src/commonMain/.../ui/screen/file/share/FileShareScreen.kt`（注册/注销拖入接收方），新增一个 commonMain 的拖入路由入口（`expect`/`actual` 或状态持有对象）。
- **平台入口**：`app/androidApp/.../MainActivity.kt`、`app/shared/src/androidMain/.../ShareIntentHandler.android.kt`、`core/src/jvmMain/.../DesktopFileDropHandler.kt`、`app/shared/src/jsMain|wasmJsMain/.../ExternalFileDropEffect.*.kt`、`app/shared/src/iosMain/.../IosDropImportHandler.kt`。
- **核心状态**：`core/src/commonMain/.../FileShareState.kt`（复用 `updateIncomingFiles`，可能需要一个「分享列表仍引用哪些外部资源」的查询以支撑权限释放）；`core/src/androidMain/.../ShareHandler.kt`（拖入条目转 `FileSimpleInfo` 的复用）。
- **Web 存储**：`core/src/commonMain/.../WebInMemoryFileStore.kt` 复用现有 `putFile`/`overwriteDirectory`，不改接口。注意 JS/Wasm 上 `HttpShareFileServer` 是空实现，Web 端拖入只对系统分享与设备分享有意义。
- **本地化**：`core/src/commonMain/libres/strings/app_zhHans.xml` 与 `app_en.xml` 新增拖入提示/失败文案。
- **测试**：`app/shared/src/commonTest`、`core/src/commonTest` 覆盖 payload 归一化与合并判定。
