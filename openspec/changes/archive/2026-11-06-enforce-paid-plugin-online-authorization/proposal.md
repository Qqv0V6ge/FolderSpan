# Proposal

## Why

当前从文件安装只验证包和发布者签名，运行入口没有检查当前账号的购买权益，导致原包转发和“A 登录安装后切换 B”均可继续使用。需要在共享宿主统一约束安装与执行，同时明确告知用户付费插件为什么被阻止以及如何恢复。

## What Changes

- **BREAKING**：付费正式插件必须使用平台认证的受控包，并保持购买账号登录及持续联网；免费独立插件按自身原有权限运行。
- 所有正式安装入口及实际执行入口共用在线授权状态，覆盖页面、文件动作、闹钟、通知、定时器、Promise 回调、宿主调用和 Headless 运行。
- 三个月凭证只用于在线识别，不能替代当前权益；退款或断网后正常官方客户端最迟 5 秒停止，退出或切换账号在本机立即阻止旧会话新执行。
- 引入持久、明确的阻断页和状态提示：写出插件名、原因及恢复动作；运行中中断给出显著提示，关闭提示不恢复权限，不以 Snackbar、灰色按钮或错误码作为唯一反馈。
- CLI 与宿主同步最终签名清单和受控分发契约，开发会话保持隔离，不能将开发模式视为正式授权。
- 开发阶段直接实现最终格式；不安排兼容、升级、迁移或备份，不自动提升版本。

## Capabilities

### New Capabilities

- `paid-plugin-online-authorization`：宿主在线授权、账号与设备绑定、5 秒停用、异步隔离和可理解的运行状态。

### Modified Capabilities

- `plugin-package`：区分独立包与在线受控包，正式侧载也必须执行购买校验。
- `plugin-quickjs-runtime`：按需启动与持续执行受在线租约约束。
- `manage-plugins`：安装和详情展示明确、持久、可操作的授权阻断信息。
- `plugin-marketplace-acquisition`：购买前披露持续联网要求，付费安装取得本机账号授权。
- `plugin-developer-tooling`：配置和签名覆盖在线许可模式，区分作者送审产物与买家分发产物。
- `account-lifecycle-client-access`：账号退出和截止停止付费运行能力，同时保护独立本地文件及原账号成果。

## Impact

- `plugin/src/commonMain` 的包解析、仓库、运行管理、宿主桥接、闹钟和引擎入口；必要的平台设备证明与安全存储适配。
- `proMain` 的会话/联网授权接入、商城安装与状态；共享插件页、商城确认及 Headless 反馈；不把 Pro 缺失解释为付费放行。
- `plugin/tooling` 的构建配置、包契约和验收夹具；跨平台真实停用与可访问性测试。
- 实施时同步 `docs/product/plugin-signing.md`、相关开发说明及配置指定的插件教程；本轮只创建规划产物和文档索引。
- 依赖服务端 `provide-paid-plugin-online-authorization`；与 Studio、FileManagerAdmin 的独立提案使用相同字段、错误语义和验收时限。
