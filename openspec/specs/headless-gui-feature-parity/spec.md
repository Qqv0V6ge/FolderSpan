## Purpose

登记每个宿主能力在浏览器与无头 Runtime 之间的执行位置，确保业务逻辑只在客户端实现一次，并以真实行为与失败场景而非仅编译通过作为验收依据。
## Requirements
### Requirement: Every host capability has an explicit execution location
实现 SHALL 逐项登记现有 expect/actual 的执行位置、HTTP 操作与验证证据。文件及目录、各网盘协议、设备连接与发现、分享监听和其他宿主服务 SHALL 经平台代理调用现有 JVM 实现；剪贴板、文件选择、通知和主题等浏览器能力 SHALL 在浏览器执行。不得以空实现或模拟成功覆盖缺口。

#### Scenario: Audit a platform declaration
- **WHEN** 检查任意现有 expect/actual
- **THEN** 清单明确执行位置、实现路径及已验证或未验证状态

### Requirement: Business is implemented once

文件冲突、通用任务编排、同步调度、设备审批、分享授权和持久化 SHALL 复用客户端共享实现。Runtime SHALL NOT 接收完整 FileShareState 等业务对象，服务型 actual SHALL 接收最小平台请求与事件回调。Desktop、Android 和 iOS SHALL 保持既有业务路径。Web 的持久 URL 下载 SHALL 由接收请求的 Runtime 执行并拥有权威记录，Web 复用共享界面与任务语义，通过专用命令和状态观察使用该记录。

#### Scenario: Incoming share requires approval
- **WHEN** 宿主收到分享请求
- **THEN** 平台监听将请求交给 Web，共享业务在 Web 作出授权判断，Runtime 只执行平台 I/O

#### Scenario: Desktop and hosted Web download the same test resource
- **WHEN** 桌面和配套 Web 分别运行相同的分段恢复与目标交付用例
- **THEN** 两端遵循相同的状态、断点校验和目标成功语义
- **AND** Web 从实际 Rust 宿主读取权威记录，不创建另一个执行相同下载的浏览器任务

### Requirement: Acceptance requires behavior and failure evidence
验收 SHALL 覆盖 JS/Wasm 文件增删改查、分块传输、网盘访问、设备事件、分享请求闭环，以及断网、取消、过期、队列溢出、切换目标和页面关闭释放。持久化 SHALL 验证按目标隔离。编译成功 SHALL NOT 替代实际闭环；缺少真实设备或账号 SHALL 明确标记未验证。

#### Scenario: Verify a completed capability
- **WHEN** 能力标记完成
- **THEN** 存在可重复检查的成功、失败、权限和资源释放证据
