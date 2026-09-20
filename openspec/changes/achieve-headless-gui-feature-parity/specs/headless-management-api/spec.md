## MODIFIED Requirements

### Requirement: Web UI authentication is required on every non-loopback request
所有管理业务请求，无论客户端来自回环还是非回环地址，SHALL 具有显式提交的有效 Web UI 会话令牌；同源与跨源请求均 SHALL NOT 仅凭 cookie 或浏览器自动附带的认证信息获得授权，登出也 SHALL 要求显式令牌。静态资源、无业务状态的 bootstrap/登录入口和有效 Web 来源的 CORS 预检 MAY 在登录前访问；通过 Host/Origin 格式校验的 WebSocket MAY 先 Upgrade，但 SHALL 在首消息认证成功前拒绝业务访问。上述例外 SHALL NOT 返回领域状态或执行文件、设置、任务操作。Web UI 凭据 SHALL 独立于 MCP Bearer token 和文件分享密钥，完整密钥 SHALL 仅在创建或轮换时最多显示一次，持久化 SHALL 只保存其哈希。

#### Scenario: LAN request without session is rejected
- **WHEN** 非回环客户端在无有效会话时请求受保护的 HTTP 管理 API
- **THEN** 服务端返回 HTTP 401
- **AND** 不执行文件、设置或任务操作

#### Scenario: Static assets remain loadable
- **WHEN** 局域网浏览器未登录时请求 `/`
- **THEN** 服务端返回 Web 页面及登录所需的非敏感信息
- **AND** 页面在完成登录与连接认证前不能访问管理业务

#### Scenario: MCP token cannot open the Web UI session
- **WHEN** 客户端使用有效 MCP Bearer token 作为 Web UI 凭据
- **THEN** 登录失败且不创建 Web UI 会话

#### Scenario: Cookies alone never authorize management
- **WHEN** 浏览器仅附带旧会话 cookie，而未显式提交会话令牌，尝试文件操作、登出或 WebSocket 业务访问
- **THEN** 服务端拒绝受保护的 HTTP 请求或关闭未认证的 WebSocket
- **AND** 不返回领域状态、不执行业务动作，也不使已有会话退出

### Requirement: Login creates a per-browser session
成功登录 SHALL 创建服务端 Web UI 会话，并返回可用于 HTTP header 与 WebSocket 首消息认证的会话令牌。无效凭据 SHALL 返回 HTTP 401，且不区分用户名或密钥错误。会话 SHALL 在退出时或连续 12 小时无有效业务活动后过期；心跳、状态推送和应用确认 SHALL NOT 续期。服务端 SHALL 限制最多 16 个并发 Web UI 会话。

#### Scenario: Valid login opens a session
- **WHEN** 浏览器提交正确 Web UI 凭据
- **THEN** 服务端创建会话并返回令牌
- **AND** 后续携带令牌的 HTTP 请求和认证成功的 WebSocket 业务消息可以执行

#### Scenario: Idle session expires
- **WHEN** 会话超过 12 小时无有效业务活动，即使仍有心跳或状态推送
- **THEN** 受保护的 HTTP 请求返回 401，关联 WebSocket 关闭
- **AND** 客户端需要重新登录

#### Scenario: Session cap is enforced
- **WHEN** 已有 16 个活动 Web UI 会话，另一个浏览器使用有效凭据登录
- **THEN** 服务端拒绝创建新会话
- **AND** 现有会话仍可使用

### Requirement: Intent and snapshot session
登录后，每个 attached 客户端 SHALL 使用所选 runtime 的 WebSocket 连接，通过 protobuf 二进制消息发送业务查询/命令、导航与选择，并接收请求结果、初始快照及后续状态变化。Web 与 runtime SHALL 支持不同 IP/域名部署，且无需预先登记前端来源。HTTP SHALL 保留 bootstrap、登录/登出、静态资源和受鉴权文件内容传输；旧 HTTP 会话 GET/POST SHALL 返回明确的协议升级错误且不得执行写入，客户端 SHALL NOT 使用周期轮询代替状态推送。服务端 SHALL 分离共享领域状态与每个客户端的导航/选择，即使多个标签页使用同一管理会话也不得串用界面状态。浏览器 SHALL NOT 成为数据库、设置、任务执行器或宿主文件系统的权威来源。每个命令 SHALL 返回可归因的成功或失败，长任务 SHALL 先返回实际任务/操作标识。乱序结果 SHALL NOT 覆盖更新状态，未知或被拒绝命令 SHALL NOT 返回成功快照。

#### Scenario: Two browsers share task state
- **WHEN** browser A starts a copy task through an intent
- **THEN** browser B receives an updated task snapshot from the runtime
- **AND** the task executor runs only on the runtime

#### Scenario: Navigation stays per session
- **WHEN** browser A navigates into a directory
- **THEN** browser B's current path does not change
- **AND** both browsers still see the same shared task list

#### Scenario: Intent without a session is rejected
- **WHEN** a client sends an intent on a closed or unknown session
- **THEN** the server closes or refuses the channel
- **AND** no domain mutation occurs

#### Scenario: Action failure is attributable
- **WHEN** a rename, settings save or task submission fails
- **THEN** its response identifies the request and a stable error code
- **AND** the client can show failure for that action without reporting success

#### Scenario: State changes arrive without polling
- **WHEN** runtime 的任务进度、设备状态、消息或待审批请求发生变化
- **THEN** 已连接客户端经 WebSocket 获得对应状态更新
- **AND** 不需要等待下一轮 HTTP 快照或目录轮询

#### Scenario: Old HTTP command cannot mutate state
- **WHEN** 旧客户端向会话路径发送普通 HTTP POST 业务命令
- **THEN** 服务端返回明确的升级错误
- **AND** 不执行该业务命令

### Requirement: File bytes use authenticated streaming
Listing, metadata, create, rename, delete, copy, and move SHALL use authenticated management commands and query results. File content download and upload SHALL use authenticated HTTP range or bounded streaming transfers on the management listener, SHALL NOT use MCP's 4 MiB JSON read cap, and SHALL NOT embed unbounded file bytes in snapshot messages. Content access SHALL explicitly identify Local, Device, Share or Network endpoints and enforce their capabilities, current permissions and path boundaries. Upload of a browser-picked local file SHALL create or overwrite the explicitly selected runtime target under the chosen conflict policy. Editing SHALL preserve existing version checks and safe write/cancel behavior; previews and thumbnails SHALL require the same management authorization as original content.

#### Scenario: Large file download streams
- **WHEN** an authenticated session requests download of a host file larger than 4 MiB
- **THEN** the server streams the bytes over the management HTTP listener
- **AND** the transfer is not rejected for exceeding the MCP read cap

#### Scenario: Snapshot does not contain file payloads
- **WHEN** the server publishes a directory listing snapshot
- **THEN** the message includes names, sizes, and types
- **AND** it does not include file contents

#### Scenario: Browser upload writes the host disk
- **WHEN** an attached browser uploads a file to the current Local directory
- **THEN** the bytes are stored on the runtime host at that directory
- **AND** a later listing snapshot shows the new entry

#### Scenario: Remote preview and expired authorization
- **WHEN** a browser requests part of a connected remote file for preview
- **THEN** the runtime reads that endpoint under its current access rights
- **AND** a later request after management session expiry is refused even if the URL was previously usable

#### Scenario: Cancel or conflict preserves existing content
- **WHEN** an edit conflicts with a changed source or a replacement upload is canceled
- **THEN** the runtime reports the failure and follows the endpoint's existing safe-write guarantees
- **AND** it does not claim successful save or silently choose another endpoint

### Requirement: Host and Origin protection for LAN browsers
runtime SHALL 默认接受任意有效 HTTP/HTTPS Web 来源发起的连接，SHALL NOT 要求来源与 runtime 同源或提前加入允许列表。HTTP 管理 API SHALL 提供不依赖浏览器自动凭据的跨源访问，覆盖 bootstrap、登录/登出、文件读写、错误响应和受限 OPTIONS 预检，并允许所需会话/范围请求头及暴露内容范围响应头；SHALL NOT 启用跨源 cookie 授权。预检 SHALL NOT 执行业务动作或要求先持有登录会话，实际业务访问 SHALL 独立校验显式令牌。WebSocket Upgrade SHALL 校验 Origin 的格式与 HTTP/HTTPS 协议而不匹配来源白名单，业务访问 SHALL 依赖首消息认证。带有 `null`、畸形或非 HTTP/HTTPS Origin 的请求 SHALL 被拒绝；无 Origin 的非浏览器请求 SHALL 仍满足 Host 校验与显式认证。所有请求 SHALL 校验目标 Host 为回环、实际接口地址或显式广告主机，保持 DNS rebinding 防护。HTTP SHALL 保留明文风险提示，HTTPS 优先；浏览器限制 SHALL NOT 通过禁用校验来绕过。

#### Scenario: Matching LAN Origin is accepted
- **WHEN** 局域网浏览器的 Origin 匹配 runtime 广告的 Web UI 来源
- **THEN** Origin 校验通过
- **AND** 业务操作仍需要有效管理会话

#### Scenario: Unregistered Web Origin can authenticate
- **WHEN** 来自未登记的有效 HTTP/HTTPS 来源的 Web 使用正确凭据请求登录
- **THEN** 默认配置的 runtime 允许跨源登录和后续显式认证的管理访问
- **AND** 缺少凭据或令牌的业务请求仍被拒绝

#### Scenario: Invalid Origin is rejected
- **WHEN** 请求携带 `null`、畸形或非 HTTP/HTTPS Origin
- **THEN** 服务端拒绝请求且不执行任何业务动作

#### Scenario: Unadvertised Host is rejected
- **WHEN** 目标 Host 不是回环、实际接口地址或显式广告主机
- **THEN** 服务端拒绝请求且不执行文件操作

#### Scenario: Separately hosted Web completes authenticated transfers
- **WHEN** 独立部署的 Web 来源未在目标 runtime 登记，用户输入其 IP 或域名及有效凭据
- **THEN** bootstrap、登录、必要预检、WebSocket 会话及 HTTP 文件范围读写均可使用该目标
- **AND** 不需要第三方 cookie、来源配置或由托管 Web 的服务器代理请求

## ADDED Requirements

### Requirement: WebSocket connections enforce management authentication throughout their lifetime
WebSocket Upgrade SHALL 校验 Host 及 Origin 格式，不要求预登记有效 Web 来源；连接建立后的首个应用消息 SHALL 使用目标 runtime 登录返回的会话令牌完成认证，在认证成功前 SHALL NOT 发送业务状态、建立业务订阅或接受业务命令。未认证连接 SHALL 有严格的认证超时、消息大小和数量限制。浏览器 SHALL 将令牌保存在当前目标的页面内存，HTTP 使用专用会话 header，WebSocket 使用认证消息；服务端 SHALL NOT 使用握手 cookie 替代首消息认证，客户端 SHALL NOT 把密钥/令牌放入 URL。HTTPS 页面 SHALL 使用 HTTPS/WSS 目标且不自动降级明文。会话退出、撤销或到期 SHALL 关闭关联连接并拒绝后续业务消息；连接存在或心跳本身 SHALL NOT 无限续期管理会话。心跳超时 SHALL 释放失活连接及其订阅，但 SHALL NOT 取消已接受的后台任务。

#### Scenario: Invalid handshake reveals no state
- **WHEN** 客户端使用非法 Host 或无效 Origin 请求 WebSocket Upgrade
- **THEN** 服务端拒绝握手，不创建业务订阅或返回领域快照

#### Scenario: Socket without valid authentication cannot act
- **WHEN** Host 和 Origin 格式校验已通过，但客户端提交无效认证、超时未认证或先发送业务命令
- **THEN** 服务端关闭连接，不返回领域状态或执行业务动作

#### Scenario: Logout closes live sockets
- **WHEN** 一个管理会话退出或到期，而该会话仍有 WebSocket 连接
- **THEN** 服务端停止这些连接的推送并关闭连接
- **AND** 已保存的任务继续按既有后台规则运行

### Requirement: Initial snapshots and subsequent updates form a consistent state stream
连接建立或重新同步时，服务端 SHALL 提供带基线标识的初始权威状态；后续消息 SHALL 按序描述变化的领域或实体，也可使某个分页查询失效并要求按需重取。初始快照与订阅切换期间发生的变化 SHALL NOT 丢失。客户端 SHALL 拒绝旧连接、过期基线或重复更新覆盖新状态；检测到缺口时 SHALL 重新获取权威状态，而不是继续应用缺失基线的更新。断线重连 SHALL 支持全量重新同步，不要求持久化事件重放日志。

#### Scenario: Mutation occurs during initial synchronization
- **WHEN** 新连接获取初始状态的同时 runtime 更新了某任务
- **THEN** 客户端最终获得包含该变更的一致状态
- **AND** 该任务不会永久停留在初始旧值

#### Scenario: Reconnect after missed changes
- **WHEN** 客户端断线期间有多个状态变更，随后重新连接
- **THEN** 客户端以新的权威基线恢复并处理后续更新
- **AND** 不自动重发断线前未确认的写命令

### Requirement: WebSocket traffic has bounded resource use
通信双方 SHALL 对重组后的消息大小、待处理命令和发送队列设置可测试的有限上限；服务端 SHALL 限制每个连接未被客户端应用确认的消息量，避免仅凭网络已发送就无限推送。高频可替换状态 SHALL 合并或节流；业务命令结果、审批决定 SHALL NOT 被静默丢弃。超过上限且无法安全继续时 SHALL 明确拒绝或关闭慢连接并允许重新同步；一个慢连接 SHALL NOT 阻塞其他客户端或 runtime 任务。大文件正文 SHALL 继续通过 HTTP 内容通路传输，不进入控制消息队列。

#### Scenario: Slow browser cannot grow queues indefinitely
- **WHEN** 浏览器应用状态的速度持续低于 runtime 产生更新的速度
- **THEN** 服务端合并允许替换的进度状态，限制未确认数据量，必要时关闭该连接
- **AND** 其他客户端继续获得状态且任务正常执行

#### Scenario: Oversized fragmented message is refused
- **WHEN** 客户端发送分片后总大小超过限制的命令
- **THEN** 服务端在有界资源内拒绝或关闭连接
- **AND** 不执行部分命令

### Requirement: Management commands cover the GUI business domains
管理 API SHALL 为功能对等基线中的文件及内容工具、网盘、书签/收藏/最近/过滤、任务及同步、设备/角色/权限/消息/WebRTC、分享/审批/历史、设置/MCP、通知/诊断/维护与已启用账号功能提供查询和动作。每项 SHALL 调用 runtime 的权威业务能力，保留原有校验、端点限制、冲突选择和持久化语义。长列表和运行明细 SHALL 支持有界分页或按需查询，不在每次推送中完整重传全部历史。

#### Scenario: Network configuration is shared
- **WHEN** 有效会话新增或编辑一项持久化网盘配置
- **THEN** runtime 保存并返回权威条目标识，其他会话能查询更新
- **AND** 操作不是仅修改提交者的浏览器数据库

#### Scenario: Unknown operation is refused
- **WHEN** 会话提交未知动作、不支持的设置键或无效端点
- **THEN** API 返回明确的错误且不执行任何替代操作

### Requirement: Concurrent decisions and edits preserve domain guarantees
管理 API SHALL 绑定审批的当前请求身份和有效期，对陈旧、重复或已结束的决定返回明确结果；重复决定 SHALL NOT 再次执行。编辑和任务触发 SHALL 复用领域层的冲突检测和运行互斥。客户端 SHALL 能区分请求已接受、操作完成、冲突与结果未知；连接中断后 SHALL NOT 自动重放未确认的非幂等业务命令。

#### Scenario: Two operators decide one request
- **WHEN** 两个浏览器对同一待处理设备、分享或主机密钥请求同时决定
- **THEN** 最多一个当前有效决定生效，另一方得到已处理或已过期结果
- **AND** 所有浏览器最终看到同一状态

#### Scenario: Connection is lost after submission
- **WHEN** 创建同步任务或发起文件操作后响应丢失
- **THEN** 客户端先查询权威状态或显示结果待确认
- **AND** 不因重连自动创建重复操作

### Requirement: Privileged data remains within its intended boundary
普通快照、查询、错误与日志 SHALL NOT 返回网盘密码、账号令牌、设备凭据或已有管理密钥。凭据修改 SHALL 区分保持、替换和清除；GUI 本来提供的显式凭据显示、分享链接生成或密钥创建/轮换 SHALL 使用单独授权动作及原有确认规则，仅向发起会话返回所需结果。业务账号退出、管理会话退出和数据清理 SHALL 维持明确且不同的影响范围。

#### Scenario: Read a settings snapshot
- **WHEN** 浏览器查询完整可管理设置
- **THEN** 敏感项只返回配置状态或脱敏信息
- **AND** 非敏感字段编辑不清空未提供的新凭据

### Requirement: Protocol compatibility is explicit
管理协议 SHALL 保留已发布字段的含义和编号，并向客户端提供协议版本及宿主能力信息。客户端/服务端不兼容、可选构建功能缺失和宿主平台限制 SHALL 返回明确状态，SHALL NOT 回退到浏览器本地执行。能力信息 SHALL NOT 将尚未实现的对等业务当作验收豁免。

#### Scenario: Cached Web client is incompatible
- **WHEN** runtime 更新后旧浏览器资源不支持当前命令契约
- **THEN** UI 能提示刷新或版本不兼容
- **AND** 不会把未知命令作为成功处理
