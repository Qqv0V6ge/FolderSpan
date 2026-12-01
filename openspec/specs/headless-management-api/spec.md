# headless-management-api Specification

## Purpose
定义共享业务经 JS/Wasm actual 调用 JVM 平台实现的WebSocket 管理与有界 HTTP 正文契约，包含鉴权、平台操作、分块数据和监听事件。
## Requirements
### Requirement: Every platform request requires explicit authentication
HTTP 正文操作与登出 SHALL 要求 `X-FolderSpan-WebUi-Session` 显式令牌，包括回环请求；管理 WebSocket SHALL 在首条消息显式认证有效令牌，认证前不得执行平台操作。静态资源、bootstrap、登录及合法预检 MAY 匿名访问。密钥 SHALL 独立于 MCP 和文件分享凭据，仅在生成/轮换时显示，持久化仅保存哈希；凭据 SHALL NOT 放入 URL、日志或错误。

#### Scenario: Cookie alone cannot authorize a write
- **WHEN** 请求没有显式有效令牌，仅有 cookie
- **THEN** 返回 401 且不执行平台操作

### Requirement: Protocol incompatibility is explicit
Web 与 Runtime SHALL 配套发布 WebSocket 管理协议 v4（bootstrap transport 为 websocket）。登录 SHALL 校验版本并返回路径分隔符、根目录、home 和会话缓存路径。旧业务会话、业务命令和快照 SHALL 移除；管理长轮询 SHALL 移除；旧管理入口或版本 SHALL 明确返回不兼容，客户端不得降级到旧协议或本地假成功。

#### Scenario: Old client logs in
- **WHEN** 客户端未提交协议 v4、使用旧 transport 或调用旧会话入口
- **THEN** 服务端返回 426，客户端提示更新 Web 和 Runtime

### Requirement: Host and Origin remain validated
服务端 SHALL 校验 Host 属于回环或广告主机。Headless Runtime 带 Origin 的管理请求 SHALL 默认接受合法的 HTTP/HTTPS 根来源。`FOLDERSPAN_WEB_UI_ALLOWED_ORIGINS` 未设置时 SHALL 使用 `*`；显式配置白名单时 SHALL 仅接受同源和白名单来源，空值 SHALL 仅接受同源。登录、预检、WebSocket 与受保护操作 SHALL 使用同一来源校验。API 的 CORS 来源 SHALL 只回显已获准的 Origin，SHALL NOT 在响应头中使用通配符，并设置 `Vary: Origin`；静态资源及无 Origin 请求 SHALL NOT 返回 CORS 头。跨源访问 SHALL 使用显式令牌并禁止自动重定向传递凭据。HTTPS 页面 SHALL NOT 自动降级到 HTTP。

#### Scenario: Independent Web connects to Runtime
- **WHEN** 未配置来源白名单时，合法 HTTP/HTTPS 来源的独立 Web 向已选择的 Runtime 登录并提交显式令牌
- **THEN** CORS 预检、受保护 HTTP 操作与 WebSocket 连接可用，Host、会话鉴权和路径保护仍适用

#### Scenario: Foreign Web is rejected
- **WHEN** Runtime 已显式配置来源白名单，未列入白名单且不同源的外部页面请求登录、预检或携带有效会话令牌的平台操作
- **THEN** 返回 403，不执行平台操作，也不返回 CORS 允许来源

### Requirement: Platform operations preserve native semantics
平台 API SHALL 按操作显式定义参数与结果，覆盖文件目录、各网盘协议、设备连接与发现、HTTP/分享监听及其他宿主服务；复用已有数据类型，不引入反射 RPC。需要 HTTP 的同步 I/O SHALL 改为 suspend，Flow 保持异步语义，纯路径计算保持同步。平台 API SHALL NOT 接受任务编排、业务 State 或业务快照。

文件路径 SHALL 保留合法文件名中的尾部空白，不得通过裁剪空白改变操作对象；重名改名 SHALL 返回明确冲突及可理解的原因。普通目录列表 SHALL 保留文件夹直接子项数量，递归属性统计和通用目录游标 SHALL 使用轻量元数据，避免为显示数量再次枚举子目录。

#### Scenario: File operation is invoked by shared code
- **WHEN** Web 共享业务调用文件或网盘 actual
- **THEN** actual 经显式 WebSocket 平台命令调用 JVM 平台实现，正文使用有界 HTTP，业务判断和回调继续在 Web 执行

#### Scenario: Filename ends with whitespace
- **WHEN** 同一目录存在名称仅在尾部空白上不同的两个文件，Web 操作其中一个
- **THEN** 读取、写入、删除和重命名仅命中指定文件，新建也保留完整文件名

#### Scenario: Rename destination already exists
- **WHEN** Web 将文件重命名为已有文件的名称
- **THEN** 返回 409 和 conflict，保留文件名已存在的原因，源文件及目标文件内容不变

#### Scenario: Recursive properties skip display counts
- **WHEN** Web 递归统计文件夹属性
- **THEN** 目录批次不为显示数量枚举子目录，普通列表仍显示直接子项数量

### Requirement: Binary ranges and directory batches are bounded
文件正文 SHALL 使用二进制分块/范围传输，单次传输有上限；目录 SHALL 分批返回。权限拒绝、读取错误、取消和进度 SHALL 传递给共享业务。写失败 SHALL NOT 自动重放，也不得回退为浏览器本地写入成功。宿主敏感路径、规范化路径与符号链接边界检查 SHALL 保留。

#### Scenario: Transfer exceeds one chunk
- **WHEN** 文件大于单次 HTTP 上限
- **THEN** 客户端按范围传输并报告进度，校验最终内容，不将完整正文塞入 JSON

#### Scenario: Write loses its response
- **WHEN** 写请求发出后连接中断，结果不能确定
- **THEN** 客户端报告失败或结果不确定，不自动重复写入

#### Scenario: File mutations reject symbolic-link components
- **WHEN** 任一本机文件变更接口的路径包含符号链接组件，包括悬空链接或 `..` 之前的链接
- **THEN** 返回权限拒绝，不修改链接目标
- **AND** 普通路径的追加、多级建目录和幂等目录清理保持可用，清理目录内部的链接不遍历其目标

### Requirement: Long polling delivers bounded platform events
持续监听 SHALL 使用单个认证 WebSocket 和会话所属句柄。回调 SHALL 以事件编号关联回复；队列、待回复数量、消息大小及资源数量 SHALL 有界。重复、过期和跨会话回复 SHALL 拒绝；队列溢出 SHALL 明确失败并释放资源。连接心跳仅维持资源租约，不无限延长业务空闲会话。

#### Scenario: Callback decision stays in Web
- **WHEN** 宿主监听器收到请求或 SFTP 要求主机密钥确认
- **THEN** 平台事件到达 Web，由现有共享业务作出决定并按事件编号回复

#### Scenario: Queue overflows
- **WHEN** 浏览器无法及时消费，事件队列达到上限
- **THEN** 会话失败且资源回收，不静默丢事件或无限增长

### Requirement: Sessions expire and cap concurrent ownership
管理会话 SHALL 在登出或连续 12 小时无有效平台操作后失效，最多 16 个并发会话。资源租约 SHALL 在持续失联后提前失效；本会话句柄 SHALL NOT 操作其他会话资源。

#### Scenario: Expired handle is reused
- **WHEN** 请求携带已释放会话的连接或监听句柄
- **THEN** 明确失败，不新建同名资源或回退其他端点

### Requirement: Device streams are session-owned platform operations
平台 API SHALL 提供会话所有的设备帧控制、宿主文件流及直接分享响应能力；输入 SHALL 仅包含流、路径、范围、归档条目或响应描述，不接受任务 State 或业务数据库。浏览器 SHALL 继续执行审批和远端路径权限判断。

#### Scenario: Stream file content without browser relay
- **WHEN** 浏览器提交已授权的宿主文件流描述
- **THEN** Runtime 验证宿主路径并直接执行传输，管理响应仅包含控制、进度和结果

### Requirement: 存储授权与凭据的平台操作

Runtime SHALL 提供受既有显式会话鉴权保护的存储授权、状态、取消和账号引用操作。Web 的长期凭据 SHALL 留在 Runtime 安全存储中，跨会话或跨 Runtime 的账号句柄 SHALL 不可复用，响应和日志 SHALL 不泄露凭据。

#### Scenario: Web 请求授权

- **WHEN** 有效管理会话发起云盘授权
- **THEN** Runtime 建立会话所属的授权上下文并返回非敏感入口和状态。

#### Scenario: 拒绝跨目标句柄

- **WHEN** 另一 Runtime 或无效管理会话使用账号引用
- **THEN** 请求被拒绝且不触发存储访问。

### Requirement: 新增后端使用既有有界传输

新增后端 SHALL 沿用平台网络操作及有界目录/正文传输路径，保留取消、权限和资源释放语义。

#### Scenario: Web 下载新增后端文件

- **WHEN** 浏览器通过 Runtime 下载大于一个分块的文件
- **THEN** Runtime 访问后端并有界传输，进度和失败正确返回，共享连接不会泄露到其他会话。

### Requirement: Advanced storage operations are authenticated and session-owned
Runtime SHALL 为上传会话、原生历史版本和原生分享提供显式受保护的平台操作，保留现有鉴权、来源校验、正文上限、取消和会话租约规则。操作 SHALL 校验账号、文件和句柄归属，不接受其他会话或其他 Runtime 的资源，也不接收整套业务任务编排快照。

#### Scenario: Operate on another session's upload handle
- **WHEN** 已认证会话提交不属于自己的上传句柄
- **THEN** 操作被拒绝，不读取或修改该上传会话

#### Scenario: Read a large historical file
- **WHEN** Web 通过 Runtime 下载原生历史版本
- **THEN** 正文保持有界二进制传输，错误和进度返回共享业务，不将完整文件放入管理消息

### Requirement: Encryption material stays on the trusted execution host
受管加密文件的密钥处理 SHALL 在用户选定的 Runtime 内进行，浏览器普通业务记录 SHALL 仅保存不敏感的密钥引用和状态。恢复材料 SHALL 只通过显式鉴权、传输保护和有界处理的专用导入导出流程传递，不进入 URL、日志或普通平台事件。

#### Scenario: Browser inspects encryption status
- **WHEN** Web 查询加密目录的可用状态
- **THEN** 返回是否已解锁及必要引用，不返回明文密钥或恢复口令

#### Scenario: Runtime session is lost during a write
- **WHEN** 加密上传或分享变更发出后管理会话断开
- **THEN** 系统遵守资源租约并报告失败或结果不确定，不以新会话盲目重放写入

### Requirement: Runtime advertises persistent URL downloads

Runtime SHALL 通过管理协议的宿主能力信息声明可用的持久 URL 下载版本。受保护的专用控制操作 SHALL 支持受理、列出、查询、启动、暂停、继续、更新链接、取消及目标写入授权，仅接受单项下载意图、权限绑定的目标引用及操作参数。

#### Scenario: Connect to a Runtime without download support
- **WHEN** 已认证 Web 连接到未声明该能力的旧宿主
- **THEN** 普通管理连接仍遵循原有协议，下载管理提示更新配套宿主
- **AND** Web 不把持久下载请求降级为普通会话临时下载

### Requirement: Persistent downloads verify command and destination ownership

下载操作 SHALL 使用现有显式鉴权。读取、控制、重试和写入 SHALL 验证宿主、任务所有者、出站能力及目标权限。敏感链接和请求头 SHALL 仅经受保护传输提交。宿主 SHALL 对初始和重定向目标执行统一的出站限制，并对任务请求执行有界调度。

#### Scenario: A different access key attempts to control a task
- **WHEN** 缺少相应授权的已登录主体请求其他主体的下载任务
- **THEN** 不返回该任务的内容或敏感信息，不修改其状态

#### Scenario: The destination authorization is revoked
- **WHEN** 下载排队期间原授权主体失去出站或目标写入权限
- **THEN** 阻止相应操作，并报告需要授权或任务已停止

### Requirement: Download admission and finalization are safe to reconcile

受理 SHALL 在响应前持久化任务及客户端请求标识。在同一授权主体及宿主范围内，重复提交同一标识和相同内容 SHALL 返回已有任务。同一标识对应不同内容 SHALL 返回冲突。控制和进度响应 SHALL 有界，文件正文 SHALL 在原有二进制传输通道或宿主内传输。

#### Scenario: Retry after admission acknowledgment is lost
- **WHEN** 客户端无法确认创建结果，重新连接同一宿主后以相同标识查询或显式重试
- **THEN** 仅返回同一个任务，目标不产生重复文件
