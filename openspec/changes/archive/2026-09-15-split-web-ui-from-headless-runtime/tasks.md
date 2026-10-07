## 1. Runtime 进程与互斥锁

- [x] 1.1 新增 `app/headlessRuntime` JVM 模块并写入 `settings.gradle.kts`，主类无 Compose `application`/`Window`/托盘依赖。
- [x] 1.2 在 `core` 实现应用数据目录下的排他实例锁，供 Desktop 与 headless 在绑定监听器前共用。
- [x] 1.3 从 Desktop `main.kt` 抽出 `startFolderSpanRuntime()`：数据库就绪、设置、后台 File Share / Easy Share，以及按设置启动 MCP，均不等待 Compose 首帧。
- [x] 1.4 实现 headless `main()`：日志、Koin、实例锁、`startFolderSpanRuntime()`、信号处理后释放锁并退出。
- [x] 1.5 覆盖锁冲突测试：第二 runtime 与「Desktop 已运行时启动 runtime」均非零退出且不抢端口。

## 2. Web UI 监听器与静态资源

- [x] 2.1 用现有 Raw HTTP/TLS 组件实现默认端口 `12043` 的独立监听器，绑定全部接口，同端口 HTTP/HTTPS，HTTPS 使用设备 TLS 身份。
- [x] 2.2 实现 `GET /api/web-ui/bootstrap` 返回 attached 模式标记；`GET /` 提供文档根，缺失静态资源返回 404 且不把路径当本机文件。
- [x] 2.3 启动时向 stdout 打印回环与非回环 HTTP/HTTPS URL，HTTPS 排在前面。
- [x] 2.4 添加监听器契约测试：根路径、bootstrap、404、端口占用与停机后拒绝新连接。

## 3. 鉴权、会话与 Origin

- [x] 3.1 实现独立于 MCP Token 与文件分享 access key 的 Web UI 凭据：哈希落库、完整 secret 只在创建/轮换时出现一次，并排除出 Pro 同步与日志。
- [x] 3.2 实现登录、登出、12 小时空闲过期、最多 16 个并发会话，以及 HttpOnly 会话 cookie 与 WebSocket 会话令牌。
- [x] 3.3 实现 Host 校验与 Origin 允许「已广告的 Web UI origin」（含局域网地址）；拒绝外来 Origin、未广告 Host 和用 MCP Token 登录。
- [x] 3.4 登录页持续展示明文 HTTP 风险；未认证可加载静态资源，管理 API 返回 401。
- [x] 3.5 添加安全测试：错误凭据泛化失败、LAN Origin 通过、外来 Origin/Host 拒绝、会话上限、secret 脱敏。

## 4. WebUiFacade 与会话协议

- [x] 4.1 定义版本化 protobuf 意图/快照信封（顶层非空），WebSocket 路径 `/api/web-ui/session`。
- [x] 4.2 实现 `WebUiFacade`，委托现有 FileEndpointGateway、Task、Settings、Device、Network、MCP 服务，禁止协议层直接打 Compose 快照。
- [x] 4.3 实现共享领域快照（任务、设置、连接、MCP 状态）与每会话导航/选择/当前路径。
- [x] 4.4 实现 `GET/PUT /api/web-ui/files` 带会话鉴权的 HTTP range 流，目录快照不含文件正文，不受 MCP 4 MiB 读上限约束。
- [x] 4.5 添加协议测试：双会话共享任务且导航隔离、断开会话不落领域写、大文件流式下载。

## 5. Attached Compose Web 客户端

- [x] 5.1 在 JS/Wasm 启动时探测 bootstrap：成功则 attached，404/其他源则 standalone。
- [x] 5.2 Attached 装配不创建权威浏览器 SQLDelight，不跑本地任务执行器，登录前不把内存树当主机 Local。
- [x] 5.3 Attached 复用现有 Compose 主导航与文件页，视口断点仍在浏览器计算，主题/语言登录后跟 runtime 设置。
- [x] 5.4 会话过期或 runtime 重启后回到登录/重连，不把过期快照当活数据。
- [x] 5.5 Standalone 回归：无 bootstrap 时内存 Local、WebDav/S3 与现有设置存储不变。

## 6. Local 文件与拖放

- [x] 6.1 Attached Local 列表/创建/重命名/删除走 runtime 主机路径语义（分隔符、根、home、cache）。
- [x] 6.2 Attached 文档级拖放改为上传到当前 Local 目录，保留相对结构，同名覆盖主机文件。
- [x] 6.3 Standalone 拖放与 `WebInMemoryFileStore` 行为保持现有规范。

## 7. 任务、网盘与 MCP 远程化

- [x] 7.1 Attached 复制/移动/删除任务在 runtime 创建、持久化、暂停/继续/取消/重试；关标签页后任务继续，第二浏览器能控制同一任务。
- [x] 7.2 Attached 网络条目（含 FTP/SFTP/SMB）在 JVM 客户端执行；standalone JS/Wasm 仍返回不支持。
- [x] 7.3 Headless 按设置启动 MCP，不依赖 `McpServerLifecycleEffect` 组合。
- [x] 7.4 Attached MCP 管理页操作 runtime 监听器，浏览器自身不绑定 `52137`；standalone 仍显示不可用。

## 8. 发行与文档

- [x] 8.1 构建时把 `jsBrowserDistribution` 的 `productionExecutable` 嵌入 headless 发行包并设为文档根。
- [x] 8.2 为 headless 增加无窗口 jlink/原生发行任务，并在 `docs/delivery/release-packaging.md` 记录命令与产物路径。
- [x] 8.3 更新 `docs/networking/` 说明 Web UI 端口、鉴权、LAN Origin 与明文风险；同步 `md_descriptions_paths.md`。

## 9. 验证

- [x] 9.1 运行 `./gradlew --no-daemon :core:jvmTest :app:shared:jvmTest`，修复本变更引入的失败。
- [x] 9.2 编译 headless 模块与 Desktop，确认 Desktop 窗口路径未改成无 GUI。
- [ ] 9.3 手工验收：本机与局域网浏览器登录、浏览主机 Local、上传、双浏览器任务、standalone Web 仍为内存盘。
