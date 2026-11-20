# unified-storage/multi-storage Specification

## Purpose

支持同一批来源文件复制到多个独立存储目标，保持每个目标的任务、进度与恢复状态可追踪，并在部分失败、取消和源文件变化时保护源文件及已完成成果。

## Requirements

### Requirement: Multi-target copies snapshot exact endpoints
用户 SHALL 能将同一批来源复制到一个或多个不同的有效写入目标，目标可混合本机、设备和网络目录。原生分享 SHALL 只作为可读来源，不能作为写入目标；链接分享沿用已有行为。提交时 SHALL 固定每个源条目身份、来源版本或校验信息、目标连接和目标位置，拒绝重复的有效目标及既有同位置或嵌套禁用配置。运行中的任务 SHALL 不因推荐、默认目标、连接显示名称、页面选择或活动运行时变化而改投其他位置。

#### Scenario: Upload one selection to two accounts
- **WHEN** 用户提交同一批文件到两个有效云盘账号
- **THEN** 两个目标各自产生独立执行和结果，均引用同一批来源快照

#### Scenario: Source changes between destinations
- **WHEN** 第一个目标完成后原始源文件发生变化
- **THEN** 后续受影响条目明确失败或要求重新创建任务，不把不同内容都报告为同一版本成功

#### Scenario: Copy to mixed endpoint types
- **WHEN** 同一批可读来源被提交到本机、设备和网络上的有效目录
- **THEN** 每个目标使用明确的连接、授权和目录身份执行，来源类型不被错误地统一替换为第一项的类型

#### Scenario: Select only one destination
- **WHEN** 用户只选择一个有效目标
- **THEN** 复制仍可受理，并使用相同的身份固定和写入校验规则

#### Scenario: Endpoint changes identity before execution
- **WHEN** 某目标名称相同但连接身份或授权绑定发生变化
- **THEN** 任务不得按名称重新匹配新连接，受影响目标明确失败且不写入替代位置

### Requirement: Partial success and retry are per destination
系统 SHALL 展示各目标及汇总的进度、成功、失败、取消和不确定结果。一个目标失败 SHALL 不撤销其他目标的成功结果；重试 SHALL 仅处理用户选择的失败目标或条目，保留其有效断点。结果不确定的写入 SHALL 先核实再决定能否重试。

#### Scenario: One destination is offline
- **WHEN** 某目标失联而另一个目标上传成功
- **THEN** 汇总显示部分成功，已完成目标的文件和源文件保持不变

#### Scenario: Retry the failed destination
- **WHEN** 用户重试该组任务的失败目标
- **THEN** 仅失败目标的相应条目重新执行，成功目标不再次上传

### Requirement: One-time destination copies are admitted independently of sync schedules
目标页面发起的复制 SHALL 创建一次性复制任务并在任务系统中显示各目标结果，不创建或修改用户的同步计划。受理前 SHALL 对完整来源和目标快照执行读取、目录写入、授权范围、重复位置及自复制校验；任何已确认的预检失败 SHALL 返回明确原因，且不启动本次新任务。设备缺少可选写权限预检接口不构成拒绝理由，此时沿用现有创建/写入协议在设备端鉴权，并将实际失败归属该目标。受理成功后任务 SHALL 独立于页面生命周期运行。

#### Scenario: Validation fails before admission
- **WHEN** 一个选中目标缺少写权限或位于被禁止的自身路径
- **THEN** 本次预检返回具体目标与原因，其他目标不被静默提前启动

#### Scenario: Page closes after successful admission
- **WHEN** 任务已受理而来源页面关闭，应用运行时仍在运行
- **THEN** 已受理任务继续执行，进度、暂停、取消与重试仍可通过任务系统操作

#### Scenario: Existing sync plans remain unchanged
- **WHEN** 用户从文件菜单向多个位置提交一次复制
- **THEN** 不新增定时计划，不更改已有同步任务的模式、触发条件或推荐目标

### Requirement: Admission identities prevent accidental duplicate work
同一复制草稿的重复点击或重复受理回调 SHALL 不创建第二套相同任务；不同请求显式发起的独立复制 SHALL 使用不同请求身份。任务登记部分失败时 SHALL 返回已受理任务身份和未受理目标，后续操作只补交未受理项，不重新提交已成功受理目标。

#### Scenario: Double click the submit action
- **WHEN** 同一窗口在同一草稿受理期间重复触发提交
- **THEN** 每个目标最多受理一次，反馈指向同一组已创建任务

#### Scenario: Retry partial admission
- **WHEN** 第一个目标已受理而第二个目标登记失败
- **THEN** 已受理结果被保留，重试只登记第二个目标，不撤销或重复第一个目标

#### Scenario: Two requests submit separate drafts
- **WHEN** 两个独立请求各自明确提交一次复制
- **THEN** 两次操作拥有独立身份、来源和选择，即使来源相同也不错误合并；目标写入冲突按既有任务规则处理

### Requirement: Copy validation respects source and destination authority separately
系统 SHALL 将来源读取权限与目标写入权限分别检查。只读来源在允许复制时 SHALL 能复制到其他有效目标；目标的上传权限 SHALL 不隐含删除、重命名或越界写入权限。原生分享 SHALL 保守拒绝目标写入，不从底层设备权限推导上传权限；任务运行中 SHALL 持续遵守当前授权与临时文件清理约定。

#### Scenario: Read-only share is the source
- **WHEN** 用户选择可读取的分享文件作为来源，目标是已授权的可写位置
- **THEN** 复制不要求来源具有写入权限，也不删除或改变来源文件

#### Scenario: Upload-only destination conflicts with an existing file
- **WHEN** 目标只允许上传而所选冲突处理需要未授予的操作权限
- **THEN** 任务保留原文件并报告权限或冲突原因，不通过先删除原文件绕过权限

#### Scenario: Native Share is chosen as a destination
- **WHEN** 调用者绕过页面尝试受理原生分享目标
- **THEN** 复制路由或受理预检明确拒绝，且不借用底层设备客户端写入
- **AND** 分享读取授权失效时后续来源读取失败，并按现有清理机制处理临时内容
