## 1. 前置验证：Android content-URI 可分享性

- [ ] 1.1 手工验证：把一个 `content://` 条目（`FileProtocol.Share` + `SYSTEM_SHARE_DESK_ID`）放入 `fileShareState.files`，用一台已授权设备通过链接分享下载，确认服务端能否读出内容
- [ ] 1.2 记录结论到 design.md 的 Open Questions（改为已解决），若不可行则在该处写明归一化阶段需排除 content-URI 条目并向用户提示

## 2. 共享路由层

- [x] 2.1 在 `core/src/commonMain/kotlin/com/folderspan/ui/state/file/` 下新增 `ShareListDropRegistry`，提供 `register(receiver)` / `unregister(receiver)`（带身份比对，参照 `MainState.clearNavigator`）与 `deliver(files): Boolean`
- [x] 2.2 为 `ShareListDropRegistry` 写 commonTest：无接收器时 `deliver` 返回 false；注册后返回 true 并透传条目；`unregister` 传入非当前接收器时不清除当前接收器
- [x] 2.3 在 `FileShareScreen` 中用 `DisposableEffect` 注册接收器，接收器实现为调用 `fileShareState.updateIncomingFiles(files)`；确认底部弹窗开合期间注册保持有效
- [x] 2.4 确认拖入落地后不需要新增同步代码：现有 `LaunchedEffect(currentShareFiles, autoUpdateLinkShareFiles, autoUpdateDeviceShareFiles)` 覆盖自动更新与 snackbar 提示

## 3. 桌面平台

- [x] 3.1 在 `core/src/jvmMain/.../DesktopFileDropHandler.kt` 的 `drop` 分支开头先尝试 `ShareListDropRegistry.deliver(...)`，命中则 `dropComplete(true)` 返回，不进入 `deskType` 分支
- [x] 3.2 把 `List<java.io.File>` 归一化为 `List<FileSimpleInfo>`：复用 `FileUtils.getFile` + `withCopy(FileProtocol.Local, "")`，按路径去重，目录条目保留 `isDirectory = true`
- [ ] 3.3 手工验证：分享页可见时拖入文件与文件夹进入分享列表且不切换路径；离开分享页后拖入恢复既有的 `updatePath` / `requestDeviceDropUpload` / `startDropUpload` 行为

## 4. Android 平台

- [x] 4.1 在 `ShareIntentHandler.handleDragEvent` 的 `ACTION_DROP` 分支中，先判断 `ShareListDropRegistry` 是否有接收器；有则走分享路径，否则调用现有 `ShareHandler.handleDroppedFiles`
- [x] 4.2 在 `ShareHandler` 中新增分享路径入口：复用 `collectDroppedEntries` 与 `buildDroppedRegistryEntries` 登记到 `SharedUriFileRegistry`，把顶层条目归一化为 `FileProtocol.Share` + `SYSTEM_SHARE_DESK_ID` 的 `FileSimpleInfo` 并 `deliver`
- [ ] 4.3 按任务 1.2 的结论处理 content-URI：可行则原样入列；不可行则排除并用新增文案提示
- [x] 4.4 把 `heldDropPermissions` 改为按拖入批次记账，在该批次路径不再被 `fileShareState.files` 引用时释放；保留 `onDestroy` 全量释放兜底
- [ ] 4.5 手工验证：从文件管理器拖入文件与文件夹进入分享列表；拖入手势结束后已授权设备仍能读取；移除条目后授权被释放

## 5. iOS 平台

- [x] 5.1 在 `IosDropImportHandler.handleIosDroppedFile` 开头判断 `ShareListDropRegistry`，命中则走分享路径而不创建复制任务
- [x] 5.2 分享路径下把暂存 `NSURL` 归一化为 `FileProtocol.Local` 的 `FileSimpleInfo`（复用 `FileUtils.getFile` + `withCopy`），并跳过 `cleanupStagedDropSource`
- [x] 5.3 按拖入批次聚合多个 provider 回调（`onDrop` 会对每个 provider 分别调用），避免一次多选拖入触发多次 `updateIncomingFiles` 与多个合并弹窗
- [x] 5.4 在条目从分享列表移除或列表被替换时清理对应暂存文件，并保留应用退出时的兜底清理
- [ ] 5.5 手工验证：从「文件」App 拖入多个文件只弹一次合并弹窗；条目在列表期间可被设备读取；移除后暂存文件被删除

## 6. Web 平台（js + wasmJs）

- [x] 6.1 在 `ExternalFileDropEffect.js.kt` 与 `.wasmJs.kt` 的 `dropListener` 中判断 `ShareListDropRegistry`，命中则走分享路径而不调用 `fileState.updateFileAndFolder()`
- [x] 6.2 分享路径下复用 `WebInMemoryFileStore.putFile` / `overwriteDirectory` 写入内容，再把顶层条目归一化为 `FileSimpleInfo` 并 `deliver`
- [x] 6.3 两个 source set 的实现保持一致（两文件目前为平行实现，改动需同步）
- [ ] 6.4 手工验证：分享页可见时拖入进入分享列表；系统分享与设备分享可用；确认链接分享在 Web 上仍不可用且 UI 未暗示可用

## 7. 文案与测试

- [x] 7.1 在 `core/src/commonMain/libres/strings/app_zhHans.xml` 与 `app_en.xml` 新增拖入相关文案（未检测到可导入内容、content-URI 不可分享等），两个文件 key 保持一致
- [x] 7.2 为跨平台可测的归一化逻辑（去重、目录层级、空载荷）补 commonTest
- [x] 7.3 运行 `./gradlew :core:jvmTest :app:shared:jvmTest`
- [x] 7.4 运行 `./gradlew :app:androidApp:assembleDebug` 与 `./gradlew :app:desktopApp:run` 确认编译与桌面运行
- [ ] 7.5 运行 `./gradlew :app:webApp:wasmJsBrowserDevelopmentRun` 与 `:app:webApp:jsBrowserDevelopmentRun` 确认两个 Web target 编译
- [ ] 7.6 iOS 通过 Xcode 打开 `app/iosApp/` 编译并验证拖入
