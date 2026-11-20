# unified-storage/resumable-transfers Specification

## Purpose

定义统一存储的大文件传输、服务端上传会话和断点恢复行为，使网络中断、授权刷新或进程重启之后仍能安全继续，并明确各后端不支持续传时的实际限制。

## Requirements


### Requirement: Resumable uploads follow backend capabilities
系统 SHALL 按当前连接支持的上传方式处理大文件，遵守后端的文件大小、分片大小、对齐和并发约束，并保持内存使用有界。不支持字节级续传时 SHALL 明确说明只能重新传输当前文件，不得显示为已恢复偏移。

#### Scenario: Resume an interrupted upload
- **WHEN** 支持续传的上传已有部分数据获服务端确认且用户继续任务
- **THEN** 系统核对服务端进度后从尚未确认的位置继续，已确认字节不重复计入进度

#### Scenario: Backend supports file-level retry only
- **WHEN** 当前后端不支持可恢复的上传会话
- **THEN** 系统说明当前文件需要从头重试，其他已完成条目的结果保留

#### Scenario: Empty and large files
- **WHEN** 用户上传空文件或大于单次请求限制的文件
- **THEN** 空文件保持零字节，大文件使用受支持的有界传输方式，不将完整内容读入内存

### Requirement: Recovery validates source and destination identity
恢复 SHALL 绑定执行端、连接账号、远端文件或目标目录、源文件身份和有效会话。源文件变化、目标不匹配或账号更换时 SHALL 拒绝沿用旧偏移；会话过期时 SHALL 明确报告并通过安全重试重新开始当前文件。

#### Scenario: Source changes while paused
- **WHEN** 暂停后源文件的版本、长度或内容校验信息与记录不一致
- **THEN** 旧断点不被使用，系统显示源文件变化并要求重新开始该文件

#### Scenario: Upload session expires
- **WHEN** 服务端确认上传会话已过期
- **THEN** 系统标记该会话不可恢复，只清理确认属于该任务的未完成产物，保留其他已完成文件

### Requirement: Cancellation and uncertain completion preserve data
暂停和取消 SHALL 传递到底层传输；取消后 SHALL 停止实际写入并保留必要的清理依据。提交结果不确定时 SHALL 先核实远端结果，不得盲目重放提交、覆盖已完成文件或报告成功。

#### Scenario: Final submission response is lost
- **WHEN** 最后一次上传提交已发出但响应丢失
- **THEN** 系统查询可验证的远端结果；无法判断时显示结果不确定并保留恢复信息

#### Scenario: Cancel during a chunk upload
- **WHEN** 用户在分片写入期间取消任务
- **THEN** 实际写入结束后才允许清理，已完成条目和源文件不被删除
