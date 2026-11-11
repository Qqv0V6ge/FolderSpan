# Spec Delta

## MODIFIED Requirements

### Requirement: Advanced actions report availability and lifecycle honestly
Web SHALL 明确区分能力不支持、尚未授权、权限不足、密钥未解锁、密码错误、数据损坏和结果不确定。断线、刷新或关闭页面 SHALL 保持既有任务生命周期约束，不保证浏览器拥有的调度继续，也不得将失败写入回退为浏览器本地成功。新密码位置 SHALL 使用紧凑的密码解锁入口，不提供旧格式恢复或备份操作。

#### Scenario: Encrypted storage is locked
- **WHEN** 当前 Runtime 没有可用的解密密钥
- **THEN** 新密码位置通过设置密码入口输入该位置密码解锁，旧开发态加密格式报告不支持，不提供备份或兼容入口
- **AND** 不以空文件、空列表或密文内容冒充正常读取，不要求新模式先在 Runtime 本地选择恢复文件

#### Scenario: Browser closes during a scheduled sync
- **WHEN** 用户关闭承担业务调度的 Web 页面
- **THEN** 系统不承诺该调度继续运行，重新连接后核实先前任务状态再决定是否重试

## ADDED Requirements

### Requirement: Encryption passwords are transient inputs to the selected Runtime
Web SHALL 只向当前已选择、认证且经受保护 HTTPS 或 loopback 通道连接的 Runtime 提交内容密码。密码只可短暂存在于当前未保存表单或解锁对话框内存中，保存/解锁提交完成、取消或上下文失效时 SHALL 清除；不得进入浏览器持久业务存储、URL、日志、普通配置同步或 OAuth 服务。密钥派生、主密钥保存及文件加解密 SHALL 在 Runtime 执行。

#### Scenario: Set a password for a new network entry
- **WHEN** Web 用户在尚未保存的新连接中设置密码并提交保存
- **THEN** 当前 Runtime 完成位置验证或创建以及密码包装，浏览器只持久保存按该 Runtime 隔离的位置引用和启用状态
- **AND** 浏览器不持久保存密码或明文密钥，不要求先保存再重新编辑

#### Scenario: Refuse a password operation over remote plaintext HTTP
- **WHEN** Web 通过非 loopback 的明文 HTTP 连接 Runtime 并尝试设置或提交内容密码
- **THEN** 密码操作在发送前被拒绝并提示使用受保护通道
- **AND** 不将密码放入 URL、其他服务或浏览器本地替代流程

#### Scenario: Password or setup fails
- **WHEN** Runtime 返回密码错误、元数据损坏、空间不足或初始化失败
- **THEN** Web 展示对应状态，不把连接测试成功解释为加密已经启用
- **AND** 不自动以明文重新上传，不在错误日志中包含密码或明文密钥

### Requirement: Runtime changes invalidate encryption context
内容加密草稿、请求及解锁结果 SHALL 绑定当前 Runtime 会话和确切远端位置。切换 Runtime、目标位置、账号或会话失效时 SHALL 使旧输入和响应失效；新的 Runtime 必须独立认证及解锁，不能复用旧目标密钥。断线后的不确定写入 SHALL 先核实原操作，不自动跨目标重放。

#### Scenario: Switch Runtime while a password request is in flight
- **WHEN** 用户向 Runtime A 提交解锁后切换至 Runtime B，A 的响应随后到达
- **THEN** A 的响应不改变 B 的表单、位置引用或解锁状态，旧输入被清除，B 独立认证和解锁

#### Scenario: Refresh the browser or lose the session
- **WHEN** 用户刷新页面、退出会话或当前 Runtime 会话失效
- **THEN** 持久配置按原 Runtime 隔离恢复，但浏览器不恢复密码草稿或宣称位置已经解锁
- **AND** 再次访问先查询当前 Runtime 的实际状态，未解锁时要求输入密码

#### Scenario: Disconnect during publication
- **WHEN** Web 在远端对象或认证提交发布期间与 Runtime 断线
- **THEN** 当前任务显示失败或结果不确定，不自动切换到另一 Runtime、账号或浏览器本地重放
- **AND** 重连后按原操作身份核实提交状态，不先删除源或既有目标
