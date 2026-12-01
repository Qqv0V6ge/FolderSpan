# Headless Runtime 下载生命周期

## MODIFIED Requirements

### Requirement: Headless process starts only platform infrastructure

Headless Runtime SHALL 启动日志、鉴权、静态资源与平台 HTTP 监听，并提供管理协议约定的文件、网络、TLS 和监听能力。为已受理的 URL 下载，宿主 SHALL 提供独立的任务记录、检查点恢复和执行。宿主不得依赖共享 UI 模块，不创建共享业务数据库、TaskState、SyncState、DeviceState、FileShareState 或账号业务调度器。Desktop SHALL 保留本地业务生命周期。

#### Scenario: Start without a browser
- **WHEN** Headless Runtime 完成启动且没有浏览器登录
- **THEN** Web HTTP 服务可接受登录
- **AND** 先前受理的 URL 下载记录可恢复，并验证继续条件
- **AND** 无窗口或托盘，也不启动通用任务、同步或分享调度器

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
- **WHEN** 下载源文件已校验，但目标依赖关闭页面时释放的 WebRTC 会话或解锁上下文
- **THEN** 宿主保留可安全保留的暂存，显示等待目标连接或授权
- **AND** 重新连接到相同目标且实际写权限验证通过后，才允许继续交付
