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
登录并取得宿主元数据后，Web SHALL 启动现有共享业务路径，包括任务编排、同步调度、设备业务控制与审批判断。设备帧收发、流量控制与宿主文件正文搬运 SHALL 在 Runtime 执行。JS/Wasm SHALL 共用 WebSocket 管理代理与 HTTP 正文代理，仅浏览器 API 差异保留独立实现。共享 State SHALL NOT 保留 attached 业务命令或快照分支。

#### Scenario: User copies files
- **WHEN** Web 用户创建宿主与设备间复制任务
- **THEN** 共享任务编排在 Web 运行，Runtime 直接传输正文，进度与结果由客户端业务管理

### Requirement: Browser persistence is isolated by Runtime address
设置、书签、网盘配置、任务与同步记录 SHALL 持久化在浏览器，并以规范化 Runtime 来源隔离。Runtime SHALL NOT 接收这些业务数据的权威副本，也不与 Desktop 共用业务数据库。存储失败 SHALL 明确报告，不回退到空实现并声称保存成功。

#### Scenario: Refresh the same target
- **WHEN** 用户刷新并重新登录同一 Runtime 地址
- **THEN** 恢复该目标在浏览器保存的业务配置和记录

#### Scenario: Switch targets
- **WHEN** 用户切换从 Runtime A 到 B
- **THEN** 先处理未保存编辑，停止旧会话并重新加载隔离的数据，B 独立认证
- **AND** A 的令牌与旧响应不得作用于 B

### Requirement: Browser owns interactive platform features
剪贴板、文件选择、下载、通知、主题与视口 SHALL 使用浏览器能力。宿主文件路径 SHALL 只由平台 actual 解释；文件导入 SHALL 复用共享任务、冲突确认和结果处理，正文分块传输。

#### Scenario: Drop a browser file
- **WHEN** 用户将本机文件拖入 Web
- **THEN** 浏览器读取所选文件，分块传到会话缓存，共享业务处理目标冲突和任务结果

### Requirement: Disconnect stops access without replay
断网、会话失效或切换目标时 Web SHALL 停止旧平台工作，显示连接问题或重新登录，不伪造成功、不自动重放写操作。页面关闭后 SHALL NOT 保证任务或调度继续；宿主会话资源由租约回收。

#### Scenario: Runtime restarts
- **WHEN** Runtime 重启使原令牌失效
- **THEN** 旧平台操作失败并要求重新登录，已保存的浏览器记录仍保留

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
Web SHALL 明确区分能力不支持、尚未授权、权限不足、密钥未解锁和结果不确定。断线、刷新或关闭页面 SHALL 保持既有任务生命周期约束，不保证浏览器拥有的调度继续，也不得将失败写入回退为浏览器本地成功。

#### Scenario: Encrypted storage is locked
- **WHEN** 当前 Runtime 没有可用的解密密钥
- **THEN** 相关操作显示解锁或恢复入口，不以空文件或密文内容冒充正常读取

#### Scenario: Browser closes during a scheduled sync
- **WHEN** 用户关闭承担业务调度的 Web 页面
- **THEN** 系统不承诺该调度继续运行，重新连接后核实先前任务状态再允许继续
