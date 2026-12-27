# Spec Delta

## MODIFIED Requirements

### Requirement: Headless process starts only platform infrastructure

Headless Runtime SHALL 启动日志、鉴权、静态资源与平台 HTTP 监听，并提供管理协议约定的文件、网络、TLS 和监听能力。为已受理的 URL 下载，宿主 SHALL 提供独立的任务记录、检查点恢复和执行。宿主不得依赖共享 UI 模块，不创建共享业务数据库、TaskState、SyncState、DeviceState、FileShareState 或账号业务调度器。Desktop SHALL 保留本地业务生命周期。仅 Pro 构建 SHALL 提供独立、默认关闭的受限插件执行服务，在用户明确授予有效后台执行权后可无浏览器运行。该服务仅处理获准插件工作，不得启动通用客户端调度器。

#### Scenario: Start without a browser
- **WHEN** Headless Runtime 完成启动且没有浏览器登录
- **THEN** Web HTTP 服务可接受登录
- **AND** 先前受理的 URL 下载记录可恢复，并验证继续条件
- **AND** 无窗口或托盘，也不启动通用任务、同步或分享调度器

#### Scenario: Pro 冷启动恢复已授权工作
- **WHEN** Pro 重启且没有浏览器连接，先前批准的后台任务达到执行条件
- **THEN** 只恢复重新校验成功的插件工作，管理服务和持久下载保持可用，无任何用户界面

#### Scenario: 普通版启动
- **WHEN** 普通版面对包含 Pro 插件记录的数据目录
- **THEN** 不加载私有执行器、调度插件、修改其记录或公布后台插件能力
