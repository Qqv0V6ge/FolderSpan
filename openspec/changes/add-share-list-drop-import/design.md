## Context

动机见 proposal.md - Why。约束来自现有代码的三个事实：

1. **四个平台的拖入入口都在 Compose 之外，且互不相同。** Android 是 `MainActivity` 上 `android.R.id.content` 的 `setOnDragListener`；桌面是 `main.kt` 里对 `ComposeWindow.contentPane` 安装的 AWT `DropTarget`；Web 是 `document` 上的 `dragover`/`drop` 监听；iOS 是 SwiftUI `ContentView.onDrop` 调用 `handleIosDroppedFile(NSURL)`。它们都无法直接观察 composition 状态。

2. **分享列表已有一条完整的外部导入通道。** `FileShareState.updateIncomingFiles(files)` 写入 `incomingFiles`，`FileShareScreen` 的 `LaunchedEffect(fileShareState.incomingFiles)` 消费它，并已实现「列表为空直接替换 / 集合相同静默替换 / 集合不同弹 `FileShareMergeDialog`」三分支，随后调用 `clearIncomingFiles()`。

3. **同步已经免费。** `FileShareScreen` 第 107–138 行的 `synchronizeCurrentShareFiles()` + `LaunchedEffect(currentShareFiles, autoUpdateLinkShareFiles, autoUpdateDeviceShareFiles)` 已覆盖「自动更新开启则同步给已授权设备、关闭则提示 snackbar」。本变更不需要新增任何同步逻辑。

另有两条平台事实决定了资源生命周期的处理方式：Android 的 `requestDragAndDropPermissions` 授权由 `ShareIntentHandler.heldDropPermissions` 持有并在 `onDestroy` 释放；iOS 的 `IosDropImportHandler` 当前在复制任务 `finally` 中调用 `cleanupStagedDropSource` 删除暂存文件。

## Goals / Non-Goals

**Goals:**
- 用一个 commonMain 的路由点决定拖入去向，让四个平台入口共享同一判定，而不是各写一份页面检测。
- 复用 `updateIncomingFiles` + `FileShareMergeDialog`，不新建第二套合并 UI。
- 让被分享列表引用的外部资源（Android content-URI 授权、iOS 暂存文件）在引用期内保持可读。

**Non-Goals:**
- 不引入 Compose 的 `dragAndDropTarget`。四个平台的原生监听器都在 Compose 上游，尤其 Android 的 view 级 `setOnDragListener` 会在 Compose 看到事件前吞掉它；改用 Compose API 需要先拆掉现有入口，收益不抵风险。
- 不做分享列表内的拖拽排序，也不做把分享列表条目拖出到外部应用。
- 不改变 Web 上链接分享不可用的事实（`HttpShareFileServer` 在 js/wasmJs 是空实现），Web 端拖入只服务于系统分享与设备分享。
- 不改变 `filterShareableFiles` 的可分享性判定规则。

## Decisions

### 决策 1：用 commonMain 注册表做路由，而非在各平台查询导航状态

新增 `core/src/commonMain/.../ShareListDropRegistry`（沿用 `WebRtcBrowserDownloadRegistry` 的 install/provider 形态）：分享页在 composition 期间注册一个接收器，注销于 `onDispose`。平台入口在处理拖入时先问一句「当前有接收器吗」，有则把归一化后的条目交给它并返回，无则走既有的 `FileState` 路径。

选它的理由：注册与页面生命周期天然同构（`DisposableEffect` 挂在 `FileShareScreen` 里），不需要平台代码理解 `AppRoute`；而 `MainState.currentRoute` 是 `get() = navigator?.currentRoute` 的非响应式属性，从平台线程读取它既不安全也不能表达「弹窗打开时」这类更细的可见性。

考虑过的替代：(a) 平台处理器读 `MainState.currentRoute` 判断栈顶是否 `FileShareScreen` —— 耦合导航类型进 AWT/View 层，且拿不到 composition 时序；(b) 在 `FileShareState` 上加 `isShareScreenVisible` 布尔 —— 与注册表等价但语义更弱，无法携带「接收器已被替换」的身份校验。注册表的 `unregister` 采用 `clearNavigator` 同样的身份比对，避免 Compose 重建时旧实例的延迟 dispose 误清新实例。

### 决策 2：拖入落地统一走 `updateIncomingFiles`

归一化后的 `List<FileSimpleInfo>` 交给 `fileShareState.updateIncomingFiles(files)`，由现有 `LaunchedEffect(incomingFiles)` 分支处理。用户选择「走 `FileShareMergeDialog` 询问替换/追加」，这正是该 `LaunchedEffect` 在集合不同时的既有行为。

代价与接受理由：`FileShareMergeDialog` 的 `onAppend` 目前不把新条目加入 `checkedFiles`（而 FAB 路径会自动勾选）。本变更保持这一差异不动 —— 拖入与「从文件页/首页分享过来」语义一致，都属于外部注入，勾选状态交给用户在底部弹窗里决定。

考虑过的替代：新增一条 `updateDroppedFiles` 通道以获得独立的勾选与合并策略 —— 会在同一个屏幕里制造第四种入库行为，收益不明。

### 决策 3：每平台一个 `expect`/`actual` 归一化器，输出 `List<FileSimpleInfo>`

平台差异集中在「原生 payload → `FileSimpleInfo`」这一步，各自复用已有代码：

| 平台 | 输入 | 复用 | 产出 protocol |
|---|---|---|---|
| 桌面 | `List<java.io.File>` | `FileUtils.getFile` + `withCopy` | `Local`，真实绝对路径 |
| Android | `content://` URI | `ShareHandler.collectDroppedEntries` + `SharedUriFileRegistry` | `Share` / `SYSTEM_SHARE_DESK_ID` |
| iOS | 暂存 `NSURL` | `FileUtils.getFile` | `Local`，暂存路径 |
| Web | 浏览器 `File` | `WebInMemoryFileStore.putFile`/`overwriteDirectory` | 存储内路径 |

Android 复用 `ShareHandler` 里已有的目录递归（`collectTreeUriEntries` / `collectDocumentTreeEntries` / `collectLocalDirectoryEntries`）与 `buildDroppedRegistryEntries`，因此文件夹层级与既有文件浏览器拖入完全一致；差别只在终点是 `updateIncomingFiles` 而不是 `fileState.updateDesk`。

### 决策 4：资源生命周期按「分享列表是否仍引用」判定

Android：`heldDropPermissions` 从「`onDestroy` 一次性释放」改为按拖入批次记账，在该批次的路径不再被 `fileShareState.files` 引用时释放；`onDestroy` 仍兜底全量释放。iOS：`handleIosDroppedFile` 走分享路径时跳过 `cleanupStagedDropSource`，改由条目移除时清理，退出时兜底。

之所以不简单沿用「一直持有到退出」：分享列表可被替换或逐项删除，长期持有会累积授权与暂存文件。之所以不沿用 iOS 现有的复制后立即清理：分享列表引用的是暂存路径本身，删掉它会让已授权设备读到空文件。

## Risks / Trade-offs

- **Android content-URI 能进列表但可能无法被 HTTP 服务器流式读出** → `FileProtocol.Share` + `SYSTEM_SHARE_DESK_ID` 解析为 `Local()`，能通过 `filterShareableFiles`；但 `FileUtils.android` 把 `content://` 视为只读，服务端实际读取路径尚未验证。实施时先用一个已授权设备实测 content-URI 条目的下载，若不通则在归一化阶段就排除并提示，而不是让用户拿到一个读不出内容的分享项。
- **注册表是全局单例，与多窗口/多 Activity 实例并存时可能被后者覆盖** → 注册与注销都做身份比对，覆盖时旧接收器静默失效而非误投递；桌面当前为单窗口，Android 为单 Activity。
- **拖入发生在底部弹窗打开时** → 弹窗与网格共处同一 composition，注册器在整个 `FileShareScreen` 生命周期有效，因此弹窗开合不影响拖入接收；合并弹窗与底部弹窗可能同时可见，需确认层级不互相遮挡。
- **Web 端拖入对链接分享无效** → js/wasmJs 上 `HttpShareFileServer` 是空实现。拖入仍对系统分享与设备分享有意义，但需避免暗示链接分享可用。
- **iOS 暂存文件占用缓存空间** → 引用期内不清理意味着大文件会长期驻留缓存。以「条目移除即清理 + 退出兜底」限制上界，不额外做配额控制。
- **iOS 的 `onDrop` 逐个 provider 回调，一次拖入多项会多次调用 `handleIosDroppedFile`** → 每次调用都会触发一次 `updateIncomingFiles`，进而可能连续弹出多个合并弹窗。需要在 iOS 侧按拖入批次聚合，或在归一化层做短窗口合批。

## Open Questions

- Android content-URI 条目经 HTTP 服务器下载是否可行（见上述风险第一条）。这不改变 spec 的可观察行为要求，也不改变本设计的路由结构，只决定归一化阶段是否需要一个排除分支，可在实施首个任务时实测确认。
