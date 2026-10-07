## ADDED Requirements

### Requirement: Device streams are session-owned platform operations
平台 API SHALL 提供会话所有的设备帧控制、宿主文件流及直接分享响应能力；输入 SHALL 仅包含流、路径、范围、归档条目或响应描述，不接受任务 State 或业务数据库。浏览器 SHALL 继续执行审批和远端路径权限判断。

#### Scenario: Stream file content without browser relay
- **WHEN** 浏览器提交已授权的宿主文件流描述
- **THEN** Runtime 验证宿主路径并直接执行传输，管理响应仅包含控制、进度和结果
