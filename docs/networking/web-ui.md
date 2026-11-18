# Web UI 与无界面运行时

FolderSpan Desktop 与 `app/headlessRuntime` 保留 `instance.lock` 排他锁，避免端口冲突。Headless 的平台身份与鉴权使用本机存储；Web 的设置、书签、网盘配置和任务记录保存在浏览器，并按 Runtime 地址隔离，不与 Desktop 共用业务数据库。

## 启动

无界面运行时：

```bash
./gradlew --no-daemon :app:headlessRuntime:run
```

本地 `run` 和 IDEA 的 `[hot]` 启动（`hotRun` / `hotRunAsync`）使用 JS 开发版资源（`jsBrowserDevelopmentExecutableDistribution`），跳过生产版 Kotlin/JS 优化与 Webpack 压缩；首次仍需编译，后续可复用 Gradle 增量构建结果。开发版 JS 体积较大，发行包继续使用生产版资源。开发启动不应执行 `jsBrowserProductionWebpack`；如果 IDEA 仍显示该任务，停止旧构建、重新加载 Gradle 项目后再启动。

Headless 进程仅启动平台 HTTP/WebSocket 与鉴权服务，不初始化业务数据库、任务、同步或分享业务调度器。登录后，共享业务在浏览器执行，宿主监听器按客户端请求创建。stdout 会先打印 HTTPS 地址，再打印 HTTP 地址；首次启动还会打印一次性 Web UI 密钥（`fwui_` 前缀），完整密钥只出现这一次。

Desktop GUI 走原来的窗口路径，在首帧之前获取同一把实例锁并调用 `startFolderSpanRuntime()` 启动本地业务服务；不创建 Web UI 凭据或管理监听器，也不占用 `12043`。Desktop 与 Runtime 仍不能同时持有实例锁。

## 登录与切换目标

Web 打开后直接显示“登录 FolderSpan”，不再提供独立 Web 内存盘模式。runtime 托管页面默认使用实际访问地址；静态站点或开发服务器默认填写 `127.0.0.1:12043`。旧版保存的空目标值不再跳过登录。

目标地址直接在登录界面编辑，点击“切换目标”后使用该目标的访问密钥登录。已连接时，从三点菜单打开同一界面即可切换，不再出现单独的目标弹窗。切换会重新加载页面，清除旧目标凭据与页面状态；任务和同步在浏览器执行，关闭或切换页面后不保证继续；宿主连接、监听与临时资源按会话租约回收。只记住非敏感地址，密钥和会话令牌不写入浏览器存储。

## 浏览器中的直连邀请

JS 和 Wasm 页面通过当前已认证的 Runtime 建立设备 TLS 连接。远程管理地址须使用 HTTPS，本机可使用回环地址。支持的宿主在 `host-info` 返回 `directInviteVersion: 1` 和设备公有证书。缺少此能力时，页面提示更新 Runtime。

签发设备复用 Web 设备监听回调，接收设备复用固定证书的出站句柄。Runtime 处理 TLS、证书提取和身份签名。浏览器负责协商、PeerConnection 与 DataChannel 内的设备会话。切换 Runtime 或登出时，旧会话的回调和句柄不能用于新会话。

| Runtime | 直连邀请 | 官方房间 |
| --- | --- | --- |
| JVM Headless | 直连邀请版本 1，支持发码、接收和证书固定 | 可为已登录的 Pro 网页连接构建时配置的官方网关 |
| FolderSpanHeadless | 直连邀请版本 1，支持发码、接收和证书固定 | 需要支持官方网关的 JVM Headless |

## 丢失访问密钥时重置

先停止当前用户下运行的 FolderSpan Desktop 或 headless，然后在项目根目录执行：

```bash
./gradlew --no-daemon :app:headlessRuntime:run --args="--reset-web-ui-key"
```

该命令取得同一把实例锁后更换 Web UI 密钥，在控制台显示一次新的 `fwui_` 密钥并退出，不启动后台业务或管理监听器。其他实例仍在运行时会拒绝重置。保存新密钥，再用普通 `:app:headlessRuntime:run` 命令启动并登录；旧密钥失效，停止进程时原管理会话也已结束。

必须使用运行 FolderSpan 的同一系统用户和数据目录。Linux 默认将密钥哈希加密保存在 `~/.local/share/FolderSpan/secure-settings/values.v1`，不保存原始访问密钥，不能从文件找回。重置不清除账号、设备身份或文件分享凭据；不要删除整个 `secure-settings` 目录。

## 端口、协议与静态资源

- `12043` 仅供 Headless Runtime 的 Web UI 管理监听使用，全部网卡、同端口 HTTP/HTTPS，HTTPS 使用设备 TLS 身份。Desktop、Android、iOS 不启动该监听器；原有设备、分享与 MCP 服务端口保持原样。
- 这不是设备 TLS 端口 `12040`，也不是 MCP 端口 `52137`。浏览器不要把 `12040` 当 HTTP 使用。
- `GET /api/web-ui/bootstrap` 返回 attached 模式及协议能力。Web 始终作为 runtime 客户端；来源没有 bootstrap 时仍可在登录界面选择其他目标。
- 本地 `run` / `hotRun` / `hotRunAsync` 默认从 `app/webApp/build/dist/js/developmentExecutable` 提供资源；`-PruntimeWebUi=wasm` 使用 Wasm 开发版，`none` 跳过前端编译。发行包通过同一属性选择无前端、仅 JS、仅 Wasm 三种独立内容。未知静态路径返回 404，不会把 URL 映射成本机任意文件。

内置界面的发行包通过 `:app:headlessRuntime:embedWebUiDistribution` 把选中的 `js` 或 `wasmJs` production 资源拷进 runtime JAR 的 `web-ui/` 目录，运行时从 JAR 读取资源；Wasm 文件使用 `application/wasm`。`none` 不包含完整界面，首页返回占位提示，平台与鉴权接口保持可用，可连接另行部署的 Web 客户端。命令与产物路径见 [Release 打包指南](../delivery/release-packaging.md)。

## 鉴权与 Origin

- Web UI 凭据独立于 MCP Token（`fmcp_`）和文件分享 access key。哈希保存在本机敏感设置中，不进入 Pro 设置同步或日志。
- 登录接口 `POST /api/web-ui/login` 在 JSON 中返回会话令牌，供 HTTP 正文请求的 `X-FolderSpan-WebUi-Session` header 和 WebSocket 首条认证消息使用；不使用 cookie 自动授权。空闲 12 小时过期，最多 16 个并发会话。
- 未认证可以加载静态资源和 bootstrap；受保护的平台 API 与登出未登录返回 401。
- Host 必须是回环或已广告的 Web UI 主机。Headless 默认接受合法 HTTP/HTTPS Origin 的跨域登录、预检、平台操作与 WebSocket 连接；访问密钥和显式会话令牌仍必需。未携带 Origin 的客户端仍须通过 Host 与会话鉴权。用 MCP Token 登录会被拒绝。
- 如需限制跨域来源，启动进程前设置 `FOLDERSPAN_WEB_UI_ALLOWED_ORIGINS`，以逗号分隔完整 HTTP/HTTPS Origin，例如 `http://localhost:8080,https://files.example.com`；此时仅接受同源和白名单来源，其他来源返回 403。未设置时默认使用 `*`，显式设为空值则仅接受同源。只支持完整的 `*`，不支持 `https://*.example.com` 等部分通配符；来源不允许路径或凭据，IPv4 必须使用无前导零的四段十进制地址，IPv6 的完整和压缩写法按地址值匹配。无效配置在生成访问密钥前即报错。配置白名单后切换 Runtime 时，目标 Runtime 也必须信任当前页面来源。
- API 只对已获准的 Origin 回显精确 CORS 来源，并设置 `Vary: Origin`；静态资源与无 Origin 请求不提供 CORS 头。
- 登录页在明文 HTTP 下持续显示风险提示。不信任的网络应使用打印的 HTTPS 地址；浏览器需要自行信任设备自签名证书。

## 网盘内容密码与 Runtime 会话

网盘内容加密使用所选位置的独立内容密码。连接测试只验证协议连接；只读探测只查找位置记录，既不初始化远端，也不解锁。初始化与解锁由当前 Runtime 执行，内容密钥保留在 Runtime 的私有内存中，浏览器只接收位置引用与状态。位置引用包含格式版本、启用状态、根路径和位置标识，是公开信息，不能作为已解锁凭据。

内容密码通过管理命令正文发送，只接受 HTTPS/WSS；本机开发时也允许严格回环地址的 HTTP/WS。浏览器在发送前检查目标，Runtime 在解析正文前再次检查通道及回环连接来源；远端明文 HTTP、形似 localhost 的域名与非标准回环写法均拒绝。密码不进入 URL、日志、书签、配置同步、任务参数或浏览器持久存储。提交后释放临时引用并清零可变缓冲区；运行时字符串不提供物理内存擦除保证。

每个管理会话拥有独立的内容句柄和解锁状态。切换 Runtime、重新登录、管理连接重连、登出或租约结束后必须重新输入内容密码；同地址、同令牌的新连接也不沿用旧句柄。浏览器丢弃原连接的迟到响应，不能用旧响应改变当前页面状态。连接和账号的授权仍沿用现有网盘凭据归属，内容句柄不充当网盘账号身份。

逻辑目录、文件元数据、下载目标和上传目标由 Runtime 的同一内容上下文解析，浏览器通过既有分块传输与进度流程搬运执行目标。传输任务引用按 Runtime 地址隔离，私有暂存路径还必须属于当前内容句柄；另一会话或 Runtime 不能借旧句柄使用暂存文件。会话关闭会清理它拥有的明文暂存，并锁定内容位置。

初始化、上传提交或逻辑写操作在断线后可能返回“不确定结果”。客户端不会自动重放到新连接或另一 Runtime；先回到原 Runtime 与原位置核对远端记录，再决定后续操作。开发阶段仅支持当前密码位置格式，不提供恢复文件导出、导入或旧格式兼容入口。

## 平台协议 v1

Web 与 Runtime 必须配套更新。bootstrap 声明 `transport: websocket`、`protocolVersion: 1`；登录提交版本并返回宿主路径元数据与会话缓存目录。受保护 HTTP 请求同时携带 `X-FolderSpan-WebUi-Version: 1`，WebSocket 首条消息提交版本 1。旧 `/api/web-ui/session`、`/api/web-ui/files` 返回 426，不支持旧业务 WebSocket 协议；管理命令使用新的二进制平台协议。

- `/api/web-ui/platform/files/*`：文件与目录元数据、增删改查、范围二进制读写、目录批次。
- `/api/web-ui/platform/networks/*`：已有网盘协议的连接、目录、文件操作与二进制传输。
- `/api/web-ui/platform/storage/content/*`：会话所属的内容密码、只读位置探测、逻辑路径解析与传输暂存；错误使用 `storage-content:` 前缀保留明确的内容错误类型。
- `/api/web-ui/socket`：与 HTTP/TLS 同端口的 WS/WSS 管理连接，承载固定平台命令、编号响应、监听事件、审批回复、设备控制与进度。旧 `/api/web-ui/events` 返回不兼容。
- `/api/web-ui/platform/resources`：释放当前会话所属句柄。
- `/api/web-ui/platform/devices/transport`：宿主设备帧连接及流操作，复用原生窗口/背压。
- `/api/web-ui/platform/devices/transfers`：宿主直接文件/FSAR 流及设备间转发，进度及最终结果由管理事件推送，暂停/恢复使用独立控制命令。

目录批次至多 128 项，文件块至多 1 MiB；每会话至多 64 个平台资源和 32 个排队事件。每会话仅允许一个管理连接和至多 32 个挂起命令。管理消息包含至多 32 KiB 元数据和 1 MiB 二进制 body。连接断开立即回收资源；半开连接由 60 秒租约及最多 5 秒扫描回收。心跳不延长 12 小时业务空闲期限。进度按传输合并为最新快照，审批与终态不静默丢弃；控制队列溢出、过期或登出会关闭连接和监听器。

Web 本机目录列表与 Desktop、Android 的普通本机列表使用相同计数口径：普通文件的 `size` 为字节数，文件夹的 `size` 为直接子项数量（含隐藏项、子目录和链接条目），空文件夹为 0，不递归统计。显示继续使用三端共享的文件卡片和文件选择器组件。Runtime 使用有界内存的目录迭代器计数，随原列表批次返回，不增加浏览器请求。子项枚举失败时沿用原生端的 0 项回退，因此 0 项也可能表示不可读取；符号链接和敏感目录不为显示数量而打开。已授权父目录列出的 `/dev`、`/proc`、`/sys` 条目可返回直接子项数量，但该统计不授予这些受限路径的元数据查询、内容读写或目录浏览权限。通用文件服务的轻量元数据仍保留文件夹数量未知的语义。

打开目录时可指定 `includeDirectoryEntryCount=false`，该模式绑定目录句柄，后续所有批次只返回轻量元数据。Web 的属性递归统计与通用文件目录游标使用该模式，避免为显示数量再次枚举子目录；普通文件列表保持默认计数。文件路径保留尾部空格、制表符和换行，接口不裁剪空白后改为操作其他文件；路径前额外添加空白会按非绝对路径拒绝。重名改名返回 409、`conflict` 及文件名已存在的具体原因，源文件和已有目标保持完整。

业务状态、任务、同步、设置、设备审批和分享授权均在 Web 执行；Runtime 不收发业务快照。共享业务通过 JS/Wasm 共用的 WebSocket 管理代理和 HTTP 正文 actual 调用宿主平台实现。文件正文不进入事件 JSON；写操作失败不会自动重放，也不会回退成浏览器本地成功。

浏览器拖放与剪贴板仍由浏览器 API 读取，分块传入当前会话的临时目录，再交给共享导入任务处理冲突。任务结束或会话关闭后释放暂存资源。浏览器业务存储失败会报告错误，不降级为不保存数据的空驱动。

全部本机文件变更接口（追加、目录或文件创建、重命名、内容写入及删除）在落盘前逐级检查路径，拒绝父目录或目标自身的符号链接。追加、递归建目录和整树删除还检查原始及规范化表示，包括悬空链接和 `..` 前的链接组件；其他变更继续拒绝相对路径和路径遍历。普通目录内部的链接在整树清理时只删除链接本身，不遍历链接目标。目录删除用于真实文件任务和会话缓存；链接查询、解析和普通目标读取遵循各自的文件操作语义。

宿主与设备之间的普通文件、FSAR 小文件归档以及宿主持有的两个设备连接之间的复制，正文在 Runtime 直接搬运，不经过浏览器。浏览器保留任务编排、审批、暂停取消和进度。已授权的宿主分享下载返回文件范围描述，由宿主监听器直接响应。浏览器文件选择、浏览器下载及浏览器 WebRTC 载体仍需要浏览器处理正文。关闭页面后仍不保证任务继续；直接流属于管理会话，失联、登出或过期会回收。

设备连接、发现、分享和其他监听的业务回调必须留在 Web；各项执行位置见 [平台能力清单](platform-capabilities.md)，验证状态见活跃变更的 [任务清单](../../openspec/changes/achieve-headless-gui-feature-parity/tasks.md) 、[范围与限制](../../openspec/changes/host-device-file-streams/design.md) 与 [范围与限制](../../openspec/changes/web-ui-websocket-transport/design.md)。编译通过不等同于设备或分享闭环已验收。
