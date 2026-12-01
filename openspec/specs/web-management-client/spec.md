# web-management-client Specification

## Purpose
复用 Compose 共享业务与页面，通过浏览器 actual 访问所选 Runtime 的平台能力，并在浏览器保存按目标隔离的业务数据。
## Requirements
### Requirement: Web selects and authenticates one Runtime
Web SHALL 统一使用地址选择和登录界面，不提供 standalone 内存盘。Runtime 托管页面从 bootstrap 选择当前来源；独立页面默认地址为 `127.0.0.1:12043`，允许 IPv4/IPv6/域名/端口及 HTTP/HTTPS。地址不得内嵌凭据；仅非敏感目标地址可被记住。

#### Scenario: First visit from a static host
- **WHEN** 页面来源没有 Runtime bootstrap
- **THEN** 显示统一登录界面及可编辑默认地址，不假装本地文件操作可用

### Requirement: Shared business runs in Web

登录并取得宿主元数据后，Web SHALL 启动现有共享业务路径，包括通用任务编排、同步调度、设备业务控制与审批判断。设备帧收发、流量控制与宿主文件正文搬运 SHALL 在 Runtime 执行。JS/Wasm SHALL 共用 WebSocket 管理代理与 HTTP 正文代理，仅浏览器 API 差异保留独立实现。共享 State SHALL NOT 保留 attached 业务命令或快照分支。URL 下载管理 SHALL 通过共享界面使用所选 Runtime 的专用下载能力，Runtime 持有下载执行及权威状态。

#### Scenario: User copies files
- **WHEN** Web 用户创建宿主与设备间复制任务
- **THEN** 共享任务编排在 Web 运行，Runtime 直接传输正文，进度与结果由客户端业务管理

#### Scenario: Web submits a URL download
- **WHEN** 已认证 Web 向具备下载能力的 Runtime 提交链接和目标
- **THEN** 下载正文由宿主获取，Web 观察宿主任务的下载与写入阶段

### Requirement: Browser persistence is isolated by Runtime address

设置、书签、网盘配置、常规任务与同步记录 SHALL 持久化在浏览器，并以规范化 Runtime 来源隔离。Runtime SHALL NOT 接收这些业务数据的权威副本，也不与 Desktop 共用业务数据库。存储失败 SHALL 明确报告，不回退到空实现并声称保存成功。持久 URL 下载记录 SHALL 以接收任务的 Runtime 为权威，仅向仍有权限的用户显示。

#### Scenario: Refresh the same target
- **WHEN** 用户刷新并重新登录同一 Runtime 地址
- **THEN** 恢复该目标在浏览器保存的业务配置和记录
- **AND** 从宿主查询该授权主体可见的 URL 下载记录

#### Scenario: Switch targets
- **WHEN** 用户切换从 Runtime A 到 B
- **THEN** 先处理未保存编辑，停止旧会话并重新加载隔离的数据，B 独立认证
- **AND** A 的令牌与旧响应不得作用于 B，A 的下载任务不会转移给 B

### Requirement: Browser owns interactive platform features

剪贴板、浏览器文件选择、向浏览器当前设备导出文件、通知、主题与视口 SHALL 使用浏览器能力。宿主文件路径 SHALL 只由平台 actual 解释；文件导入 SHALL 复用共享任务、冲突确认和结果处理，正文分块传输。URL 下载保存位置 SHALL 明确标识宿主本机、所选设备或网络位置，浏览器本机导出作为用户显式触发的文件操作。

#### Scenario: Drop a browser file
- **WHEN** 用户将本机文件拖入 Web
- **THEN** 浏览器读取所选文件，分块传到会话缓存，共享业务处理目标冲突和任务结果

#### Scenario: Save in a host directory
- **WHEN** Web 用户将 URL 下载保存到 Runtime 的本机目录
- **THEN** 界面显示宿主身份及宿主目录
- **AND** 文件最终保存到该宿主，浏览器不会自动创建一份本机副本

### Requirement: Disconnect stops access without replay

断网、会话失效或切换目标时 Web SHALL 停止旧平台工作，显示连接问题或重新登录，不伪造成功、不自动重放写操作。普通浏览器任务或调度在页面关闭后不保证继续，宿主会话资源由租约回收。已受理的宿主 URL 下载 SHALL 遵循其持久生命周期，重新认证后以宿主状态核实是否受理、可继续或已完成。

#### Scenario: Runtime restarts
- **WHEN** Runtime 重启使原令牌失效
- **THEN** 旧平台操作失败并要求重新登录，已保存的浏览器记录仍保留
- **AND** 有权限的用户可以重新查询宿主下载记录，并从可核实的断点继续

#### Scenario: Browser closes during a host download
- **WHEN** 用户关闭 Web 页面后再次登录同一个 Runtime
- **THEN** 界面显示同一下载任务及其当前阶段
- **AND** 已受理任务不会因刷新或重新登录而被重复创建

### Requirement: Web 存储访问依赖所选 Runtime

Web SHALL 通过已选择并认证的 Runtime 使用新增存储、发起授权并查询结果；浏览器只保存按 Runtime 隔离的非敏感账号引用及业务配置，长期凭据 SHALL 不进入浏览器业务存储。

#### Scenario: 切换 Runtime

- **WHEN** 用户从 Runtime A 切到 Runtime B
- **THEN** A 的授权状态和账号引用不会授权 B；B 单独认证及加载其账号状态。

#### Scenario: 授权配置缺失

- **WHEN** 所选 Runtime 缺少服务商注册配置
- **THEN** Web 显示配置未就绪，不回退为浏览器直接调用云盘接口。

### Requirement: Web exposes advanced storage through the selected Runtime
Web SHALL 在既有共享文件、网络、同步与任务入口展示续传、历史版本、分享和加密状态，按所选 Runtime 返回的实际能力开放操作。平台 IO 与长期凭据 SHALL 留在 Runtime；业务编排与浏览器按 Runtime 隔离的配置 SHALL 延用现有职责。

#### Scenario: Open a file's version history
- **WHEN** 所选 Runtime 和账号支持该文件的原生版本
- **THEN** 共享界面显示可用历史并通过该 Runtime 执行经确认的恢复

#### Scenario: Change Runtime while an upload is interrupted
- **WHEN** 用户从 Runtime A 切换到 B
- **THEN** A 的账号、上传句柄和解密状态不作用于 B，B 独立认证并加载自己的配置

### Requirement: Advanced actions report availability and lifecycle honestly
Web SHALL 明确区分能力不支持、尚未授权、权限不足、密钥未解锁、密码错误、数据损坏和结果不确定。断线、刷新或关闭页面 SHALL 保持既有任务生命周期约束，不保证浏览器拥有的调度继续，也不得将失败写入回退为浏览器本地成功。新密码位置 SHALL 使用紧凑的密码解锁入口，不提供旧格式恢复或备份操作。

#### Scenario: Encrypted storage is locked
- **WHEN** 当前 Runtime 没有可用的解密密钥
- **THEN** 新密码位置通过设置密码入口输入该位置密码解锁，旧开发态加密格式报告不支持，不提供备份或兼容入口
- **AND** 不以空文件、空列表或密文内容冒充正常读取，不要求新模式先在 Runtime 本地选择恢复文件

#### Scenario: Browser closes during a scheduled sync
- **WHEN** 用户关闭承担业务调度的 Web 页面
- **THEN** 系统不承诺该调度继续运行，重新连接后核实先前任务状态再决定是否重试

### Requirement: Encryption passwords are transient inputs to the selected Runtime
Web SHALL 只向当前已选择、认证且经受保护 HTTPS 或 loopback 通道连接的 Runtime 提交内容密码。密码只可短暂存在于当前未保存表单或解锁对话框内存中，保存/解锁提交完成、取消或上下文失效时 SHALL 清除；不得进入浏览器持久业务存储、URL、日志、普通配置同步或 OAuth 服务。密钥派生、主密钥保存及文件加解密 SHALL 在 Runtime 执行。

#### Scenario: Set a password for a new network entry
- **WHEN** Web 用户在尚未保存的新连接中设置密码并提交保存
- **THEN** 当前 Runtime 完成位置验证或创建以及密码包装，浏览器只持久保存按该 Runtime 隔离的位置引用和启用状态
- **AND** 浏览器不持久保存密码或明文密钥，不要求先保存再重新编辑

#### Scenario: Refuse a password operation over remote plaintext HTTP
- **WHEN** Web 通过非 loopback 的明文 HTTP 连接 Runtime 并尝试设置或提交内容密码
- **THEN** 密码操作在发送前被拒绝并提示使用受保护通道
- **AND** 不将密码放入 URL、其他服务或浏览器本地替代流程

#### Scenario: Password or setup fails
- **WHEN** Runtime 返回密码错误、元数据损坏、空间不足或初始化失败
- **THEN** Web 展示对应状态，不把连接测试成功解释为加密已经启用
- **AND** 不自动以明文重新上传，不在错误日志中包含密码或明文密钥

### Requirement: Runtime changes invalidate encryption context
内容加密草稿、请求及解锁结果 SHALL 绑定当前 Runtime 会话和确切远端位置。切换 Runtime、目标位置、账号或会话失效时 SHALL 使旧输入和响应失效；新的 Runtime 必须独立认证及解锁，不能复用旧目标密钥。断线后的不确定写入 SHALL 先核实原操作，不自动跨目标重放。

#### Scenario: Switch Runtime while a password request is in flight
- **WHEN** 用户向 Runtime A 提交解锁后切换至 Runtime B，A 的响应随后到达
- **THEN** A 的响应不改变 B 的表单、位置引用或解锁状态，旧输入被清除，B 独立认证和解锁

#### Scenario: Refresh the browser or lose the session
- **WHEN** 用户刷新页面、退出会话或当前 Runtime 会话失效
- **THEN** 持久配置按原 Runtime 隔离恢复，但浏览器不恢复密码草稿或宣称位置已经解锁
- **AND** 再次访问先查询当前 Runtime 的实际状态，未解锁时要求输入密码

#### Scenario: Disconnect during publication
- **WHEN** Web 在远端对象或认证提交发布期间与 Runtime 断线
- **THEN** 当前任务显示失败或结果不确定，不自动切换到另一 Runtime、账号或浏览器本地重放
- **AND** 重连后按原操作身份核实提交状态，不先删除源或既有目标
