# Proposal

## Why

后端已提供 `account-deletion.v1` 本人申请、撤回和到期失效能力，运行端仍只有资料、安全与登录设备管理，用户无法完成或了解注销流程。需要在 Android、Desktop、iOS、Web JS/Wasm 的共享账号界面接入，并防止既有缓存、配置同步与账号连接在注销限制后继续使用旧身份。

## What Changes

- 新增本人已发布插件下架、收益/人工结算记录与交易历史管理页面，并从注销阻断进入处理；不新增服务端付款/提现流程。
- 从个人资料页进入注销页面，查询权威条件、说明下架插件/结算/交易/工单阻断，使用当前密码与明确确认申请；展示固定截止、处理中状态并支持截止前显式撤回。
- 对接既有四个本人 REST，区分客户端幂等 ID 与服务端申请 ID，处理断线结果未知、重复操作、会话切换和其他客户端撤回。
- 新增账号生命周期状态，限制个人资料/头像/语言偏好、云设置、插件开发/发布、新交易、新工单和账号在线任务；保留读取、安全操作、撤回及独立本地文件功能。登录不自动撤回，到期不依赖页面计时器或周期轮询放行。
- 暂停受限账号的自动云写入，按原账号保留待同步内容；只有权威确认恢复 active 后才能恢复，不把旧任务交给新 UUID。
- 补齐中英文、密码与幂等记录边界、共享 UI 和平台验收；后端关闭或未知契约时显示不可用，不能由客户端打开申请入口。

## Capabilities

### New Capabilities

- `account-deletion-client`：本人注销条件、密码确认、申请、固定截止与显式撤回的客户端流程。
- `account-lifecycle-client-access`：生命周期驱动的云写入限制、身份隔离、到期会话收敛及本地数据保护。

### Modified Capabilities

- `sync-pro-configuration-settings`：自动上传以可写生命周期为前提，冷静期暂停、撤回后按原账号重新确认再续传。

## Impact

- 预计涉及 `proMain` 的 UserApiService、用户仓库、AuthorizedUserRequestExecutor、SessionManager、资料页路由与 ViewModel，以及 DeviceSettingsSyncService、插件/商城/反馈/Agent/WebRTC 和账号设备信任的调用入口；语言资源沿用 `core/src/commonMain/libres/strings/`。
- 仅消费后端 `/api/v1/user/account-deletion` 四个接口，不调用内部 Participation、后台数据库或物理删除接口，不新增服务端注销条件；后端规则登记保持原状态。
- 配套后端：`file-manager` 的 `add-account-deletion-lifecycle`，契约基线 `e0906a3`；说明见其 `docs/common/account_deletion_contract.md`。Studio 对应提案为 `add-studio-account-deletion`，共享账号状态由服务端裁决。
- 不删除本地文件、书签、插件数据或未同步配置，不实现 FileManagerAdmin，不修改既有插件 SDK/包格式。客户端实施和平台验证记录见 implementation.md；外部后台未交付，后端新申请入口仍关闭，真实启用单独验收。
