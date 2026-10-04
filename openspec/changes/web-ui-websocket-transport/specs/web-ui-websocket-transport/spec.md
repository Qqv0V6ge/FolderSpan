## Purpose

统一 Web 与 Runtime 的平台命令、响应、监听事件、审批回调及设备传输进度，明确认证、消息关联、容量、取消和连接终止的可观察行为，同时保持宿主设备文件正文直接传输。

## ADDED Requirements

### Requirement: One authenticated connection carries bounded management messages
每个登录会话 SHALL 只拥有一个管理连接，首条消息显式认证令牌和协议；不允许 cookie、URL 凭据或未认证平台操作。消息大小、并发请求、待回复事件和资源 SHALL 有上限。Host/Origin 检查 SHALL 与登录一致。

#### Scenario: Unauthenticated or foreign connection
- **WHEN** 连接未认证、来自不可信来源或携带失效令牌
- **THEN** 拒绝连接或关闭连接，不执行操作

#### Scenario: Second connection claims an active session
- **WHEN** 同会话已有管理连接
- **THEN** 拒绝第二个连接且不终止第一个连接

### Requirement: Requests callbacks and cancellation remain independently routable
命令响应 SHALL 按请求编号关联，反向审批 SHALL 按事件编号关联；等待审批 SHALL NOT 阻塞接收回复。取消 SHALL 定位本会话的挂起请求，重复、过期和跨会话回复 SHALL 拒绝。

#### Scenario: Concurrent operations complete out of order
- **WHEN** 多条请求并发执行，其中一条等待 Web 审批
- **THEN** 审批回复和其他响应正常处理，结果交给各自调用方

#### Scenario: Caller cancels an operation
- **WHEN** Web 取消尚未完成的平台请求
- **THEN** Runtime 取消对应操作并回收相关资源，不取消其他请求

### Requirement: Connection termination releases ownership without replay
断线、登出、会话过期、服务停止或目标切换 SHALL 结束旧挂起请求、回调及平台资源。心跳 SHALL NOT 无限延长业务空闲授权。写操作 SHALL NOT 自动重放。

#### Scenario: Connection closes during a write
- **WHEN** 已发送的写操作失去响应
- **THEN** 报告失败或结果不确定，旧资源回收，不自动重复写入

### Requirement: Progress notification does not routinely stop host file transfer
宿主设备正文 SHALL 继续由 Runtime 直接搬运。进度 SHALL 通过管理连接推送；常态进度报告 SHALL NOT 要求停止传输再等待浏览器确认。用户暂停、恢复、取消和逐归档条目审批 SHALL 保持可用。

#### Scenario: Normal progress reporting
- **WHEN** Runtime 正在直接复制并报告进度
- **THEN** 正文持续传输，Web 收到有界进度及最终结果

#### Scenario: User pauses then cancels a transfer
- **WHEN** Web 用户暂停并取消正在执行的复制
- **THEN** Runtime 停止搬运并回收传输，取消未完成文件且保留已经提交的归档条目
