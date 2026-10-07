## MODIFIED Requirements

### Requirement: Shared business runs in Web
登录并取得宿主元数据后，Web SHALL 启动现有共享业务路径，包括任务编排、同步调度、设备业务控制与审批判断。设备帧收发、流量控制与宿主文件正文搬运 SHALL 在 Runtime 执行。JS/Wasm SHALL 共用 HTTP 平台代理，仅浏览器 API 差异保留独立实现。共享 State SHALL NOT 保留 attached 业务命令或快照分支。

#### Scenario: User copies files
- **WHEN** Web 用户创建宿主与设备间复制任务
- **THEN** 共享任务编排在 Web 运行，Runtime 直接传输正文，进度与结果由客户端业务管理
