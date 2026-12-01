# Web 管理界面的 URL 下载

## MODIFIED Requirements

### Requirement: Shared business runs in Web

登录并取得宿主元数据后，Web SHALL 启动现有共享业务路径，包括通用任务编排、同步调度、设备业务控制与审批判断。设备帧收发、流量控制与宿主文件正文搬运 SHALL 在 Runtime 执行。JS/Wasm SHALL 共用 WebSocket 管理代理与 HTTP 正文代理，仅浏览器 API 差异保留独立实现。共享 State SHALL NOT 保留 attached 业务命令或快照分支。URL 下载管理 SHALL 通过共享界面使用所选 Runtime 的专用下载能力，Runtime 持有下载执行及权威状态。

#### Scenario: User copies files
- **WHEN** Web 用户创建宿主与设备间复制任务
- **THEN** 共享任务编排在 Web 运行，Runtime 直接传输正文，进度与结果由客户端业务管理

#### Scenario: Web submits a URL download
- **WHEN** 已认证 Web 向具备下载能力的 Runtime 提交链接和目标
- **THEN** 下载正文由宿主获取，Web 观察宿主任务的下载与写入阶段

### Requirement: Browser persistence is isolated by Runtime address

设置、书签、网盘配置、常规任务与同步记录 SHALL 持久化在浏览器，并以规范化 Runtime 来源隔离。Runtime SHALL NOT 接收这些业务数据的权威副本，也不与 Desktop 共用业务数据库。存储失败 SHALL 明确报告，不回退到空实现并声称保存成功。持久 URL 下载记录 SHALL 以接收任务的 Runtime 为权威，仅向仍有权限的用户显示。

#### Scenario: Refresh the same target
- **WHEN** 用户刷新并重新登录同一 Runtime 地址
- **THEN** 恢复该目标在浏览器保存的业务配置和记录
- **AND** 从宿主查询该授权主体可见的 URL 下载记录

#### Scenario: Switch targets
- **WHEN** 用户切换从 Runtime A 到 B
- **THEN** 先处理未保存编辑，停止旧会话并重新加载隔离的数据，B 独立认证
- **AND** A 的令牌与旧响应不得作用于 B，A 的下载任务不会转移给 B

### Requirement: Browser owns interactive platform features

剪贴板、浏览器文件选择、向浏览器当前设备导出文件、通知、主题与视口 SHALL 使用浏览器能力。宿主文件路径 SHALL 只由平台 actual 解释；文件导入 SHALL 复用共享任务、冲突确认和结果处理，正文分块传输。URL 下载保存位置 SHALL 明确标识宿主本机、所选设备或网络位置，浏览器本机导出作为用户显式触发的文件操作。

#### Scenario: Drop a browser file
- **WHEN** 用户将本机文件拖入 Web
- **THEN** 浏览器读取所选文件，分块传到会话缓存，共享业务处理目标冲突和任务结果

#### Scenario: Save in a host directory
- **WHEN** Web 用户将 URL 下载保存到 Runtime 的本机目录
- **THEN** 界面显示宿主身份及宿主目录
- **AND** 文件最终保存到该宿主，浏览器不会自动创建一份本机副本

### Requirement: Disconnect stops access without replay

断网、会话失效或切换目标时 Web SHALL 停止旧平台工作，显示连接问题或重新登录，不伪造成功、不自动重放写操作。普通浏览器任务或调度在页面关闭后不保证继续，宿主会话资源由租约回收。已受理的宿主 URL 下载 SHALL 遵循其持久生命周期，重新认证后以宿主状态核实是否受理、可继续或已完成。

#### Scenario: Runtime restarts
- **WHEN** Runtime 重启使原令牌失效
- **THEN** 旧平台操作失败并要求重新登录，已保存的浏览器记录仍保留
- **AND** 有权限的用户可以重新查询宿主下载记录，并从可核实的断点继续

#### Scenario: Browser closes during a host download
- **WHEN** 用户关闭 Web 页面后再次登录同一个 Runtime
- **THEN** 界面显示同一下载任务及其当前阶段
- **AND** 已受理任务不会因刷新或重新登录而被重复创建
