## ADDED Requirements

### Requirement: Backup policies reuse existing sync controls
系统 SHALL 在既有同步管理入口配置和管理备份规则，沿用过滤、计划、并发限制、暂停、立即运行、取消和失败项重试。每个目标 SHALL 对应可追踪的单向执行，不增加另一套互不关联的调度状态；运行记录 SHALL 关联规则版本、本次目标和各目标结果。

#### Scenario: Pause a backup policy
- **WHEN** 用户暂停已启用的备份规则
- **THEN** 之后的计划触发被跳过，已有运行通过原有控制入口继续管理

#### Scenario: Inspect a partial backup
- **WHEN** 用户打开一个部分成功的备份运行
- **THEN** 显示各目标的结果、失败原因及可重试条目，而不是单一成功标记

### Requirement: Editing policies preserves active run snapshots
备份规则的编辑、默认目标变化或推荐排序变化 SHALL 不修改已经接受的运行。目标规则 SHALL 仅在规则已配置的候选集合内解析；缺失匹配目标时 SHALL 记录未执行原因，不自动扩大集合或启用其他账号。

#### Scenario: Edit destinations while a run is active
- **WHEN** 用户在规则运行期间修改其目标集合
- **THEN** 当前运行保留原目标快照，新目标只作用于后续运行

#### Scenario: No configured target is eligible
- **WHEN** 规则的全部候选目标离线、失权或不满足已知大小限制
- **THEN** 本次运行显示不能执行的原因，不向候选集合外的目标备份
