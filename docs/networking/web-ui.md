# Web UI 与无界面运行时

FolderSpan Desktop 与 `app/headlessRuntime` 保留 `instance.lock` 排他锁，避免端口冲突。Headless 的平台身份与鉴权使用本机存储；Web 的设置、书签、网盘配置和任务记录保存在浏览器，并按 Runtime 地址隔离，不与 Desktop 共用业务数据库。

## 启动

无界面运行时：

```bash
./gradlew --no-daemon :app:headlessRuntime:run
```

本地 `run` 和 IDEA 的 `[hot]` 启动（`hotRun` / `hotRunAsync`）使用 JS 开发版资源（`jsBrowserDevelopmentExecutableDistribution`），跳过生产版 Kotlin/JS 优化与 Webpack 压缩；首次仍需编译，后续可复用 Gradle 增量构建结果。开发版 JS 体积较大，发行包继续使用生产版资源。开发启动不应执行 `jsBrowserProductionWebpack`；如果 IDEA 仍显示该任务，停止旧构建、重新加载 Gradle 项目后再启动。

Headless 进程仅启动平台 HTTP 与鉴权服务，不初始化业务数据库、任务、同步或分享业务调度器。登录后，共享业务在浏览器执行，宿主监听器按客户端请求创建。stdout 会先打印 HTTPS 地址，再打印 HTTP 地址；首次启动还会打印一次性 Web UI 密钥（`fwui_` 前缀），完整密钥只出现这一次。

Desktop GUI 走原来的窗口路径，但也会在首帧之前获取同一把实例锁并调用 `startFolderSpanRuntime()`，因此不能与 runtime 同时运行。

## 登录与切换目标

Web 打开后直接显示“登录 FolderSpan”，不再提供独立 Web 内存盘模式。runtime 托管页面默认使用实际访问地址；静态站点或开发服务器默认填写 `127.0.0.1:12043`。旧版保存的空目标值不再跳过登录。

目标地址直接在登录界面编辑，点击“切换目标”后使用该目标的访问密钥登录。已连接时，从三点菜单打开同一界面即可切换，不再出现单独的目标弹窗。切换会重新加载页面，清除旧目标凭据与页面状态；任务和同步在浏览器执行，关闭或切换页面后不保证继续；宿主连接、监听与临时资源按会话租约回收。只记住非敏感地址，密钥和会话令牌不写入浏览器存储。

## 丢失访问密钥时重置

先停止当前用户下运行的 FolderSpan Desktop 或 headless，然后在项目根目录执行：

```bash
./gradlew --no-daemon :app:headlessRuntime:run --args="--reset-web-ui-key"
```

该命令取得同一把实例锁后更换 Web UI 密钥，在控制台显示一次新的 `fwui_` 密钥并退出，不启动后台业务或管理监听器。其他实例仍在运行时会拒绝重置。保存新密钥，再用普通 `:app:headlessRuntime:run` 命令启动并登录；旧密钥失效，停止进程时原管理会话也已结束。

必须使用运行 FolderSpan 的同一系统用户和数据目录。Linux 默认将密钥哈希加密保存在 `~/.local/share/FolderSpan/secure-settings/values.v1`，不保存原始访问密钥，不能从文件找回。重置不清除账号、设备身份或文件分享凭据；不要删除整个 `secure-settings` 目录。

## 端口、协议与静态资源

- Web UI 默认端口 `12043`，全部网卡、同端口 HTTP/HTTPS，HTTPS 使用设备 TLS 身份。
- 这不是设备 TLS 端口 `12040`，也不是 MCP 端口 `52137`。浏览器不要把 `12040` 当 HTTP 使用。
- `GET /api/web-ui/bootstrap` 返回 attached 模式及协议能力。Web 始终作为 runtime 客户端；来源没有 bootstrap 时仍可在登录界面选择其他目标。
- 本地 `run` / `hotRun` / `hotRunAsync` 的 `GET /` 从 `app/webApp/build/dist/js/developmentExecutable` 提供资源；发行包嵌入 JS `productionExecutable` 文档根。未知静态路径返回 404，不会把 URL 映射成本机任意文件。

发行包通过 `:app:headlessRuntime:embedWebUiDistribution` 把 `app/webApp/build/dist/js/productionExecutable` 拷进 runtime 的 `web-ui/` 资源目录。命令与产物路径见 [Release 打包指南](../delivery/release-packaging.md)。

## 鉴权与 Origin

- Web UI 凭据独立于 MCP Token（`fmcp_`）和文件分享 access key。哈希保存在本机敏感设置中，不进入 Pro 设置同步或日志。
- 登录接口 `POST /api/web-ui/login` 在 JSON 中返回会话令牌，供 `X-FolderSpan-WebUi-Session` HTTP header 使用；不使用 cookie 自动授权。空闲 12 小时过期，最多 16 个并发会话。
- 未认证可以加载静态资源和 bootstrap；受保护的平台 API 与登出未登录返回 401。
- Host 必须是回环或已广告的 Web UI 主机。默认仅接受与请求协议、主机、端口一致的 Origin；外部来源的登录、预检和平台操作均返回 403。未携带 Origin 的客户端仍须通过 Host 与会话鉴权。用 MCP Token 登录会被拒绝。
- Headless 的独立静态站点或开发服务器需预先配置可信来源：启动进程前设置 `FOLDERSPAN_WEB_UI_ALLOWED_ORIGINS`，以逗号分隔完整 HTTP/HTTPS Origin，例如 `http://localhost:8080,https://files.example.com`。不接受通配符、路径或凭据；IPv4 必须使用无前导零的四段十进制地址，IPv6 的完整和压缩写法按地址值匹配。无效配置在生成访问密钥前即报错，未配置的来源不会获准。切换 Runtime 时，目标 Runtime 也必须信任当前页面来源。Desktop 默认使用自身托管页面。
- API 只对已获准的 Origin 回显精确 CORS 来源，并设置 `Vary: Origin`；静态资源与无 Origin 请求不提供 CORS 头。
- 登录页在明文 HTTP 下持续显示风险提示。不信任的网络应使用打印的 HTTPS 地址；浏览器需要自行信任设备自签名证书。

## 平台协议 v4

Web 与 Runtime 必须配套更新。bootstrap 声明 `transport: http`、`protocolVersion: 4`；登录提交版本并返回宿主路径元数据与会话缓存目录。受保护请求同时携带 `X-FolderSpan-WebUi-Version: 4`。旧 `/api/web-ui/session`、`/api/web-ui/files` 返回 426，不支持旧 WebSocket 协议。

- `/api/web-ui/platform/files/*`：文件与目录元数据、增删改查、范围二进制读写、目录批次。
- `/api/web-ui/platform/networks/*`：已有网盘协议的连接、目录、文件操作与二进制传输。
- `/api/web-ui/events`：平台事件长轮询；需要业务判断的回调按事件编号回复。
- `/api/web-ui/platform/resources`：释放当前会话所属句柄。
- `/api/web-ui/platform/devices/transport`：宿主设备帧连接及流操作，复用原生窗口/背压。
- `/api/web-ui/platform/devices/transfers`：宿主直接文件/FSAR 流及设备间转发，只返回进度与结果。

目录批次至多 128 项，文件块至多 1 MiB；每会话至多 64 个平台资源和 32 个排队事件。长轮询等待最多 25 秒，连续 60 秒没有轮询会释放会话资源。长轮询不延长 12 小时业务空闲期限。队列溢出、过期或登出会关闭连接和监听器，不静默丢弃事件。

业务状态、任务、同步、设置、设备审批和分享授权均在 Web 执行；Runtime 不收发业务快照。共享业务通过 JS/Wasm 共用的 HTTP actual 调用宿主平台实现。文件正文不进入事件 JSON；写操作失败不会自动重放，也不会回退成浏览器本地成功。

浏览器拖放与剪贴板仍由浏览器 API 读取，分块传入当前会话的临时目录，再交给共享导入任务处理冲突。任务结束或会话关闭后释放暂存资源。浏览器业务存储失败会报告错误，不降级为不保存数据的空驱动。

全部本机文件变更接口（追加、目录或文件创建、重命名、内容写入及删除）在落盘前逐级检查路径，拒绝父目录或目标自身的符号链接。追加、递归建目录和整树删除还检查原始及规范化表示，包括悬空链接和 `..` 前的链接组件；其他变更继续拒绝相对路径和路径遍历。普通目录内部的链接在整树清理时只删除链接本身，不遍历链接目标。目录删除用于真实文件任务和会话缓存；链接查询、解析和普通目标读取遵循各自的文件操作语义。

宿主与设备之间的普通文件、FSAR 小文件归档以及宿主持有的两个设备连接之间的复制，正文在 Runtime 直接搬运，不经过浏览器。浏览器保留任务编排、审批、暂停取消和进度。已授权的宿主分享下载返回文件范围描述，由宿主监听器直接响应。浏览器文件选择、浏览器下载及浏览器 WebRTC 载体仍需要浏览器处理正文。关闭页面后仍不保证任务继续；直接流属于管理会话，失联、登出或过期会回收。

设备连接、发现、分享和其他监听的业务回调必须留在 Web；各项执行位置见 [平台能力清单](platform-capabilities.md)，验证状态见活跃变更的 [任务清单](../../openspec/changes/achieve-headless-gui-feature-parity/tasks.md) 与 [范围与限制](../../openspec/changes/host-device-file-streams/design.md)。编译通过不等同于设备或分享闭环已验收。
