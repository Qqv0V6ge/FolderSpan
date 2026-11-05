# 平台能力执行位置清单

本清单按源代码中的 expect 声明逐项登记。调用链为共享业务 → browserMain actual → WebSocket 命令/事件与 HTTP 正文 → JVM 平台能力；Android/iOS/Desktop 继续使用各自原生 actual。编译和验收证据另见 [范围与限制](../../openspec/changes/achieve-headless-gui-feature-parity/design.md)。

## 声明清单

共 73 项 commonMain/Pro 公开及内部 expect 声明。

| 声明 | 执行位置与实现边界 |
| --- | --- |
| [`createSettings`](../../core/src/commonMain/kotlin/com/folderspan/Platform.kt) | 浏览器：RuntimeScopedSettings → SensitiveSettings → localStorage；JVM/Android/iOS 保留本机设置。 |
| [`PlatformType`](../../core/src/commonMain/kotlin/com/folderspan/Platform.kt) | 当前客户端平台信息；浏览器仍报告 Web。 |
| [`currentOsName`](../../core/src/commonMain/kotlin/com/folderspan/Platform.kt) | 当前客户端平台信息；浏览器仍报告 Web。 |
| [`currentDeviceName`](../../core/src/commonMain/kotlin/com/folderspan/Platform.kt) | 当前客户端平台信息；浏览器仍报告 Web。 |
| [`getSocketDevice`](../../core/src/commonMain/kotlin/com/folderspan/Platform.kt) | Web 组装设备业务对象：浏览器设备 ID/设置 + 登录缓存的宿主网卡、TLS 指纹；原生保留本机实现。 |
| [`ApplicationDataCleanup`](../../core/src/commonMain/kotlin/com/folderspan/cleanup/ApplicationDataCleanup.kt) | 浏览器仅清理当前目标命名空间的业务偏好；原生保留本机清理流程。 |
| [`Long.timestampToSyncDate`](../../core/src/commonMain/kotlin/com/folderspan/extensions/LongExtensions.kt) | 客户端本地格式化、路径运算、诊断或语言 API，无宿主 I/O。 |
| [`String.parsePath`](../../core/src/commonMain/kotlin/com/folderspan/extensions/StringExtensions.kt) | 客户端本地格式化、路径运算、诊断或语言 API，无宿主 I/O。 |
| [`Throwable.classNames`](../../core/src/commonMain/kotlin/com/folderspan/extensions/ThrowableExtensions.kt) | 客户端本地格式化、路径运算、诊断或语言 API，无宿主 I/O。 |
| [`encodeImageBytes`](../../core/src/commonMain/kotlin/com/folderspan/image/ImageEncoding.kt) | 客户端图像/主题能力；Web 没有系统动态配色时返回 null，使用共享主题。 |
| [`DefaultAppLanguagePlatform`](../../core/src/commonMain/kotlin/com/folderspan/localization/AppLanguage.kt) | 客户端本地格式化、路径运算、诊断或语言 API，无宿主 I/O。 |
| [`PlatformPermissionProvider`](../../core/src/commonMain/kotlin/com/folderspan/permission/PlatformPermissionProvider.kt) | 客户端权限：Web 使用 Notification 权限；宿主文件权限由 Runtime 文件操作检查。 |
| [`getNetworkInterfacesInfo`](../../core/src/commonMain/kotlin/com/folderspan/service/http/NetworkInterfaces.kt) | Web 读取登录缓存的 Runtime 网卡信息；原生读取本机网卡。 |
| [`FolderSpanArchivePlatformCompression`](../../core/src/commonMain/kotlin/com/folderspan/service/http/archive/ArchiveCompression.kt) | browserMain 分块 HTTP 压缩/解压 → JVM 现有 ZstdFlow；登录协商 codec，NONE 直接透传。 |
| [`createNoProxyHttpClient`](../../core/src/commonMain/kotlin/com/folderspan/service/http/client/HttpClientFactory.kt) | 浏览器共用 RuntimeHttpEngine → /platform/http；宿主复用已有无代理/TLS 固定指纹/发现客户端；流式请求与响应。 |
| [`createPinnedNoProxyHttpClient`](../../core/src/commonMain/kotlin/com/folderspan/service/http/client/HttpClientFactory.kt) | 浏览器共用 RuntimeHttpEngine → /platform/http；宿主复用已有无代理/TLS 固定指纹/发现客户端；流式请求与响应。 |
| [`createDiscoveryNoProxyHttpClient`](../../core/src/commonMain/kotlin/com/folderspan/service/http/client/HttpClientFactory.kt) | 浏览器共用 RuntimeHttpEngine → /platform/http；宿主复用已有无代理/TLS 固定指纹/发现客户端；流式请求与响应。 |
| [`DiscoveryFingerprintStore`](../../core/src/commonMain/kotlin/com/folderspan/service/http/client/LeafCertificateCapture.kt) | 客户端保存最近一次发现证书指纹；Web 的指纹由 Runtime 平台元数据返回。 |
| [`createPlatformClipboardDownloadStagingFactory`](../../core/src/commonMain/kotlin/com/folderspan/service/http/clipboard/ClipboardDownloadStaging.kt) | Web 使用登录会话专属宿主缓存目录分块暂存；结束/取消释放，租期兜底。 |
| [`clipboardUrlDownloadWorkerDispatcher`](../../core/src/commonMain/kotlin/com/folderspan/service/http/clipboard/ClipboardUrlDownloadDispatcher.kt) | 客户端协程 dispatcher。 |
| [`clipboardUrlDownloadPlatformCapabilities`](../../core/src/commonMain/kotlin/com/folderspan/service/http/clipboard/ClipboardUrlHttpClientFactory.kt) | Web 通过宿主 HTTP 引擎支持请求头控制，浏览器页面凭据不自动发送。 |
| [`createClipboardUrlPlatformHttpClient`](../../core/src/commonMain/kotlin/com/folderspan/service/http/clipboard/ClipboardUrlHttpClientFactory.kt) | 浏览器共用 RuntimeHttpEngine → /platform/http；宿主复用已有无代理/TLS 固定指纹/发现客户端；流式请求与响应。 |
| [`startFileShareService`](../../core/src/commonMain/kotlin/com/folderspan/service/http/server/FileShareService.kt) | 共享业务创建 DeviceListenerCallbacks、调度信标；runDeviceListener actual 仅负责宿主监听/通道。 |
| [`HttpShareFileServer`](../../core/src/commonMain/kotlin/com/folderspan/service/http/server/HttpShareFileServer.kt) | 浏览器保留业务 HTTP handler，PlatformHttpCallbacks 经 WebSocket 事件回调；Runtime 监听并代理业务回调；已授权宿主分享文件以范围描述直接响应，正文不经过浏览器。 |
| [`DeviceTlsIdentity`](../../core/src/commonMain/kotlin/com/folderspan/service/http/tls/DeviceTlsIdentity.kt) | 登录缓存公开身份；签名/验签 WebSocket → Runtime 现有 TLS 身份；私钥保留宿主。 |
| [`localFileMetadata`](../../core/src/commonMain/kotlin/com/folderspan/service/mcp/file/LocalFileEndpointGateway.kt) | 浏览器复用文件代理/目录批次；原生平台读取本机元数据/目录。 |
| [`openLocalFileDirectory`](../../core/src/commonMain/kotlin/com/folderspan/service/mcp/file/LocalFileEndpointGateway.kt) | 浏览器复用文件代理/目录批次；原生平台读取本机元数据/目录。 |
| [`McpHttpService`](../../core/src/commonMain/kotlin/com/folderspan/service/mcp/http/McpHttpService.kt) | 浏览器保留业务 HTTP handler，PlatformHttpCallbacks 经 WebSocket 事件回调；Runtime 仅监听、读写二进制请求/响应。 |
| [`NetworkClientFactory`](../../core/src/commonMain/kotlin/com/folderspan/service/network/NetworkClient.kt) | browserMain 网盘代理（WebSocket 命令、HTTP 正文） → /platform/networks → 现有 JVM FTP/FTPS、SFTP、SMB、WebDAV、S3 实现。SFTP 信任确认回调回 Web。 |
| [`HttpTransferRuntimeMemoryStatusProvider`](../../core/src/commonMain/kotlin/com/folderspan/service/operation/HttpTransferStatus.kt) | 当前业务执行平台内存能力；浏览器无可移植强制 GC/堆采样 API，分别不强制 GC、明确报告 unknown。 |
| [`DeviceLanBeaconUdp`](../../core/src/commonMain/kotlin/com/folderspan/service/session/DeviceLanBeaconUdp.kt) | WebSocket 广播/监听句柄 → JVM UDP；有界事件传递包，Web 校验信标和作业务判断。 |
| [`connectPinnedDeviceSessionChannel`](../../core/src/commonMain/kotlin/com/folderspan/service/session/DeviceSessionTlsConnect.kt) | suspend WebSocket → JVM 既有 TLS/ALPN 连接；会话所属通道及宿主帧传输；窗口、普通文件/FSAR 正文和设备间转发在 Runtime 执行，控制和审批留在 Web，固定指纹验证语义保留。 |
| [`connectUnpinnedDeviceSessionChannel`](../../core/src/commonMain/kotlin/com/folderspan/service/session/DeviceSessionTlsConnect.kt) | suspend WebSocket → JVM 既有 TLS/ALPN 连接；会话所属通道及宿主帧传输；窗口、普通文件/FSAR 正文和设备间转发在 Runtime 执行，控制和审批留在 Web，固定指纹验证语义保留。 |
| [`createWebRtcDeviceSessionServerLauncher`](../../core/src/commonMain/kotlin/com/folderspan/service/session/WebRtcDeviceSessionServerLauncher.kt) | 共享 serverRouteMain 实现，业务 Session/审批在客户端；WebRTC 通道仍使用浏览器。 |
| [`WebRtcPeerConnection`](../../core/src/commonMain/kotlin/com/folderspan/service/webrtc/models/WebRtcPeer.kt) | 客户端原生 WebRTC；浏览器 WebRTC API，不代理至 Runtime。 |
| [`WebUiBrowserHttp`](../../core/src/commonMain/kotlin/com/folderspan/service/webui/WebUiBrowserHttp.kt) | browserMain 共用 HTTP 传输及目标选择；底层 browserPlatformHttpClient 分别选用 JS/Wasm 浏览器引擎。原生不使用浏览器管理入口。 |
| [`createWebUiDocumentRoot`](../../core/src/commonMain/kotlin/com/folderspan/service/webui/WebUiDocumentRoot.kt) | Runtime 专用宿主服务：仅 JVM 创建管理监听/静态根/平台实现。浏览器不启动第二个 Runtime；非 JVM 明确 unsupported。 |
| [`WebUiHttpService`](../../core/src/commonMain/kotlin/com/folderspan/service/webui/WebUiHttpService.kt) | 仅 Headless Runtime 入口创建 JVM Web UI 管理监听（默认 12043）。Desktop 生命周期和各客户端共享 DI 不注册或启动该服务；Android/iOS/浏览器明确 unsupported，浏览器仅连接 Runtime。 |
| [`createWebUiPlatform`](../../core/src/commonMain/kotlin/com/folderspan/service/webui/WebUiPlatform.kt) | Runtime 专用宿主服务：仅 JVM 创建管理监听/静态根/平台实现。浏览器不启动第二个 Runtime；非 JVM 明确 unsupported。 |
| [`TaskRuntimeStoreLock`](../../core/src/commonMain/kotlin/com/folderspan/ui/state/main/TaskRuntimePersistenceStore.kt) | 客户端同步记录临界区；JS/Wasm 单线程同步操作不需要原生锁。 |
| [`SystemAppearance`](../../core/src/commonMain/kotlin/com/folderspan/ui/theme/Theme.kt) | 客户端图像/主题能力；Web 没有系统动态配色时返回 null，使用共享主题。 |
| [`dynamicColorScheme`](../../core/src/commonMain/kotlin/com/folderspan/ui/theme/Theme.kt) | 客户端图像/主题能力；Web 没有系统动态配色时返回 null，使用共享主题。 |
| [`aesEncryptBlock`](../../core/src/commonMain/kotlin/com/folderspan/utils/AesBlockCipher.kt) | 客户端平台密码算法/安全随机数实现；不将业务明文存储移入 Runtime。 |
| [`BookmarkManager`](../../core/src/commonMain/kotlin/com/folderspan/utils/BookmarkManager.kt) | 浏览器 ScopedBookmarkRepository/SQLDelight；JVM/Android/iOS 原有数据库，接口统一 suspend。 |
| [`FileUtils`](../../core/src/commonMain/kotlin/com/folderspan/utils/FileUtils.kt) | browserMain 文件代理 → /platform/files；宿主复用 LocalFileEndpointGateway、NativeFileUtils。私有业务记录按浏览器命名空间处理。openFile 在浏览器下载。 |
| [`LocaleStringComparator`](../../core/src/commonMain/kotlin/com/folderspan/utils/LocaleStringComparator.kt) | 客户端本地格式化、路径运算、诊断或语言 API，无宿主 I/O。 |
| [`LogCaptureStore`](../../core/src/commonMain/kotlin/com/folderspan/utils/LogCapture.kt) | 浏览器当前目标 localStorage 私有记录；原生 NativeFileUtils/NativePathUtils。配额失败向调用方传播。 |
| [`callerLocation`](../../core/src/commonMain/kotlin/com/folderspan/utils/LogKit.kt) | 客户端本地格式化、路径运算、诊断或语言 API，无宿主 I/O。 |
| [`PathUtils`](../../core/src/commonMain/kotlin/com/folderspan/utils/PathUtils.kt) | 宿主 I/O 为 suspend/Flow → /platform/files；纯路径和登录缓存 getter 保持同步。应用/主目录/缓存路径来自宿主登录元数据。 |
| [`getPlatformDirectories`](../../core/src/commonMain/kotlin/com/folderspan/utils/PlatformDirectories.kt) | 从宿主登录缓存组装，无同步 HTTP。 |
| [`PlatformMemoryManager`](../../core/src/commonMain/kotlin/com/folderspan/utils/PlatformMemoryManager.kt) | 当前业务执行平台内存能力；浏览器无可移植强制 GC/堆采样 API，分别不强制 GC、明确报告 unknown。 |
| [`PrivateFileStorage`](../../core/src/commonMain/kotlin/com/folderspan/utils/PrivateFileStorage.kt) | 浏览器当前目标 localStorage 私有记录；原生 NativeFileUtils/NativePathUtils。配额失败向调用方传播。 |
| [`secureRandomBytes`](../../core/src/commonMain/kotlin/com/folderspan/utils/SecureRandom.kt) | 客户端平台密码算法/安全随机数实现；不将业务明文存储移入 Runtime。 |
| [`platformSensitivePathRules`](../../core/src/commonMain/kotlin/com/folderspan/utils/SensitiveFileAccessPolicy.kt) | Web 登录时获取宿主规则及大小写语义；服务端每次重新检查，不信任客户端判断。 |
| [`securityBoundaryCaseInsensitive`](../../core/src/commonMain/kotlin/com/folderspan/utils/SensitiveFileAccessPolicy.kt) | Web 登录时获取宿主规则及大小写语义；服务端每次重新检查，不信任客户端判断。 |
| [`openUrl`](../../app/shared/src/commonMain/kotlin/com/folderspan/App.kt) | 浏览器 URL/系统分享/剪贴板/文件选择能力保留；被选文件按需分块送入会话暂存，再执行共享业务。 |
| [`readClipboardFileBatch`](../../app/shared/src/commonMain/kotlin/com/folderspan/clipboard/ClipboardFilePasteController.kt) | 浏览器 URL/系统分享/剪贴板/文件选择能力保留；被选文件按需分块送入会话暂存，再执行共享业务。 |
| [`PlatformClipboardFilePasteEffect`](../../app/shared/src/commonMain/kotlin/com/folderspan/clipboard/ClipboardFilePasteController.kt) | 浏览器 URL/系统分享/剪贴板/文件选择能力保留；被选文件按需分块送入会话暂存，再执行共享业务。 |
| [`readClipboardContent`](../../app/shared/src/commonMain/kotlin/com/folderspan/clipboard/ClipboardReader.kt) | 浏览器 URL/系统分享/剪贴板/文件选择能力保留；被选文件按需分块送入会话暂存，再执行共享业务。 |
| [`writeClipboardText`](../../app/shared/src/commonMain/kotlin/com/folderspan/clipboard/ClipboardWriter.kt) | 浏览器 URL/系统分享/剪贴板/文件选择能力保留；被选文件按需分块送入会话暂存，再执行共享业务。 |
| [`installPlatformCrashHandler`](../../app/shared/src/commonMain/kotlin/com/folderspan/crash/CrashHandler.kt) | 客户端错误、页面生命周期和通知 API；不请求 Runtime 退出。 |
| [`exitApp`](../../app/shared/src/commonMain/kotlin/com/folderspan/crash/CrashHandler.kt) | 客户端错误、页面生命周期和通知 API；不请求 Runtime 退出。 |
| [`DriverFactory`](../../app/shared/src/commonMain/kotlin/com/folderspan/service/DriverFactory.kt) | Web SQL.js worker + IndexedDB，按标准化 Runtime origin 存库；存储失败明确失败，无空数据库 fallback。原生驱动保留。 |
| [`shareSystemItems`](../../app/shared/src/commonMain/kotlin/com/folderspan/share/SystemShare.kt) | 浏览器 URL/系统分享/剪贴板/文件选择能力保留；被选文件按需分块送入会话暂存，再执行共享业务。 |
| [`browserAvatarSourcePicker`](../../app/shared/src/commonMain/kotlin/com/folderspan/ui/components/avatar/AvatarPicturePickerProvider.kt) | 浏览器 URL/系统分享/剪贴板/文件选择能力保留；被选文件按需分块送入会话暂存，再执行共享业务。 |
| [`McpServerLifecycleEffect`](../../app/shared/src/commonMain/kotlin/com/folderspan/ui/effects/McpServerLifecycleEffect.kt) | Web 登录后按浏览器设置管理 HTTP 代理监听器；原生保留本地生命周期。 |
| [`OnAppResumeEffect`](../../app/shared/src/commonMain/kotlin/com/folderspan/ui/effects/OnAppResumeEffect.kt) | 客户端错误、页面生命周期和通知 API；不请求 Runtime 退出。 |
| [`UserNotificationLifecycleEffect`](../../app/shared/src/commonMain/kotlin/com/folderspan/ui/effects/UserNotificationLifecycleEffect.kt) | 客户端错误、页面生命周期和通知 API；不请求 Runtime 退出。 |
| [`decodeFileThumbnail`](../../app/shared/src/commonMain/kotlin/com/folderspan/ui/thumbnail/FileThumbnailDecoder.kt) | 客户端解码：宿主文件内容由文件代理读取，浏览器/Skia 渲染缩略图。 |
| [`resolveProHttpCacheRootDirectory`](../../proMain/kotlin/com/folderspan/pro/core/network/cache/ProHttpCachePaths.kt) | Web 缓存在会话专属宿主缓存根下；JVM 创建根时限制为 owner-only，Web 无第二次 POSIX chmod。原生权限设置保留。 |
| [`restrictProHttpCachePermissions`](../../proMain/kotlin/com/folderspan/pro/core/network/cache/ProHttpCachePaths.kt) | Web 缓存在会话专属宿主缓存根下；JVM 创建根时限制为 owner-only，Web 无第二次 POSIX chmod。原生权限设置保留。 |
| [`rememberFeedbackAttachmentController`](../../proMain/kotlin/com/folderspan/pro/presentation/screen/feedback/FeedbackAttachmentController.kt) | 浏览器 URL/系统分享/剪贴板/文件选择能力保留；被选文件按需分块送入会话暂存，再执行共享业务。 |
| [`runtimeFeedbackPlatform`](../../proMain/kotlin/com/folderspan/pro/presentation/screen/feedback/FeedbackUiState.kt) | 报告当前客户端平台。 |

实现层额外声明：`hostFileMain/NativeFileUtils`、`NativePathUtils` 保留原生同步实现，public FileUtils/PathUtils 通过薄 suspend 委托调用；`serverRouteMain/runDeviceListener` 接收最小回调；`browserMain/browserPlatformHttpClient` 仅封装 JS/Wasm 浏览器引擎差异。它们不引入第二份业务状态。

## 文件操作映射

所有以下路径位于 `/api/web-ui/platform` 下。

| 共享操作 | 平台操作/执行位置（命令走 WebSocket，正文走 HTTP） |
| --- | --- |
| getFile、getFileInfo、localFileMetadata | GET files/info、files/details |
| createFile、createFolder、createDirectoryIfNotExists | POST files/create、files/mkdir、files/mkdirs |
| deleteFile、deleteDirectory、rename | DELETE files；DELETE files/tree（不跟随链接递归清理）；POST files/rename |
| readFile、readFileRange、readFileChunks、readFileRangeChunks、readFileLines | GET files/content，offset/length 二进制范围，块至多 1 MiB |
| writeBytes、writeByteRanges、writeByteStream | PUT files/content，offset/size 二进制块；共享调用方保留取消/进度 |
| appendToFile | HTTP POST files/append 二进制正文，宿主 NOFOLLOW append |
| getFileAndFolder、getFileAndFolderWithIssues、openLocalFileDirectory、traverse | POST/GET files/directories，128 项批次；Web 遍历且不跟随目录符号链接 |
| exists、isSymbolicLink、isPathWithinRoot、resolveCanonicalPath | GET files/exists、files/symlink、files/canonical；POST files/boundary |
| getRootPaths、totalSpace、freeSpace | GET files/roots、files/space |
| isDropDirectoryWritable | GET files/directory-writable，检查宿主目录及写权限，并拒绝符号链接路径 |
| openFile | 通过文件范围读取下载至浏览器，由浏览器处理打开/保存 |
| getAppPath、getHomePath、getCachePath、getPathSeparator | 宿主登录缓存，不执行同步网络 I/O |

## 资源与错误语义

- 每个登录会话最多 64 个资源；每个事件队列最多 32 项，回调编号仅接受一次回复。文件、设备、网盘、HTTP 与压缩正文不放入事件 JSON。
- 目录和传输句柄只能由创建会话访问。取消在 finally 释放；同步 close 契约用有限时异步释放；浏览器消失后管理连接关闭立即回收，半开连接按连续 60 秒无活跃回复、再加最多 5 秒扫描时间回收。
- 网盘传输使用独立连接归属，取消关闭相应原生 socket。现有网盘协议接口返回完整目录 List，管理响应按 128 项分批；超大远程目录仍受宿主内存约束。
- 写失败不自动重放。已确认写入的块可能保留；调用方收到错误，任务不会伪装成功。
- 浏览器私有记录受 localStorage/IndexedDB 配额约束；配额错误不降级。相同 Runtime 的多个标签页当前没有跨页业务数据库合并机制，避免同时编辑同一配置。
- 任务残留清理日志使用 PrivateFileStorage：浏览器记录保存在当前目标命名空间的本地存储中，原生记录保存在本机缓存中，不通过宿主通用文件接口读写。
- 宿主路径检查、敏感目录保护、NOFOLLOW 写入与原生权限仍在服务端执行；客户端登录缓存不是授权依据。

## 设备文件直接传输

Runtime 持有的设备连接使用 `/platform/devices/transport` 的帧控制和 `/platform/devices/transfers` 的直接流能力。浏览器继续执行 Connect 审批、角色/分享路径检查、共享任务编排、暂停与取消；Runtime 复用原生帧传输、窗口和文件读写，直接执行普通文件、FSAR 及设备间正文转发。客户端打开流先分配再开始，接收器和结果订阅必须在 OPEN 前安装。

进度为累计字节快照，不携带正文；通过 WebSocket 推送，常态报告不暂停宿主搬运；任务暂停状态独立发送，取消释放句柄。归档接收逐条目回调浏览器进行权限准备。所有句柄归当前登录会话所有，释放或租约到期关闭传输，未完成的新文件复用 Session 清理语义。浏览器本机文件、浏览器下载和浏览器 WebRTC 载体继续由浏览器处理。

设备反馈继续走相同认证控制帧链路。开帧的布尔响应保持兼容，新宿主附加 `X-FolderSpan-Device-Feedback-Timing: 1` 与 `X-FolderSpan-Host-Time` 响应头；帧事件附带宿主最初接收时间。浏览器按开帧往返时间保守换算，未知、未来或已过期的时间不成为实时样本。旧宿主没有时间头时不订阅反馈，普通文件传输仍可用。

直接流的正文隔离、审批、取消与编译证据见 [范围与限制](../../openspec/changes/host-device-file-streams/design.md)。

WebSocket 管理连接的认证、并发回调、取消与浏览器验收见 [范围与限制](../../openspec/changes/web-ui-websocket-transport/design.md)。

## 同步任务的修改时间与宿主身份

`FileUtils.setLastModified(permission, path, millis)` 在 JVM、Android 本机文件和 iOS 上设置最后修改时间，沿用文件访问权限和符号链接拒绝。Android 不通过特权后端设置修改时间。Web 使用已认证平台链路的 `POST /api/web-ui/platform/files/set-modified-time`，请求为 `{ "path": "…", "millis": 1700000000000 }`；宿主检查路径边界、敏感路径和符号链接，返回布尔值。旧 Runtime 的未知操作按可选能力失败处理，不导致复制失败，私有浏览器存储不支持该操作。

网络端由 `NetworkAccess.setModifiedTime` 委托协议实现：FTP 使用 UTC MFMT，SFTP 使用 setstat，JVM/Android SMB 只设置 LastWriteTime。WebDAV、S3、设备端及 iOS SMB 不支持。同步每次运行只读回校验目标端第一个成功设置的文件，时间偏差超过两秒时停止本次运行的时间设置并记录原因。

登录元数据 `WebUiHostInfo` 追加默认空值的 `deviceId` 和 `deviceName`，同步任务用它们表示宿主归属，保持既有协议版本。

`FileUtils.move(permission, from, to)` 是同端点、不覆盖目标的移动。JVM 和 Android 使用文件系统移动并拒绝符号链接路径；iOS 沿用安全作用域并拒绝链接和已有目标。Web 使用已认证的 `POST /api/web-ui/platform/files/move`，请求为 `{ "from": "…", "to": "…" }`，宿主复核敏感路径、路径边界和链接；不存在的父目录、已有目标或旧 Runtime 未识别该操作时明确失败，源内容保留，不退回覆盖复制。浏览器私有存储不提供该操作。网络盘通过同一宿主连接的 `/networks/move` 转发，保留拒绝覆盖语义。

`FileUtils.deleteEmptyDirectory(permission, path)` 只删除空目录：Unix、Android 和 iOS 使用 `rmdir`，Windows 使用 `RemoveDirectoryW`，拒绝文件、链接及文件系统根目录。目录在扫描后新增内容时操作失败并保留内容。Web 使用 `POST /api/web-ui/platform/files/delete-empty-directory`，请求为 `{ "path": "…" }`，沿用宿主路径检查；网络盘由 `/networks/delete-empty-directory` 转发。FTP、SFTP 和 SMB 使用非递归目录删除，S3 先检查目录再仅删除目录标记，不删除并发新增的子对象。不能保证该语义的协议、设备端及旧 Runtime 返回不支持，不能退回递归删除；浏览器私有存储也不支持该操作。

## 同步任务的网络与充电状态

共享 `SyncPlatformConditions` 状态流区分平台不支持和状态未知；Android/iOS 尚未取得明确状态时，不能满足 Wi-Fi 或充电条件。监听由所属作用域持有，关闭或取消后释放系统回调、通知观察器和浏览器事件。以下记录监听能力，事件触发与条件等待的运行接线仍见活跃变更验证记录。

| 平台 | 网络变化来源 | 运行条件 |
| --- | --- | --- |
| Android | 默认网络回调、网络能力与链接属性变化 | Wi-Fi 或有线可满足 Wi-Fi 条件，插电满足充电条件；移动网络不按是否计费判断 |
| iOS | Network 路径监听 | Wi-Fi 或有线、UIKit 充电或已充满状态；无法确定时保持未知 |
| Desktop | 复用每 10 秒的设备在线监控，比较启用接口的 IPv4/IPv6、接口名与前缀集合 | 不提供 Wi-Fi/充电条件，导入的条件在此不生效 |
| Web | 浏览器在线/离线事件，以及既有 Runtime 地址变化检测 | 不提供 Wi-Fi/充电条件，不能从在线状态推断联网类型 |

包含移动承载的混合 VPN 按移动网络处理。iOS 的多监听者共用电池监控开关，最后一个释放后恢复原状态。实现依据为 [Android 网络状态回调](https://developer.android.com/develop/connectivity/network-ops/reading-network-state)、[Apple 网络路径监听](https://developer.apple.com/documentation/network/nwpathmonitor/) 和 [UIKit 电池状态](https://developer.apple.com/documentation/uikit/uidevice/batterystate-swift.property)；浏览器互操作遵循 [Kotlin/Wasm JavaScript 互操作规则](https://kotlinlang.org/docs/wasm-js-interop.html)。
