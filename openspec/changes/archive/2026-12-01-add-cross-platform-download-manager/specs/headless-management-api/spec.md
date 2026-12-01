# Headless 管理 API 下载操作

## ADDED Requirements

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
