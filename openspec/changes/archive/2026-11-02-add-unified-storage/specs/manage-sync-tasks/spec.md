## ADDED Requirements

### Requirement: Unified storage participates according to endpoint permissions
系统 SHALL 将第一阶段新增来源按实际能力接入既有单向增量同步。可读来源可作为源端点，目标必须可写；HTTP/HTTPS 目录仅可作为源端点。既有过滤、冲突策略、同位置与子目录防护、单任务互斥及源文件保留规则 SHALL 保持有效。

#### Scenario: Synchronize between two cloud accounts
- **WHEN** 用户选择已授权且能力匹配的不同云盘账号作为源和目标
- **THEN** 系统按既有调度与增量复制语义执行，源文件保留

#### Scenario: Select a read-only destination
- **WHEN** 用户选择 HTTP 目录或没有写权限的账号作为目标
- **THEN** 保存和执行均拒绝该配置并说明原因

### Requirement: Sync preserves remote identities and authorization failures
同步扫描、执行及失败项重试 SHALL 保留连接、盘或资料库及稳定远端条目标识，不能仅凭显示路径混淆同名文件。授权失效 SHALL 作为明确失败记录并允许重新授权后重试；失败的扫描 SHALL NOT 当作空目录或触发目标数据删除。

#### Scenario: Duplicate names exist in a cloud folder
- **WHEN** 同一目录返回两个名称相同但标识不同的文件
- **THEN** 两个源条目独立记录并依照冲突策略处理，不被扫描去重或错误恢复到另一条目

#### Scenario: Access expires during enumeration
- **WHEN** 同步列举远端目录时账号授权失效
- **THEN** 本次运行记录实际错误，已完成条目保留，重新授权不改变该任务的连接身份
