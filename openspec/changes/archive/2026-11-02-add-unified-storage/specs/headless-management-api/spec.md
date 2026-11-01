## ADDED Requirements

### Requirement: Advanced storage operations are authenticated and session-owned
Runtime SHALL 为上传会话、原生历史版本和原生分享提供显式受保护的平台操作，保留现有鉴权、来源校验、正文上限、取消和会话租约规则。操作 SHALL 校验账号、文件和句柄归属，不接受其他会话或其他 Runtime 的资源，也不接收整套业务任务编排快照。

#### Scenario: Operate on another session's upload handle
- **WHEN** 已认证会话提交不属于自己的上传句柄
- **THEN** 操作被拒绝，不读取或修改该上传会话

#### Scenario: Read a large historical file
- **WHEN** Web 通过 Runtime 下载原生历史版本
- **THEN** 正文保持有界二进制传输，错误和进度返回共享业务，不将完整文件放入管理消息

### Requirement: Encryption material stays on the trusted execution host
受管加密文件的密钥处理 SHALL 在用户选定的 Runtime 内进行，浏览器普通业务记录 SHALL 仅保存不敏感的密钥引用和状态。恢复材料 SHALL 只通过显式鉴权、传输保护和有界处理的专用导入导出流程传递，不进入 URL、日志或普通平台事件。

#### Scenario: Browser inspects encryption status
- **WHEN** Web 查询加密目录的可用状态
- **THEN** 返回是否已解锁及必要引用，不返回明文密钥或恢复口令

#### Scenario: Runtime session is lost during a write
- **WHEN** 加密上传或分享变更发出后管理会话断开
- **THEN** 系统遵守资源租约并报告失败或结果不确定，不以新会话盲目重放写入
