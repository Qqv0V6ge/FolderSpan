## Why

Compose Web 已经渲染与桌面相同的页面，但 JS/Wasm 的 Local 只是内存文件树，设置、任务和 SQLDelight 也停在浏览器里，所以 Web 无法管理这台机器的真实磁盘。桌面文件能力又绑在 Compose 窗口首帧之后，没有无 GUI 入口。需要一个无窗口可执行程序作为唯一运行时：持有磁盘、数据库、设置和任务，局域网浏览器只负责显示现有 Web 页面并向该进程发操作。

## What Changes

- 新增 JVM 无窗口可执行程序（headless runtime）：无 Compose `Window`、无系统托盘，启动后立即拉起核心服务，不等待 UI 首帧。
- Runtime 在局域网绑定独立的 Web UI 监听器，同源托管现有 Compose Web 静态资源，并提供已鉴权的管理会话。
- **真瘦客户端**：当浏览器从该 Runtime 打开页面时，SQLDelight、设置、FileState、任务执行器和网盘/设备连接都只存在于 Runtime；浏览器不跑本地任务队列，也不把内存树当作这台机器的 Local。
- 多个局域网浏览器可以同时打开：每个浏览器有独立的导航/选择会话，领域状态（任务、设置、连接、数据库）共享并由 Runtime 推送到各会话。
- 未连接 Runtime 的独立托管 Web（CDN/现有 webApp 开发服务器）保持今天的内存 Local 与 WebDav/S3 客户端能力。
- 现有 Desktop GUI 应用保留；同一台机器不得同时占用 Runtime 与 Desktop 的冲突端口。
- 不把 MCP 或 Easy Share HTML 当作 Web 文件管理 UI 协议。
- 本变更不以「浏览器经 WebRTC 把 Runtime 显示成已连接设备」为主路径，也不把手机 FolderSpan App 连 Runtime 当设备纳入范围。
- **BREAKING**（仅 attached Web）：从 Runtime 打开的 Web 的 Local 是 Runtime 所在机器的磁盘与路径语义，不再是浏览器内存树。

## Capabilities

### New Capabilities

- `headless-runtime`: 无窗口 JVM 进程生命周期、与 Desktop GUI 的互斥、服务启动、静态 Web 托管、日志与进程退出。
- `headless-management-api`: 局域网鉴权、Web UI 会话、意图/状态快照协议、文件字节流，以及 Host/Origin 防护。
- `web-management-client`: 现有 Compose Web 在 attached 模式下只渲染 Runtime 下发的页面状态并发送意图；standalone 模式行为保持不变。

### Modified Capabilities

- `store-web-inmemory-files`: attached Web 的 Local 不再读写浏览器内存树；standalone Web 仍使用内存树。
- `access-network-drives`: attached Web 的 FTP/SFTP/SMB（及现有 WebDav/S3）在 Runtime 的 JVM 客户端上执行，不再因 JS/Wasm 返回不支持。
- `manage-file-operation-tasks`: attached Web 的复制/移动/删除任务在 Runtime 上创建、持久化和执行。
- `mcp-http-server`: headless Runtime 按设置启动 MCP，不依赖 Compose 生命周期；attached Web 的 MCP 管理页操作的是 Runtime 上的服务，而不是显示「JS 不可用」。

## Impact

- 新增 `app/headlessRuntime` 入口模块，并接入 Gradle 与 Desktop 同类 jlink 无窗口发行。
- `core` 增加 Web UI 会话、鉴权、Facade（复用现有 FileEndpointGateway / Task / Network / Device 服务，不复制文件系统）。
- `app/webApp` 与 `app/shared` 增加 attached vs standalone 装配：attached 不在浏览器创建权威 `FileState`/数据库。
- Desktop `main.kt` 的后台服务启动从「首帧后」抽成可被 headless 复用的运行时启动路径。
- 打包需把 Web 静态资源嵌入 Runtime；局域网明文 HTTP 与自签名 HTTPS 的安全文案需进入产品/网络文档。
- 不新增 Ktor Server；继续使用现有 Raw HTTP/TLS 组件。不改变 Link Share 访客协议，不改变原生设备 TLS ALPN 协议。
