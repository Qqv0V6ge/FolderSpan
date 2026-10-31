## ADDED Requirements

### Requirement: Default storage is a scoped stable destination
用户 SHALL 能在现有网络管理入口选择或切换默认上传目标，保存稳定连接、盘或资料库及目标目录引用。原生配置属于当前应用配置，Web 配置按 Runtime 隔离；会话连接的默认选择 SHALL 仅在当前会话有效。切换 SHALL 只影响之后创建的操作，不修改在途任务或已保存规则的目标。

#### Scenario: Change the default during an upload
- **WHEN** 上传正在写入目标 A，用户将默认目标改为 B
- **THEN** 当前任务继续使用 A，之后新建且未显式选目标的操作预选 B

#### Scenario: Switch between Runtime addresses
- **WHEN** 用户从 Runtime A 切换到 B
- **THEN** 加载 B 所属的默认选择，不复用 A 的账号或目录引用

### Requirement: Invalid defaults do not redirect writes silently
默认目标在预选和任务提交时 SHALL 校验存在性、授权和写权限。目标被移除、失权或变为只读时 SHALL 显示失效并要求重新选择，不得静默回退到其他账号、任意根目录或本地位置。

#### Scenario: Default connection is deleted
- **WHEN** 用户移除当前默认目标的连接后发起上传
- **THEN** 系统提示默认目标不可用，不向另一个同名连接写入

#### Scenario: Default is session-only
- **WHEN** 以会话连接为默认目标的应用会话结束
- **THEN** 下一次启动不恢复该失效选择，也不创建持久化凭据或连接
