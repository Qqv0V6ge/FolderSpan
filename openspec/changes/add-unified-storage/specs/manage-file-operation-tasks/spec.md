## ADDED Requirements

### Requirement: Cloud upload sessions belong to existing file tasks
可恢复上传 SHALL 归属既有文件任务和清单条目，记录其执行端、连接、目标、源身份及已确认进度。继续任务 SHALL 保留已完成条目并核实会话有效性；敏感上传会话地址和令牌 SHALL NOT 写入普通任务展示、日志或可同步的业务配置。

#### Scenario: Restart and continue a cloud transfer
- **WHEN** 执行端重启后用户继续包含有效上传会话的失败任务
- **THEN** 系统恢复原清单与条目关联，核对服务端偏移后继续，不重新上传已完成的其他条目

#### Scenario: Recover on the wrong Runtime
- **WHEN** 一个任务记录在不拥有其上传会话的其他 Runtime 上被使用
- **THEN** 系统拒绝复用该会话，不向新 Runtime 发送原账号的敏感传输凭据

### Requirement: Advanced transfers preserve cleanup and completion semantics
暂停、继续、取消、失败项重试及删除任务 SHALL 延用已有状态和清理边界。取消或失败 SHALL NOT 删除源文件、成功结果或其他任务产物；提交状态未知时 SHALL 保留核实与恢复信息。加密与版本恢复产生的临时内容 SHALL 同样按所属任务清理。

#### Scenario: Delete a partially successful upload task
- **WHEN** 用户删除部分成功的云盘上传任务并确认残留清理
- **THEN** 系统先停止实际写入，再仅清理确认归属该任务的未完成产物，保留已完成成果

#### Scenario: Retry one failed cloud file
- **WHEN** 用户只重试任务中的失败条目
- **THEN** 已完成条目不重复执行，失败条目使用核实有效的断点或明确的文件级重试方式
