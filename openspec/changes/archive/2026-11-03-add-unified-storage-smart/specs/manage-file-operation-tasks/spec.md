## ADDED Requirements

### Requirement: Multi-target groups preserve independent task results
批量和多目标操作 SHALL 由既有任务组成可追踪分组，保存组与子任务关联并展示按目标及条目的进度和汇总结果。汇总 SHALL 明确区分全部成功、部分成功、失败、取消及尚待核实，不以任一子任务成功代表全组成功，也不把多份目标传输量显示成单份源文件完成量。

#### Scenario: Two destinations have different outcomes
- **WHEN** 同组的一个目标完成，另一个目标失败
- **THEN** 组结果显示部分成功，两个子任务保留各自进度和结果

#### Scenario: Restore the task group after restart
- **WHEN** 应用恢复保存的多目标任务组
- **THEN** 组和子任务关联、目标快照及已完成结果仍可追踪，不重新创建成功任务

### Requirement: Batch control respects existing task and cleanup boundaries
批量暂停、继续、取消和重试 SHALL 只作用于所选组或条目允许的状态，并传递至实际子任务。重试 SHALL 限于失败或已核实可重试的条目；取消和删除 SHALL 沿用先停写、再按归属清理的规则，保留成功目标、源文件及组外任务。

#### Scenario: Cancel a partially completed group
- **WHEN** 用户取消已有一个目标成功的任务组
- **THEN** 尚未完成的子任务停止，已成功目标和源文件保留，组外任务继续原有状态

#### Scenario: Retry selected failures in a group
- **WHEN** 用户选择组内部分失败条目重试
- **THEN** 仅选中且可安全重试的条目执行，已成功条目及未选择的失败目标不重放
