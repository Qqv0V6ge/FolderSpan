# Headless 下载能力归属

## MODIFIED Requirements

### Requirement: Business is implemented once

文件冲突、通用任务编排、同步调度、设备审批、分享授权和持久化 SHALL 复用客户端共享实现。Runtime SHALL NOT 接收完整 FileShareState 等业务对象，服务型 actual SHALL 接收最小平台请求与事件回调。Desktop、Android 和 iOS SHALL 保持既有业务路径。Web 的持久 URL 下载 SHALL 由接收请求的 Runtime 执行并拥有权威记录，Web 复用共享界面与任务语义，通过专用命令和状态观察使用该记录。

#### Scenario: Incoming share requires approval
- **WHEN** 宿主收到分享请求
- **THEN** 平台监听将请求交给 Web，共享业务在 Web 作出授权判断，Runtime 只执行平台 I/O

#### Scenario: Desktop and hosted Web download the same test resource
- **WHEN** 桌面和配套 Web 分别运行相同的分段恢复与目标交付用例
- **THEN** 两端遵循相同的状态、断点校验和目标成功语义
- **AND** Web 从实际 Rust 宿主读取权威记录，不创建另一个执行相同下载的浏览器任务
