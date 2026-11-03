# unified-storage/backup Specification

## Purpose

让用户通过显式规则配置来源、筛选、目标和运行计划，在既有同步与任务能力上自动产生可追踪的备份，避免重复执行，并明确原生运行端和 Web 的生命周期限制。

## Requirements

### Requirement: Backup rules are explicit and non-destructive
备份规则 SHALL 保存稳定来源与目标引用、过滤条件、计划、冲突策略和启用状态，允许指定一个或多个目标及在已授权候选集合内的目标选择规则。系统 SHALL 在启用前校验可执行计划，完成后保留源文件，不因源端删除而自动删除备份目标内容。

#### Scenario: Run a filtered multi-target backup
- **WHEN** 已启用规则到达计划时间且来源与目标有效
- **THEN** 系统按过滤条件复制符合条件的条目到本次已固定的目标，记录各目标结果

#### Scenario: Source file is removed before the next run
- **WHEN** 之后的来源快照不再包含先前文件
- **THEN** 既有备份文件保留，不生成镜像删除操作

### Requirement: Backup runs are deduplicated and lifecycle-aware
同一规则 SHALL 不并发产生重复活动运行；每次运行 SHALL 保留规则及目标快照、触发原因和结果。失权、离线或空间不足 SHALL 明确反馈，不改投未配置目标。停用规则 SHALL 阻止之后触发，当前运行通过既有任务控制。系统 SHALL 不承诺应用被系统停止或 Web 页面关闭后仍继续调度。

#### Scenario: Scheduled trigger overlaps a manual run
- **WHEN** 同一规则已有活动运行又收到计划或手动触发
- **THEN** 系统拒绝或合并重复触发，不创建同一批目标的重复副本

#### Scenario: Web-owned backup page closes
- **WHEN** 用户关闭承担该规则调度的 Web 页面
- **THEN** 系统不把规则静默迁移到 Runtime 后台，重新登录后先核对历史状态
