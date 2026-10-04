## MODIFIED Requirements

### Requirement: Shared business runs in Web
登录并取得宿主元数据后，Web SHALL 启动现有共享业务路径，包括任务编排、同步调度、设备业务控制与审批判断。设备帧收发、流量控制与宿主文件正文搬运 SHALL 在 Runtime 执行。JS/Wasm SHALL 共用 WebSocket 管理代理与 HTTP 正文代理，仅浏览器 API 差异保留独立实现。共享 State SHALL NOT 保留 attached 业务命令或快照分支。

#### Scenario: User copies files
- **WHEN** Web 用户创建宿主与设备间复制任务
- **THEN** 共享任务编排在 Web 运行，Runtime 直接传输正文，进度与结果由客户端业务管理

### Requirement: Disconnect stops access without replay
断网、会话失效或切换目标时 Web SHALL 停止旧平台工作，显示连接问题或重新登录，不伪造成功、不自动重放写操作。页面关闭后 SHALL NOT 保证任务或调度继续；宿主会话资源由租约回收。

#### Scenario: Runtime restarts
- **WHEN** Runtime 重启使原令牌失效
- **THEN** 旧平台操作失败并要求重新登录，已保存的浏览器记录仍保留
