# Design

## Context

[提案](proposal.md)要求在同一次交付中接入 Nucleus，保持普通文件打开和链接分享预览不变。现有 `PluginHostApi` 没有媒体方法；文件选择已有容器登记和撤权处理，但 `PluginRepository.noteUserInteraction` 只按插件记录时间，`sendUserEvent` 还接受通知点击，不能直接把这两点当作视频预览的窗口级交互凭据。浏览器目前将常规 `files`/`filePicker` 报为不支持，虚拟本地文件的对象身份和范围读取已存在于 `WebInMemoryFileStore`。

客户端 Compose 1.12.1 也是插件 Canvas 的兼容基线。`plugin/sdk/scripts/host-runtime.mjs` 的 `1.12.1-r1` 不只出现在清单，还参与可信 `host:/` 地址。`plugin/graphics/worker-test/runtime-compat.gradle.kts` 也固定了 Web JS/Wasm 库和源码。桌面 `main.kt` 与 `DesktopPluginWindowsHost.kt` 使用 Compose AWT 窗口 v2，另有托盘、关闭、焦点和 DPI 回调。Nucleus 3.0.x 的 `VideoPlayerSurface` 需要 Compose 1.13 和 Tao 窗口宿主，不能在原 AWT 宿主中只换一个播放器组件。依据见 [Nucleus 视频接口](https://nucleusframework.dev/en/docs/media/video/)、[版本基线](https://nucleusframework.dev/en/docs/start/install/#compatibility)和 [Tao 迁移说明](https://nucleusframework.dev/en/docs/concepts/backends/)。

## Goals / Non-Goals

- 插件只依赖同一个 `FileRef` 预览入口，文件授权与播放实现由宿主管理；同一客户端在主窗口和独立插件容器内遵守相同的错误与关闭语义。
- 媒体访问可定位、可撤销，无需全量复制到插件或写入持久缓存。保持原有文件系统、链接分享、已签名材料和非插件版边界。
- 不把播放器加入 Widget DSL，不另造远端文件读取协议。不把全部桌面打包工具换成 Nucleus，也不引入 GraalVM；保留 JVM 和现有发行包形式、身份与安装体验，由必要的配置变化适配 Tao 和原生库加载。
- Android 与 iOS 以模拟器中实际运行的客户端验收，不要求物理设备。桌面按架构用可运行应用镜像或便携归档实播，不单独验证安装器、安装流程或安装包签名。

## Decisions

### 1. 公开一个动作，播放器在调用容器内

从 `@folderspan/sdk` 的 `ui` 导出异步 `openVideoPreview(ref: FileRef)`，经可信 `folderspan` 桥分派至 `PluginHostApi`，正式和开发环境都注入同一类宿主预览入口。宿主负责可见、可聚焦的预览界面与播放、暂停、定位、关闭控制；打开时先暂停，Web 播放可以由界面内的真实点击触发，不依赖异步 JS 桥是否保留浏览器自动播放授权。

复用 `PluginUiHosts` 等容器登记与独立容器生命周期，但不用文件选择器的「首选前台窗口」回退来打开预览。在可信 `uiEvent` 或 `fileAction` 投递处携带仅在宿主侧可见的插件实例代次、发起容器和一次性交互上下文。请求从同一受信事件链消费它，不能由 JS 参数指定容器，也不把通知、计时器、热重载回放或旧窗口的点击时间转换成播放授权。Web 文件选择与打开可由两次明确操作完成，不复用已经被选择或目录申请消耗的交互。

请求状态为 `待挂载 -> 已打开 -> 已撤销/关闭`。在挂载前复查发起容器、当前插件与授权，打开后只向插件解析 `void`；加载和解码错误留在界面。待挂载阶段关闭容器或撤销该次调用用 `cancelled`，错误引用、权限不足、文件缺失、没有受信宿主或会话内已占用分别使用现有 `invalid_argument`、`permission_denied`、`not_found`、`unsupported`、`resource_exhausted`。身份/目录授权订阅、播放实例和媒体源统一随容器关闭，旧代次回调只释放、不复活。相较内嵌 Widget 或系统外部打开，这个接口不让插件拥有渲染面、播放器句柄或外部 URL。

### 2. 统一的是受限媒体来源，不是文件访问方式

在读出元数据、启动播放器及提供后续读取前都校验 `files.read` 和当前目录规则。从现有的 `FileRef` 到 `FileLocator`、`PluginScopedFileGateway` 和 `FileEndpointGateway.readRange` 复用授权路径，在打开时固定同一文件对象及当前实例身份，避免同名替换后切换数据源。按现有安全网关的有界范围读取，不走 `fs.readBytes` 的 JS 桥，也不为媒体构造不受限的 `FileUtils.Allowed`。不支持非本地盘、目录或无法保证同一文件对象的来源。UI/媒体关闭与有效授权失效时一并回收平台访问能力和未完成读取。

| 目标 | Nucleus 媒体输入与边界 |
| --- | --- |
| Android | 私有且不导出的只读 `content://` 入口，使用 API 26 的可定位代理文件描述符将读取回调接到授权范围网关。仅在当前预览会话里有效，不向其他应用发 URI 授权。Nucleus Android 发布源码将 URI 交给 Media3 `MediaItem`，描述符跳转和回收在 Android 模拟器上用真实 Binder 和代理描述符验证。 |
| iOS、Desktop JVM | 只给宿主播放器使用的临时回环 HTTP Range 入口。只绑定本机回环与会话内可撤销的随机引用，固定单个对象，支持所需 `HEAD`/`GET` 及 `206`/`416`，不从 URL 解析普通文件路径。范围语义可复用 `LinkShareHttpRange` 的纯逻辑，不借用共享路由、授权、端口或服务日志。iOS 如需 ATS 配置，只允许必要的本机回环，不关闭全局检查。 |
| Web JS/Wasm | 从受信页面发起浏览器本地文件选择，以和现有 `WebInMemoryFileStore` 一致的虚拟目录/对象身份登记被选中的浏览器 `File`，由已授权文件动作向插件提供相同 `FileRef`。播放时由宿主为匹配的 `File` 创建临时 Blob URL，不先把它读成完整 ByteArray。只作用于当前标签页和实例授权，不把一般 Web 文件接口或任意 URL 标为可用。关闭或撤权时停止、清除播放器源、解除 Blob URL；仅取消 URL 而保留活动解码器不算释放。 |

不把回环地址、令牌、浏览器对象、物理路径或读取内容写入插件返回值、日志、诊断或后端。回环响应不进入缓存、不允许任意跨域浏览、路径映射或目录列举；错误只反馈可公开的状态。不采用一次性复制完整视频或直接把本机路径交给外部应用的方案，前者增加存储与撤权风险，后者不能在宿主窗口内控制。平台接口应以 [Android 代理文件描述符](https://developer.android.com/reference/android/os/storage/StorageManager#openProxyFileDescriptor(int,android.os.ProxyFileDescriptorCallback,android.os.Handler)) 和 [Apple 本机网络配置](https://developer.apple.com/documentation/bundleresources/information-property-list/nsapptransportsecurity/nsallowslocalnetworking) 为边界，而不是放宽应用的通用权限。

### 3. 让能力状态和发行工件可核验

在 `runtime.getInfo` 的既有结构加入 `videoPreview`。有能力且当前可信容器和必要组件已就绪时报告 available；已实现但前台、播放器组件或已知必需运行库缺失时报告 unavailable；无可信适配器或实现时报告 unsupported。无法可靠判断的条件沿用 unknown；查询不尝试播放、不探测具体文件，也不授予目录权限。未启用插件的发行形态不加入新入口。

以 Nucleus 3.0.x 的已核对制品和兼容的 Compose 1.13 版本为同一构建基线。桌面启用插件的入口改用 `nucleusApplication` 与 Tao 窗口接口，适配主窗口、独立插件窗口和托盘后再挂载播放器。共享界面和业务运行时继续复用；无插件构建保持公开范围，不复制私有插件及其桥接。保留现有窗口位置/尺寸、跨屏 DPI、聚焦复用、托盘隐藏/恢复、退出及后台服务行为。Linux 缺系统 GStreamer 或解码插件时返回明确原因，不导致宿主退出；独立窗口身份不会因播放器切换系统事件循环而丢失。

SDK 的 Compose ABI、可信模块地址与注册表由客户端/SDK 同次构建生成，工具生成的签名清单、Studio JS/Wasm 运行时和 Go `ValidateManifest` 共用模块名与代次契约。既有未变化模块仍保持原 ABI；不把包格式、底层 API 版本或别的产品版本与 Compose 版本捆绑提升。客户端、Studio、Go 后端和 Admin 沿四份提案执行各自边界。审核时同一候选包的 SHA-256、平台、架构与宿主版本能够区分静态兼容性、浏览器模拟和真实播放；这些信息不包含被预览文件的数据。

## Risks / Trade-offs

- **Tao 与原桌面窗口/托盘不兼容** → 不混用 Compose AWT v2 和 Tao v2 窗口对象。分别验证已有交互及窗口关闭、焦点、拖放、托盘恢复和 DIP/DPI，再验证播放器；不在无界面 Headless 进程加载窗口运行时。
- **Web 渲染补丁锁定 1.12.1** → 同时复核 JS/Wasm 补丁与替代入口、Canvas/Charts、测试资源和生成 ABI；不只在 Gradle 中升版本或放过旧参考向量。
- **大文件和平台解码差异** → 共用 H.264/AAC MP4 参考样片，额外用未缓存范围和大文件验证定位。把组件缺失、文件格式不支持、未授权和只有模拟结果分别记录。
- **撤权与缓冲或迟到回调竞争** → 失效先停止播放及源读取，再异步回收窗口与资源；对同名替换、容器关闭、新代次和跨标签页读请求做回归。

## Migration Plan

1. 先形成同一源码构建的 Compose、SDK、工具、JS/Wasm 运行时和签名模块契约。已核对插件 SDK/工具无相关正式发布标签，重建不匹配的未发布开发包，不做历史 ABI 双轨，不改已签名制品、已有存储格式或用户数据。
2. 用统一参考样片验证 Android 模拟器、iOS ARM64 模拟器、各桌面架构的可运行应用及两个 Web 制品，核对 Linux 播放所需系统库，覆盖无插件/配套 Headless 构建以及 Studio 模拟、后端校验和 Admin 审核。任何验收目标未通过则留在验收，不对外给出全平台播放通过结论。
3. 如需回退，按现有流程将上一组兼容的应用、SDK/工具、Studio/配套 Web 与 Go 包校验制品一并恢复，不让旧宿主加载新 ABI。历史正式标签及带签名的已存在制品保持不可变，不用回滚重写权限或清理用户数据。
