# mcp-application-management Specification

## Purpose

让 AI 在应用运行时查看和调整已开放的常用及高级设置，管理服务，检查账号状态并处理维护任务。用户能按设置项和服务限定权限，判断变更是否已生效，并在需要时介入。

## Requirements

### Requirement: 按键管理已公开设置
`folderspan_settings_list`、`folderspan_settings_get` 和 `folderspan_settings_update` SHALL 只处理具备定义的设置项，覆盖当前平台支持的语言、外观、文件与传输偏好、通知、快速分享、远程打开、设备连接及高级网络设置。每项 SHALL 提供类型、约束、当前可见值、可写性和生效条件。更新须校验预期版本与关联约束，返回实际值及待重启项。不得透传任意配置键、口令或降低 MCP 自身保护。

#### Scenario: 变更已经过期
- **WHEN** 用户在 AI 读取后修改同一设置，AI 按旧版本提交
- **THEN** 返回 `conflict`，保留用户的新值

#### Scenario: 调整共享范围
- **WHEN** 令牌可修改分享端口但未预授权开启上传，且后者可申请
- **THEN** 开启上传进入单次审批，未经同意不改变有效权限，设置读取不返回共享口令

### Requirement: 管理可控服务及其实际监听状态
`folderspan_services_list`、`folderspan_services_get` 和 `folderspan_services_control` SHALL 按构建支持查询设备连接、链接分享、快速分享及 MCP 的运行状态、监听范围和脱敏故障，允许按服务启动、停止、重启及配置可修改的端口和范围。MCP 自身仅允许查看脱敏状态，控制连接和授权策略只允许用户在可信界面管理。

#### Scenario: 端口冲突
- **WHEN** AI 为分享服务指定已占用端口
- **THEN** 返回端口冲突及原服务实际状态，保持或恢复原可用配置，不中断其他服务

#### Scenario: 停止服务影响现有会话
- **WHEN** 停止分享将断开活跃传输且授权未覆盖该影响
- **THEN** 返回受影响数量和待确认状态，批准前不关闭连接

#### Scenario: 两种分享共用实际监听器
- **WHEN** 请求重启正在同时承载快速分享和链接分享的监听器
- **THEN** 系统 SHALL 显示实际端口、受影响的两类分享、去重的会话和传输数量，用户确认后仅重启一次
- **AND** 批准前受影响的会话集合发生变化时要求重新审阅，设备模块、MCP 和其他服务不受影响

### Requirement: 账号信息和设备管理受用户身份限制
`folderspan_account_get`、`folderspan_account_devices_list` 和 `folderspan_account_devices_manage` SHALL 在支持账号的构建中，按授权提供当前登录状态、脱敏资料、已有权益摘要、已绑定设备及已有的设备解除或撤销信任操作。所有操作 SHALL 受账号、设备和在线服务原有验证约束。不得向 AI 提供代登录、验证码、导出凭据、付款、接受协议或注销账号能力。

#### Scenario: 用户切换账号
- **WHEN** AI 在账号甲下准备撤销某设备，执行前用户切到账号乙
- **THEN** 原操作失效，不访问乙的设备或把甲的审批用于乙

#### Scenario: 当前未登录
- **WHEN** 有权查询账号状态的调用者访问支持账号的客户端
- **THEN** 返回未登录和由用户登录的提示，不自动发起登录或展示上次账号资料

### Requirement: 诊断与清理使用限定目标
`folderspan_maintenance_inspect` SHALL 提供获准的运行诊断、空间分类、失败摘要和更新检查。`folderspan_maintenance_cleanup` SHALL 仅清理应用明确支持的类别，先返回影响预览，再依据授权及原有确认要求按同一预览执行。结果区分清理成功、跳过和失败。不得接受任意路径、命令或直接删除凭据、恢复数据及业务文件。

#### Scenario: 清理期间出现新任务
- **WHEN** 用户批准清理预览后部分缓存被新任务占用
- **THEN** 跳过正在使用的资源和预览外新增项，返回实际释放空间及跳过原因

#### Scenario: 请求诊断报告
- **WHEN** AI 请求查看连接和更新故障
- **THEN** 仅返回授权的脱敏摘要，不导出原始日志，不自动上传诊断或安装更新
