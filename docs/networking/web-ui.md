# Web UI 与无界面运行时

FolderSpan Desktop 与 `app/headlessRuntime` 共用同一套应用数据目录和 `instance.lock` 排他锁。同一时刻只能有一个进程绑定设备端口、MCP（`52137`）和 Web UI（默认 `12043`）。

## 启动

无界面运行时：

```bash
./gradlew --no-daemon :app:headlessRuntime:run
```

本地 `run` 使用 JS 开发版资源（`jsBrowserDevelopmentExecutableDistribution`），跳过生产版 Kotlin/JS 优化与 Webpack 压缩；首次仍需编译，后续可复用 Gradle 增量构建结果。开发版 JS 体积较大，发行包继续使用生产版资源。

进程在数据库就绪后启动 Web UI 监听器，并按设置启动 MCP 与后台 File Share / Easy Share。stdout 会先打印 HTTPS 地址，再打印 HTTP 地址；首次启动还会打印一次性 Web UI 密钥（`fwui_` 前缀），完整密钥只出现这一次。

Desktop GUI 走原来的窗口路径，但也会在首帧之前获取同一把实例锁并调用 `startFolderSpanRuntime()`，因此不能与 runtime 同时运行。

## 登录与切换目标

Web 打开后直接显示“登录 FolderSpan”，不再提供独立 Web 内存盘模式。runtime 托管页面默认使用实际访问地址；静态站点或开发服务器默认填写 `127.0.0.1:12043`。旧版保存的空目标值不再跳过登录。

目标地址直接在登录界面编辑，点击“切换目标”后使用该目标的访问密钥登录。已连接时，从三点菜单打开同一界面即可切换，不再出现单独的目标弹窗。切换会重新加载页面，清除旧目标凭据与页面状态；已经由旧 runtime 接受的任务继续运行。只记住非敏感地址，密钥和会话令牌不写入浏览器存储。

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
- 本地 `run` 的 `GET /` 从 `app/webApp/build/dist/js/developmentExecutable` 提供资源；发行包嵌入 JS `productionExecutable` 文档根。未知静态路径返回 404，不会把 URL 映射成本机任意文件。

发行包通过 `:app:headlessRuntime:embedWebUiDistribution` 把 `app/webApp/build/dist/js/productionExecutable` 拷进 runtime 的 `web-ui/` 资源目录。命令与产物路径见 [Release 打包指南](../delivery/release-packaging.md)。

## 鉴权与 Origin

- Web UI 凭据独立于 MCP Token（`fmcp_`）和文件分享 access key。哈希保存在本机敏感设置中，不进入 Pro 设置同步或日志。
- 登录接口 `POST /api/web-ui/login` 在 JSON 中返回会话令牌，供 `X-FolderSpan-WebUi-Session` 和 WebSocket 首消息认证使用；不使用 cookie 自动授权。空闲 12 小时过期，最多 16 个并发会话。
- 未认证可以加载静态资源和 bootstrap；管理 API（login/logout/session/files）未登录返回 401。
- Host 必须是回环或已广告的 Web UI 主机。Origin 允许有效的 HTTP/HTTPS Web 来源，HTTP 提供不使用 cookie 的跨源访问；无效 Origin 或未允许 Host 被拒绝。用 MCP Token 登录会被拒绝。
- 登录页在明文 HTTP 下持续显示风险提示。不信任的网络应使用打印的 HTTPS 地址；浏览器需要自行信任设备自签名证书。

## 会话协议

登录后的 UI 状态走版本化 protobuf 信封：

- `/api/web-ui/session`：WebSocket 首消息认证、初始快照、状态更新和意图（导航、列表、CRUD、任务控制、设置、网盘连接、设备连接与授权、MCP 配置）；旧 HTTP 会话请求明确拒绝
- `GET/PUT /api/web-ui/files`：带会话鉴权的范围读写，不受 MCP 4 MiB 读上限约束

快照包含共享领域（任务、设置、网盘、设备、MCP 状态）和每会话导航。文件正文不进快照。Attached 浏览器不在本地跑任务执行器；复制/移动/删除在 runtime 上创建并持久化，关闭标签页后继续，第二个浏览器可以看到并控制同一任务。

Attached 的 Local 使用主机路径分隔符、根、home 与 cache。文档级拖放会上传到当前 Local 目录并覆盖同名主机文件。未登录或断线不会回退浏览器内存盘。

## 发现与连接设备

Attached Web 的设备列表来自 headless 的局域网发现与连接状态，浏览器不独立扫描或建立设备会话。在侧栏或设备页连接已发现设备，也可以在手动连接入口输入目标地址和设备端口（默认 `12040`）；网络访问由 headless 发起。

其他设备请求连接时，Web 显示请求设备和运行时的可用角色，选择角色后批准，或直接拒绝。请求过期、重复处理和无效角色会被拒绝。多个浏览器共享连接状态；断开操作同样由运行时执行。设备凭据不进入快照，证书变化仍需用户明确确认。

连接成功后，远端根目录、文件列表和基本文件操作通过 headless 的现有设备连接执行，并保留目标设备标识及路径分隔符。Web 不启动浏览器本地的发现与连接业务。
