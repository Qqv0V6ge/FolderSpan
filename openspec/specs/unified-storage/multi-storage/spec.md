# unified-storage/multi-storage Specification

## Purpose

支持同一批来源文件复制到多个独立存储目标，保持每个目标的任务、进度与恢复状态可追踪，并在部分失败、取消和源文件变化时保护源文件及已完成成果。

## Requirements

### Requirement: Multi-target copies snapshot exact endpoints
用户 SHALL 能选择两个或更多不同的有效写入目标。提交时 SHALL 固定源条目身份、来源版本或校验信息、目标连接和目标位置，拒绝重复的有效目标及既有同位置或嵌套禁用配置。运行中的任务 SHALL 不因推荐、默认目标或连接显示名称变化而改投其他位置。

#### Scenario: Upload one selection to two accounts
- **WHEN** 用户提交同一批文件到两个有效云盘账号
- **THEN** 两个目标各自产生独立执行和结果，均引用同一批来源快照

#### Scenario: Source changes between destinations
- **WHEN** 第一个目标完成后原始源文件发生变化
- **THEN** 后续受影响条目明确失败或要求重新创建任务，不把不同内容都报告为同一版本成功

### Requirement: Partial success and retry are per destination
系统 SHALL 展示各目标及汇总的进度、成功、失败、取消和不确定结果。一个目标失败 SHALL 不撤销其他目标的成功结果；重试 SHALL 仅处理用户选择的失败目标或条目，保留其有效断点。结果不确定的写入 SHALL 先核实再决定能否重试。

#### Scenario: One destination is offline
- **WHEN** 某目标失联而另一个目标上传成功
- **THEN** 汇总显示部分成功，已完成目标的文件和源文件保持不变

#### Scenario: Retry the failed destination
- **WHEN** 用户重试该组任务的失败目标
- **THEN** 仅失败目标的相应条目重新执行，成功目标不再次上传
