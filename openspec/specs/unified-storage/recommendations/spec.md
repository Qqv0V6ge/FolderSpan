# unified-storage/recommendations Specification

## Purpose

移除推荐目标界面与全局默认上传目标，备份使用用户手动选择的连接和目录；保留已有推荐任务的执行配置，避免界面移除时自动改变写入范围。

## Requirements

### Requirement: Backup destinations are selected manually
备份编辑页 SHALL 允许用户先选择网络连接，再选择其中的目录，并维护可移除和调整顺序的目标列表。新建及编辑保存的任务 SHALL 使用全部手动选定的目标，不再启用自动推荐选择。

#### Scenario: User adds a backup destination
- **WHEN** 用户点击“添加目标”，选择连接并确认目录
- **THEN** 该目录加入目标列表，不自动选择或替换其他目标

#### Scenario: No connection is configured
- **WHEN** 用户打开目标连接列表但尚未添加网络连接
- **THEN** 列表提示目标网络磁盘不存在，不显示推荐目标弹窗

### Requirement: Recommendation controls are removed
网络管理页 SHALL NOT 提供默认上传目标入口或默认目标摘要。备份编辑页 SHALL NOT 提供推荐目标弹窗、排名展示、刷新推荐信息或自动选择推荐目标的开关。

#### Scenario: User opens network management or backup editing
- **WHEN** 用户打开网络管理或备份编辑页
- **THEN** 页面不提供默认上传目标与推荐选择入口，备份目标通过连接和目录手动添加

### Requirement: Existing task execution and destination validation are preserved
移除界面 SHALL NOT 自动修改已有任务的目标或推荐配置。用户编辑保存旧推荐任务时 SHALL 改为手动目标配置，并遵守现有定义变更确认。保存任务前 SHALL 继续核对目标连接身份、读写权限和目录，执行前 SHALL 继续检查已知文件限制，不自动改投其他账号。

#### Scenario: User cancels a legacy task edit
- **WHEN** 用户取消旧推荐任务的定义变更确认
- **THEN** 原任务的推荐配置与目标保持不变

#### Scenario: Destination loses write access
- **WHEN** 保存或执行任务前目标账号失权或目录变为只读
- **THEN** 该目标的写入被阻止并显示原因，不自动改投其他账号
