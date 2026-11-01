## ADDED Requirements

### Requirement: Web exposes advanced storage through the selected Runtime
Web SHALL 在既有共享文件、网络、同步与任务入口展示续传、历史版本、分享和加密状态，按所选 Runtime 返回的实际能力开放操作。平台 IO 与长期凭据 SHALL 留在 Runtime；业务编排与浏览器按 Runtime 隔离的配置 SHALL 延用现有职责。

#### Scenario: Open a file's version history
- **WHEN** 所选 Runtime 和账号支持该文件的原生版本
- **THEN** 共享界面显示可用历史并通过该 Runtime 执行经确认的恢复

#### Scenario: Change Runtime while an upload is interrupted
- **WHEN** 用户从 Runtime A 切换到 B
- **THEN** A 的账号、上传句柄和解密状态不作用于 B，B 独立认证并加载自己的配置

### Requirement: Advanced actions report availability and lifecycle honestly
Web SHALL 明确区分能力不支持、尚未授权、权限不足、密钥未解锁和结果不确定。断线、刷新或关闭页面 SHALL 保持既有任务生命周期约束，不保证浏览器拥有的调度继续，也不得将失败写入回退为浏览器本地成功。

#### Scenario: Encrypted storage is locked
- **WHEN** 当前 Runtime 没有可用的解密密钥
- **THEN** 相关操作显示解锁或恢复入口，不以空文件或密文内容冒充正常读取

#### Scenario: Browser closes during a scheduled sync
- **WHEN** 用户关闭承担业务调度的 Web 页面
- **THEN** 系统不承诺该调度继续运行，重新连接后核实先前任务状态再允许继续
