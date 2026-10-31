## ADDED Requirements

### Requirement: Web 存储访问依赖所选 Runtime

Web SHALL 通过已选择并认证的 Runtime 使用新增存储、发起授权并查询结果；浏览器只保存按 Runtime 隔离的非敏感账号引用及业务配置，长期凭据 SHALL 不进入浏览器业务存储。

#### Scenario: 切换 Runtime

- **WHEN** 用户从 Runtime A 切到 Runtime B
- **THEN** A 的授权状态和账号引用不会授权 B；B 单独认证及加载其账号状态。

#### Scenario: 授权配置缺失

- **WHEN** 所选 Runtime 缺少服务商注册配置
- **THEN** Web 显示配置未就绪，不回退为浏览器直接调用云盘接口。
