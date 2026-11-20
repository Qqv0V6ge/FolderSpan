## ADDED Requirements

### Requirement: 存储授权与凭据的平台操作

Runtime SHALL 提供受既有显式会话鉴权保护的存储授权、状态、取消和账号引用操作。Web 的长期凭据 SHALL 留在 Runtime 安全存储中，跨会话或跨 Runtime 的账号句柄 SHALL 不可复用，响应和日志 SHALL 不泄露凭据。

#### Scenario: Web 请求授权

- **WHEN** 有效管理会话发起云盘授权
- **THEN** Runtime 建立会话所属的授权上下文并返回非敏感入口和状态。

#### Scenario: 拒绝跨目标句柄

- **WHEN** 另一 Runtime 或无效管理会话使用账号引用
- **THEN** 请求被拒绝且不触发存储访问。

### Requirement: 新增后端使用既有有界传输

新增后端 SHALL 沿用平台网络操作及有界目录/正文传输路径，保留取消、权限和资源释放语义。

#### Scenario: Web 下载新增后端文件

- **WHEN** 浏览器通过 Runtime 下载大于一个分块的文件
- **THEN** Runtime 访问后端并有界传输，进度和失败正确返回，共享连接不会泄露到其他会话。
