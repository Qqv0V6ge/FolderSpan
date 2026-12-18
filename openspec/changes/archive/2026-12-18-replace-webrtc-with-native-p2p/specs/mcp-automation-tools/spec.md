## MODIFIED Requirements

### Requirement: WebRTC device tools
现有设备工具 SHALL 从已登录的官方房间查询在线设备，沿用当前的工具权限和设备审批。工具不得启动子网扫描或管理房间，也不得创建独立的 WebRTC 连接。

#### Scenario: List discovered WebRTC peers
- **WHEN** 具有 `devices.read` 权限的调用方列出跨网设备
- **THEN** 仅返回当前已发现的在线设备，状态分组和响应结构遵循已有设备列表规则

#### Scenario: 工具请求连接
- **WHEN** 具有连接权限的调用方选中一个跨网设备
- **THEN** 调用现有设备审批流程，设备会话完成认证后才报告连接成功
