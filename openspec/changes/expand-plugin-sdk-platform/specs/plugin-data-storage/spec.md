# Spec Delta

## Purpose

让作者按敏感程度、持久时间和设备范围选择存储，使用户明确哪些内容参与同步、可以清理或在会话结束后释放，并防止凭据和临时引用跨域传播。

## ADDED Requirements

### Requirement: 七类存储的可见性

storage.sync SHALL 与已有 storage KV 使用同一账号、配额、离线、删除与恢复语义。storage.local、storage.session、storage.secure、storage.cache、database 和 fs.private 分别为设备持久值、会话值、安全引用、可回收缓存、独立数据库和现有私有目录，均不进入 KV 同步。保留 fs.getPrivateDirectory。

#### Scenario: 设备切换
- **WHEN** 正式插件在两台设备登录同账号并完成同步
- **THEN** 仅可同步的 KV 到达另一设备，私有文件与其他分区仍限原设备。

#### Scenario: 会话终止
- **WHEN** 用户退出执行身份或停止对应插件会话
- **THEN** 会话数据释放，缓存丢失可重建，设备持久值按身份隔离保留。

### Requirement: 安全分区和数据库

storage.secure SHALL 支持受限凭据的保存、使用、轮换与删除，禁止明文降级、导出到日志或跨插件复制。database 支持参数化读写、事务、分页与版本迁移，限制大小、执行时间和并发，不得打开任意数据库路径。

#### Scenario: 系统凭据服务不可用
- **WHEN** 插件保存第三方授权材料
- **THEN** 返回 unsupported 或可恢复的不可用原因，不退回普通 KV。

#### Scenario: 升级失败
- **WHEN** 数据库迁移中断或超出配额
- **THEN** 未提交写入回滚，保留可恢复原数据及失败原因。

### Requirement: 用量和清理控制

宿主 SHALL 区分正式安装和各开发工程，展示分区用量及清理影响。清理缓存不得删除数据库，卸载清除本地数据、凭据引用及临时许可，云端副本遵循现行同步与删除规则。

#### Scenario: 卸载后重装
- **WHEN** 插件曾持有登录凭据、离线数据库和同步偏好
- **THEN** 原凭据和本地数据库不恢复，恢复同步偏好不会重授目录或后台权。
