## MODIFIED Requirements

### Requirement: Native resources belong to authenticated sessions

每个连接、目录游标、会话临时目录及监听器 SHALL 归属创建它的会话。登出、租约超时、会话过期、队列溢出和 Runtime 关闭 SHALL 取消会话关联工作并关闭资源。已受理的 URL 下载 SHALL 以受授权主体和任务拥有的宿主记录保存；任务可在管理页面关闭后独立执行。依赖会话资源的阶段 SHALL 等待原目标重新连接和授权。授权被撤销时 SHALL 停止相应任务的受保护操作。

#### Scenario: Browser stops polling
- **WHEN** 页面关闭或失联超过平台资源租约
- **THEN** Runtime 释放该会话连接、监听器和临时资源
- **AND** 宿主 URL 下载保留其任务所属检查点，且仅执行授权及资源仍有效的阶段

#### Scenario: Graceful shutdown
- **WHEN** Runtime 收到 SIGINT 或 SIGTERM
- **THEN** 停止接入，保存已确认落盘的 URL 下载进度，撤销会话并释放资源及锁后退出

#### Scenario: Reconnect to a browser-dependent destination
- **WHEN** 下载源文件已校验，但目标依赖关闭页面时释放的 原生 P2P 会话或解锁上下文
- **THEN** 宿主保留可安全保留的暂存，显示等待目标连接或授权
- **AND** 重新连接到相同目标且实际写权限验证通过后，才允许继续交付

#### Scenario: 撤权期间有挂起的设备读写
- **WHEN** 一台设备被撤权或释放其所属管理会话
- **THEN** 宿主唤醒挂起读写、释放关联资源，不重放写入，不影响其他管理会话
