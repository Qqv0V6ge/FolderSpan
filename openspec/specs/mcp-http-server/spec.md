# mcp-http-server Specification

## Purpose
TBD - created by archiving change add-mcp-server. Update Purpose after archive.
## Requirements
### Requirement: Native MCP Streamable HTTP endpoints
Android、Desktop、iOS 及连接 Rust Headless 的 Web 客户端 SHALL 通过独立监听提供 MCP，默认公共端口为 `52137`。默认仅监听回环地址，本机允许 HTTP 和 HTTPS。用户启用局域网访问时才绑定可用的局域网接口，非回环访问 SHALL 仅接受 HTTPS，使用现有设备 TLS 身份。`/mcp` 提供有状态 Streamable HTTP，`/mcp/stateless` 仅接受无状态 POST，不提供 stdio。

#### Scenario: LAN client connects to stateful endpoint
- **WHEN** LAN access is enabled and an authenticated LAN client sends a valid MCP `initialize` request to `/mcp`
- **THEN** the server returns a negotiated MCP initialize result and an `Mcp-Session-Id`
- **AND** subsequent POST, GET/SSE, and DELETE requests using that session ID follow Streamable HTTP semantics

#### Scenario: Stateless client connects
- **WHEN** an authenticated client sends a valid JSON-RPC request to `/mcp/stateless`
- **THEN** the server processes that request without creating or requiring an MCP session
- **AND** GET or DELETE on `/mcp/stateless` returns Method Not Allowed

#### Scenario: Unsupported platform opens MCP settings
- **WHEN** the MCP management screen is opened on standalone JS or Wasm that is not attached to a headless runtime
- **THEN** the screen reports that inbound MCP serving is unavailable on that platform
- **AND** it does not attempt to start a listener

#### Scenario: Headless runtime serves MCP without a window
- **WHEN** 已登录的 Web 会话在 Rust 宿主上启用 MCP 并开启局域网访问
- **THEN** 宿主在配置端口监听，已认证的局域网客户端可调用 `/mcp`，宿主无需桌面窗口
- **AND** 会话退出或租约失效后释放其监听器，单独启动宿主不承诺可接收新 MCP 请求

#### Scenario: 软件运行且主窗口已隐藏
- **WHEN** 桌面端已启用 MCP，用户将主窗口隐藏到托盘，AI 请求创建已获授权的任务
- **THEN** 返回操作结果或跟踪标识，主窗口不弹出、不切页，当前文件选择不改变
- **AND** 退出软件或关闭监听后不再接收新请求，不由外部工具自动拉起应用

#### Scenario: 移动端进入后台
- **WHEN** Android 或 iOS 生命周期令 MCP 监听停止
- **THEN** 不承诺继续接收新请求，恢复前台后按设置恢复监听，任务状态按原业务恢复能力核实

### Requirement: MCP protocol and session lifecycle
The server SHALL accept MCP protocol versions `2025-06-18` and `2025-11-25`, SHALL negotiate the newest mutually supported version during initialization, and SHALL implement `initialize`, initialized notifications, `ping`, `tools/list`, and `tools/call`. Stateful sessions SHALL expire after 30 minutes of inactivity, SHALL be removable through DELETE `/mcp`, and SHALL support an authenticated GET SSE stream. The server SHALL cap active sessions at 32 per Token and SHALL return structured JSON-RPC errors for invalid methods, parameters, sessions, and tools.

#### Scenario: Protocol version is negotiated
- **WHEN** a client initializes with a supported protocol version
- **THEN** the server returns that version or the newest mutually supported version
- **AND** later stateful requests must carry the negotiated version and session ID

#### Scenario: Session expires
- **WHEN** a stateful session has been idle for more than 30 minutes
- **THEN** the server removes the session and closes its SSE stream
- **AND** a later request with that session ID receives a session-not-found response

#### Scenario: Invalid JSON-RPC request
- **WHEN** an authenticated client sends malformed JSON-RPC or invalid tool arguments
- **THEN** the server returns the applicable JSON-RPC error without invoking business logic

### Requirement: Bearer Token authentication and scopes
每个 MCP 请求 SHALL 提供 `Authorization: Bearer <token>`。令牌由查询标识和 256 位随机秘密组成，秘密只持久化 SHA-256 哈希并以恒定时间比较。每枚令牌 SHALL 有名称、启用状态、创建时间、最近使用时间和可选权限。保留原有权限 `bookmarks.read`、`bookmarks.write`、`favorites.read`、`favorites.write`、`recents.read`、`recents.write`、`tasks.read`、`tasks.control`、`devices.read`、`devices.connect`、`networks.read`、`networks.connect`、`sync.read`、`sync.run`、`files.read`、`files.write` 和 `files.share`。

#### Scenario: Missing or invalid Token
- **WHEN** a request omits the Bearer Token, supplies an unknown Token, or supplies a disabled Token
- **THEN** the server returns HTTP 401 with a Bearer challenge
- **AND** no MCP method or business operation runs

#### Scenario: Token lacks tool scope
- **WHEN** an authenticated Token requests a tool for which it lacks the required scope
- **THEN** `tools/list` omits that tool
- **AND** a direct `tools/call` attempt returns a structured forbidden error without invoking the tool

#### Scenario: Token is created
- **WHEN** the user creates a Token with a name and at least one scope
- **THEN** the UI displays the complete Token exactly once for copying
- **AND** only the lookup identifier, secret hash, metadata, scopes and non-secret policy references are persisted

### Requirement: MCP LAN and Origin protection
管理页 SHALL 只展示实际监听的地址，只有开启局域网访问时才列出非回环地址，优先展示 HTTPS，明确警告明文 HTTP 可向局域网观察者暴露令牌和文件参数。无 `Origin` 的请求通过 Host 校验后可继续，有 `Origin` 时仅允许回环来源。管理页不得开放 Origin 白名单配置。Host 和 Origin 校验 SHALL 防止通过 DNS 重绑定访问未公布的主机。

#### Scenario: LAN addresses are displayed
- **WHEN** LAN access is enabled and the service is running with one or more active non-loopback interfaces
- **THEN** 两个 MCP 端点的局域网地址仅列出 HTTPS，回环地址优先展示 HTTPS
- **AND** 局域网明文 HTTP 连接在进入认证和工具处理前被拒绝

#### Scenario: Browser Origin is rejected
- **WHEN** a request includes an Origin that is not loopback
- **THEN** the server rejects the request before Token or tool processing

#### Scenario: 默认仅在本机监听
- **WHEN** 用户没有启用局域网访问
- **THEN** 仅回环地址可用，管理页不展示未监听的局域网地址

### Requirement: MCP management entry and lifecycle
工具箱 SHALL 提供 Material 3 风格的 MCP 管理入口，展示启用、运行及错误状态，支持启停、查看地址、设置公共端口和创建、编辑、停用、删除令牌。应用端口或其他影响监听的变更时 SHALL 重启对应监听，保持无关分享服务运行。已连接 Headless 的 Web 管理页控制宿主监听，不得误报为独立 JS 或 Wasm 平台不支持。

#### Scenario: Enable MCP service
- **WHEN** the user enables MCP on a supported native platform or from an attached Web session
- **THEN** the independent MCP listener starts on the configured port and the interfaces allowed by the LAN setting
- **AND** the screen reflects running state or an actionable startup error

#### Scenario: Change MCP port
- **WHEN** the user saves a valid port different from the running port
- **THEN** the service restarts on the new port
- **AND** the advertised URLs update without changing the device API port

#### Scenario: Attached Web does not start a browser MCP listener
- **WHEN** an attached Web user enables MCP
- **THEN** the headless runtime starts or keeps the MCP listener
- **AND** the browser itself does not bind port `52137`

### Requirement: 扩展权限须显式启用
系统 SHALL 为新增工具分配独立可选择的权限，按功能区分读取、管理和执行。既有令牌及其旧版预设 SHALL 只保留已保存的权限和原工具行为，升级、轮换和编辑无关属性不得自动取得任何新增工具。用户 SHALL 能识别尚未限定资源的旧授权，并主动缩小范围。新授权不得因新增工具或设置而自动扩大。

#### Scenario: 旧管理员令牌升级
- **WHEN** 升级前已勾选全部旧权限的令牌再次列出工具
- **THEN** 它仍可按原授权运行已有同步，无法创建同步、更改高级设置或安装插件，直到用户显式授权

#### Scenario: 新令牌的独立权限
- **WHEN** 用户只开放下载队列读取
- **THEN** AI 能查询授权内下载，看不到创建和控制工具，直接调用也被拒绝

### Requirement: 两种端点对每次调用采用当前授权
`/mcp` 与 `/mcp/stateless` SHALL 将每次认证的调用者身份及有效委托用于工具发现、参数校验后的业务授权和执行。相同权限类别的不同令牌不共享委托。会话、批处理、旧工具别名和缓存的工具列表 MUST NOT 固定已失效的权限。令牌秘密不得传给业务工具。

#### Scenario: 会话不延长授权
- **WHEN** 用户收窄授权后，客户端在已有会话和无状态批次中再次调用原操作
- **THEN** 两种请求均按最新范围逐项处理，禁用或已轮换的旧令牌收到 HTTP 401，不执行任何业务操作
