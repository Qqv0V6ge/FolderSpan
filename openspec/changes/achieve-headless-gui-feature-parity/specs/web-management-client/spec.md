## MODIFIED Requirements

### Requirement: Attached versus standalone mode
同一份 Web SHALL 能作为独立客户端连接任意已启用管理接口、浏览器可达且协议兼容的 headless runtime；用户输入地址与有效凭据即可连接，SHALL NOT 要求同源部署、目标预登记 Web 来源、重新构建前端，或由另一 runtime 先发现/连接该设备。页面从 runtime A 加载 SHALL NOT 限制其连接 B 或 C，所有管理通信 SHALL 从浏览器直达所选目标。首次打开手动连接入口且没有已选目标时，默认主机/端口 SHALL 为 `127.0.0.1:12043`；用户 SHALL 能修改 IPv4、IPv6、域名、端口和 HTTP/HTTPS。runtime 托管页面 SHALL 通过当前来源的 bootstrap 自动选择该实际来源作为初始目标，但始终提供切换入口。独立部署的 Web 在用户未选择 runtime 时 SHALL 直接显示“登录 FolderSpan”及默认目标地址，SHALL NOT 提供 standalone 内存盘模式；地址输入、目标切换与密钥登录 SHALL 使用同一界面，不另开目标弹窗；显式选择目标后 SHALL 使用该目标的 bootstrap、鉴权、WebSocket 和文件 API。显式连接失败 SHALL 保持连接错误状态，不静默进入 standalone。

#### Scenario: Runtime-hosted page is attached
- **WHEN** 用户通过 runtime 打印的局域网 Web 地址打开页面
- **THEN** 页面探测当前来源的 bootstrap，并将该实际地址作为连接目标
- **AND** 不把连接目标改为访问者设备上的 `127.0.0.1`

#### Scenario: CDN or dev-server page requires runtime login
- **WHEN** 页面来源没有 runtime bootstrap，且用户尚未选择远程 runtime
- **THEN** Web 显示“登录 FolderSpan”，默认地址为 `127.0.0.1:12043`，用户可直接修改地址并确认切换
- **AND** 不自动向默认回环地址发送管理登录或业务请求

#### Scenario: User selects another runtime IP
- **WHEN** 用户打开连接入口，将默认 `127.0.0.1:12043` 改为可达的其他 IP 和端口并登录
- **THEN** Web 连接所选 runtime，所有业务命令和文件内容请求使用同一目标
- **AND** 不要求重新构建 Web 或把页面部署到该 IP

#### Scenario: One independent Web connects to previously unknown headless instances
- **WHEN** Web 部署于独立站点 C，两个可达且兼容的 headless A/B 均使用默认跨源策略且未登记 C
- **AND** 用户先输入 A 的地址和凭据，再切换到 B 并使用 B 的凭据登录
- **THEN** 同一份 Web 均可完成各目标的登录、状态推送、管理操作与文件内容传输
- **AND** 无需修改 A/B 的 Web 来源配置、前端构建或建立 A 与 B 的设备连接

#### Scenario: Runtime-hosted Web can select another headless
- **WHEN** 用户从 headless A 加载 Web 后选择可达且兼容的 headless B 并登录
- **THEN** 浏览器的管理连接和文件请求直接发往 B
- **AND** 已加载页面对 B 的操作不依赖 A 转发或 A 的登录状态

### Requirement: Attached device controls use runtime state
Attached Web SHALL display runtime discovery and connection snapshots in the existing device controls. It SHALL forward manual address connection, discovered-device connection, disconnection, and pending-request decisions to the selected runtime, without starting browser discovery or device sessions.

#### Scenario: User connects a discovered device
- **WHEN** an attached user connects a device shown in the runtime snapshot
- **THEN** the selected runtime establishes the connection
- **AND** the browser can browse its roots and directory listings through that runtime

#### Scenario: Incoming connection needs authorization
- **WHEN** the runtime reports a pending connection request
- **THEN** the browser offers the runtime's roles for explicit selection before approval
- **AND** rejection requires no role selection

#### Scenario: Runtime session becomes unavailable
- **WHEN** 管理连接中断或会话过期
- **THEN** 浏览器不再把旧设备连接/请求当作可操作的实时状态
- **AND** 暂时断线进入重连，会话失效进入登录

## ADDED Requirements

### Requirement: Runtime selection isolates connections credentials and state
Web SHALL 提供可见的当前 runtime 地址及切换入口，并统一从选定地址构造 HTTP 和 WS/WSS URL。连接地址 SHALL 校验协议、主机与端口，禁止内嵌凭据，允许只记住非敏感的最近成功地址。目标切换 SHALL 先确认未保存编辑的处理，再停止旧连接/重连任务、终止旧 HTTP 读写并清除旧目标的令牌、领域状态、待审批与内容缓存引用；旧响应 SHALL NOT 更新新目标页面。旧实例已接受的后台任务 SHALL 按其原规则继续，不因切换自动取消。新目标 SHALL 独立认证，凭据 SHALL NOT 自动发送给其他目标或跨目标重定向。

#### Scenario: Switch while an old request is in flight
- **WHEN** 用户从 runtime A 切换到 B，而 A 的文件列表或请求结果尚未返回
- **THEN** B 独立登录和同步，A 的后到结果被忽略
- **AND** A 的令牌、路径、设备和任务标识不用于 B

#### Scenario: Enter an invalid or blocked address
- **WHEN** 输入无效 URL，或浏览器因 TLS、跨域/混合内容或网络权限限制而拒绝连接
- **THEN** 页面保留可编辑目标并显示可采取的连接指引，不宣称已连接
- **AND** 不静默改连回环地址、其他实例或浏览器内存盘

### Requirement: Attached Web uses one live state connection per client
每个已登录 attached 页面 SHALL 通过所选 runtime 的 WebSocket + protobuf 执行业务查询/命令并接收状态；初始基线同步成功后才显示实时业务状态并允许写入。连接存续期间 SHALL 通过更新消息或按需失效刷新维持状态，不运行固定周期的 HTTP 会话/目录轮询。多个标签页 SHALL 保持独立导航，共享同一目标的 runtime 领域数据。HTTP SHALL 用于 bootstrap、登录/登出、静态资源和文件内容传输；WebSocket 不可用时 SHALL 显示连接问题而不切换旧轮询或本地业务执行。

#### Scenario: Idle page has no snapshot polling
- **WHEN** 已同步页面保持空闲且 runtime 没有相关业务状态变化
- **THEN** 页面只保留必要的心跳/连接控制流量
- **AND** 不每隔固定时间重取整份快照或目录

#### Scenario: Large upload leaves controls responsive
- **WHEN** 用户通过 HTTP 上传大文件且另一任务的进度或审批状态变化
- **THEN** 页面继续经 WebSocket 接收状态并能提交控制操作
- **AND** 文件正文不占用 WebSocket 控制队列

### Requirement: Reconnection restores a fresh state baseline
暂时断线时客户端 SHALL 显示重连状态、暂停业务写入并按有上限的退避间隔重连；恢复页面可见性后 SHALL 检查连接有效性。会话已失效 SHALL 转到登录。重连成功 SHALL 获取新的权威基线，再恢复状态更新与操作；客户端 SHALL 按序应用消息、确认已应用进度，并忽略旧连接回调。未确认命令 SHALL 标记结果待确认并查询实际状态，SHALL NOT 自动重发写入或陈旧审批。

#### Scenario: Old connection delivers a late callback
- **WHEN** 新连接已恢复状态而旧连接的回调稍后到达
- **THEN** 客户端忽略旧回调，保持新基线

#### Scenario: Background tab returns after timeout
- **WHEN** 浏览器后台暂停导致心跳超时，用户随后回到页面
- **THEN** 页面检查会话并重新建立连接和状态基线
- **AND** 不把断线期间的旧设备连接或待审批信息当作当前状态

### Requirement: All applicable GUI actions use the attached runtime
Attached Web SHALL 在现有导航、页面和上下文菜单中提供功能对等基线要求的业务动作，并将查询、修改和后台工作交给 runtime。页面渲染 SHALL 使用 runtime 的权威数据；浏览器只保存临时表单、选择、视口与会话导航。可复用 GUI 的纯展示和本地计算，但涉及宿主文件、配置、身份和任务的动作 SHALL NOT 写入浏览器业务数据库、访问内存 Local 或启动独立业务服务。

#### Scenario: Add a bookmark from its existing page
- **WHEN** attached 用户在书签页面保存有效条目
- **THEN** 页面等待 runtime 确认并展示其权威结果
- **AND** 刷新或换浏览器后加载同一作用域中的记录

#### Scenario: Runtime is unavailable during a save
- **WHEN** 保存网盘或设置时 runtime 不可达
- **THEN** 页面明确显示失败或待确认状态，并保留可重试的非敏感草稿
- **AND** 不以浏览器本地保存作为操作成功

### Requirement: Settings round trips do not cause feedback writes
Attached Web 的业务设置变更 SHALL 提交给 runtime，接收快照 SHALL 更新界面但不重新提交相同设置。保存失败 SHALL 恢复权威值或明确保留未保存状态。主题和语言 SHALL 在成功写入后同步到其他浏览器；页面断点、临时选择和未提交草稿 SHALL 保持会话独立。

#### Scenario: Theme changes in another browser
- **WHEN** 浏览器 A 修改主题并由 runtime 成功保存
- **THEN** 浏览器 B 应用新主题
- **AND** B 不因应用快照触发第二次保存

### Requirement: File content consumers use authenticated host access
Attached Web 的编辑器、预览、缩略图、分析、下载和上传 SHALL 使用明确端点的受鉴权 runtime 内容通路，并呈现能力限制、进度、取消、失败及来源变更。浏览器 SHALL NOT 将宿主路径解释为自身文件路径，也 SHALL NOT 将原始内容放入业务状态快照或持久化缓存来绕过登录。

#### Scenario: Open a network file in the editor
- **WHEN** 用户从网盘列表打开 GUI 支持编辑的文件
- **THEN** 编辑器经 runtime 加载内容，保存遵循网盘原有编辑能力
- **AND** 缺少浏览器原生网盘实现或密码不影响该 runtime 操作

### Requirement: Action state is visible and safe across reconnects
每项业务动作 SHALL 展示可辨识的提交中、已接受/运行中、成功、失败或结果待确认状态。API 错误 SHALL 呈现到发起操作的页面或既有通知入口；重复点击 SHALL NOT 绕过领域互斥。会话过期或 runtime 重启后 SHALL 停止业务写入、清除敏感展示与待审批操作，并在重新认证后重新查询权威状态，不重放陈旧决定或非幂等命令。

#### Scenario: Device request expires while a dialog is open
- **WHEN** 用户仍在授权对话框中而 runtime 已结束该请求
- **THEN** 页面更新为已处理或已过期，不能继续提交旧决定

#### Scenario: Long task survives reconnect
- **WHEN** 已接受的任务执行中浏览器断线后重新登录
- **THEN** 页面从 runtime 恢复任务进度与可用控制
- **AND** 不创建一份新的同名任务

### Requirement: Platform substitutes remain usable through existing navigation
Attached Web SHALL 为 GUI 的平台交互提供明确的浏览器选取/上传、下载/预览、用户触发剪贴板和应用内通知流程；对浏览器权限不足或原生能力不适用 SHALL 给出可执行替代。替代入口 SHALL 保持键盘操作、可访问名称、必要确认及既有响应式布局。纯桌面展示设置 SHALL 清楚说明作用范围，不得假装已改变 headless 运行行为。

#### Scenario: System share cannot be invoked
- **WHEN** 浏览器不支持 GUI 对应的系统分享动作
- **THEN** 用户仍可使用既有分享链接或下载流程完成可用的交付目标
- **AND** 页面明确说明接收目标及权限限制

### Requirement: Web requires a runtime while native clients retain their ownership
Web SHALL 在展示业务界面之前进入 attached 模式；没有登录、连接失败或目标地址无效 SHALL 保留可编辑的登录界面，SHALL NOT 回退浏览器本地业务。Desktop 和移动端 SHALL 保留直接调用领域服务及原生平台交互。

#### Scenario: Legacy standalone preference cannot bypass login
- **WHEN** 浏览器会话存储保留旧版 standalone 使用的空目标地址
- **THEN** 页面按未选择目标处理，仍显示 runtime 登录界面
- **AND** 不恢复内存盘或本地任务执行

#### Scenario: Switching target shares the login interface
- **WHEN** 用户在登录界面或从三点菜单打开的同一界面编辑地址
- **THEN** 原密钥输入立即清空，用户在此确认切换后使用新目标密钥登录
- **AND** 不打开额外的目标选择弹窗
