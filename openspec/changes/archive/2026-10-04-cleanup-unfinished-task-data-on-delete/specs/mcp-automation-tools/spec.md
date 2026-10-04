## ADDED Requirements

### Requirement: MCP 删除终态任务必须执行残留清理并报告失败

`folderspan_tasks_delete` SHALL 保持现有工具名称、参数、权限及活跃任务不可删除的约束，对终态任务应用与界面一致的残留归属、写入停止和完成成果保护规则。清理成功 SHALL 移除任务及内部数据；清理失败 SHALL 返回稳定的工具错误及失败路径和原因，保留任务记录和清理依据。该工具 MUST NOT 在无交互环境中默认跳过清理，也 MUST NOT 等待界面弹窗选择。

#### Scenario: MCP 删除已取消的任务
- **GIVEN** 一个已取消任务存在可确认归属的未完成文件
- **WHEN** 有既有任务控制权限的客户端调用 `folderspan_tasks_delete`
- **THEN** 系统 SHALL 清理未完成产物并移除任务记录
- **AND** 系统 SHALL 保留已完成的文件

#### Scenario: MCP 删除时远端清理失败
- **GIVEN** 一个终态任务的远端半成品因端点离线无法清理
- **WHEN** 客户端调用 `folderspan_tasks_delete`
- **THEN** 工具 SHALL 返回稳定的清理失败错误以及失败路径和原因
- **AND** 任务记录及清理依据 SHALL 保留
- **AND** 系统 MUST NOT 启动或等待界面弹窗

#### Scenario: 客户端重试删除任务
- **GIVEN** 前一次删除请求仅清理成功部分条目
- **WHEN** 客户端重新调用相同任务的 `folderspan_tasks_delete`
- **THEN** 系统 SHALL 仅重试尚未成功的条目
- **AND** 全部成功后 SHALL 移除任务并返回成功结果

#### Scenario: 活跃任务依然不可直接删除
- **WHEN** 客户端请求删除仍在运行或暂停的任务
- **THEN** 工具 SHALL 返回既有的无效状态错误
- **AND** 系统 MUST NOT 开始清理或自动把该请求转换成取消操作
