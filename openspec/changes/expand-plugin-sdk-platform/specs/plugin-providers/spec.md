# Spec Delta

## Purpose

让开发者通过可发现的提供器向宿主增加文件、检索、媒体、分享和专业处理能力，同时允许用户选择实现，避免扩展故障破坏内置体验。

## ADDED Requirements

### Requirement: 提供器生命周期

Provider SHALL 按类型、稳定 id、版本、支持条件、权限、输入输出、批量与取消能力注册。注册后按需激活，停用、卸载或版本切换撤下入口并释放请求。多实现由用户选择一次或设为对应类型的默认值。

#### Scenario: 多个预览器
- **WHEN** 两个插件可预览同一格式，用户指定其中之一后将其停用
- **THEN** 后续可重新选择或使用内置处理方式，不唤醒失效实现。

### Requirement: 内容和检索提供器

宿主 SHALL 支持 PreviewProvider 的受管视图、ThumbnailProvider 的有界缩略图、MetadataProvider 的带类型字段、SearchProvider 的分页检索、MediaProvider 的媒体信息与帧、TextDocumentProvider 的版本化只读虚拟文本。每次请求传入受限对象、预算和取消信号。

#### Scenario: 跨页搜索
- **WHEN** 切换关键词后旧查询迟到且包含范围外结果
- **THEN** 丢弃过期页面和越权记录，当前结果按来源及对象身份去重。

#### Scenario: 预览异常
- **WHEN** 提供器超时或返回超出尺寸预算的缩略图
- **THEN** 终止本次请求，展示占位或内置预览，其余提供器不受影响。

### Requirement: 专业提供器的结果边界

宿主 SHALL 支持 FileSystemProvider 的目录与传输、ArchiveProvider 的安全归档、ShareProvider 的目标选择、DownloadProvider 的来源和任务、SyncRuleProvider 的可预览策略、AuthenticationProvider 的凭据引用和 AIProvider 的有界流式结果。宿主复验返回值及写入计划，目标、费用或外发数据超出批准范围时须重新确认。

#### Scenario: 同步计划越界
- **WHEN** 返回策略要求删除授权外文件或向规则包注入脚本
- **THEN** 宿主拒绝该计划，原任务保持不变。

#### Scenario: AI 接收方改变
- **WHEN** 新版本要求转交文件给另一服务
- **THEN** 确认前无文件内容或文件名外发，取消后原授权不扩大。

### Requirement: 失败回退与对账

提供器 SHALL 能识别取消和截止时间。纯读取可切换到已授权的本地回退方式，外发、写入、付费等操作开始后，结果未知时 MUST 停止切换并允许核对。

#### Scenario: 分享确认丢失
- **WHEN** 服务可能已发送文件，随后超时
- **THEN** 呈现待核对状态和提供器身份，不向第二个服务再发一次。
