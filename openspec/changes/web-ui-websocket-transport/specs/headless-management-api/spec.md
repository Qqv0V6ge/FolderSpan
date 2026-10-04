## MODIFIED Requirements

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

### Requirement: Long polling delivers bounded platform events
持续监听 SHALL 使用单个认证 WebSocket 和会话所属句柄。回调 SHALL 以事件编号关联回复；队列、待回复数量、消息大小及资源数量 SHALL 有界。重复、过期和跨会话回复 SHALL 拒绝；队列溢出 SHALL 明确失败并释放资源。连接心跳仅维持资源租约，不无限延长业务空闲会话。

#### Scenario: Callback decision stays in Web
- **WHEN** 宿主监听器收到请求或 SFTP 要求主机密钥确认
- **THEN** 平台事件到达 Web，由现有共享业务作出决定并按事件编号回复

#### Scenario: Queue overflows
- **WHEN** 浏览器无法及时消费，事件队列达到上限
- **THEN** 会话失败且资源回收，不静默丢事件或无限增长
