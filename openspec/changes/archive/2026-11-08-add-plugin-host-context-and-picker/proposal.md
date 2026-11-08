# Proposal

## Why

插件目前无法复用应用内文件选择器，也无法准确查询宿主环境、能力和自己的权限；获取当前账号基本资料也缺少受授权约束的 SDK 入口。需要在开发阶段直接统一 SDK、宿主和构建清单契约，让插件根据实际环境提供入口，并只访问当前用户批准的数据。

## What Changes

- 增加 `runtime.getInfo()`，统一返回构建与宿主 SDK 版本、宿主类型及版本、平台、运行模式、API/模块 ABI、当前插件权限和能力状态。
- 增加 `fs.pick()`，复用现有全尺寸选择器，支持文件/目录、单选/多选和已有筛选约束；浏览与结果均受当前有效授权约束，不新增目录授权。
- 增加 `account.getCurrentUser()` 与 `account.read`；仅返回当前账号 UUID、昵称和头像，复用安装确认、授权与撤权流程。
- **BREAKING**：清单必填 `buildSdkVersion`，由 CLI/Studio 的实际 SDK 元数据生成；缺失或非法直接拒绝，不提供历史包兜底。
- 同步 Native、Web Worker、正式/开发实例和 CLI 模拟运行入口；构建版本与宿主版本分别取真实来源。
- 不增加兼容、迁移、备份、升级流程，不自动提升版本号；本变更只交付规划产物。

## Capabilities

### New Capabilities

- `plugin-runtime-info`：可信、无副作用的环境、能力和自身权限查询。
- `plugin-file-picker`：前台用户操作触发、限定有效授权范围的文件选择。
- `plugin-account-profile`：经过独立授权的当前账号基本资料读取。

### Modified Capabilities

- `plugin-host-api`：可信桥接增加 runtime/account 命名空间并维持统一错误与取消语义。
- `plugin-permissions`：权限集合增加 account.read，并纳入用户可见授权与撤权。
- `plugin-package`：清单增加必填构建 SDK 版本。
- `plugin-sdk-package-boundary`：从实际 SDK 元数据生成构建版本，保持宿主 SDK 外部化。

## Impact

涉及 `plugin/sdk`、`plugin/tooling`、插件宿主分发与清单校验、共享选择器及 Pro 会话接入。plugin/proMain 是独立 Git 子模块，但当前共用本仓 OpenSpec 根；后续实现分别维护对应仓库，不在子模块初始化新规范根。

配套变更：后端 `extend-plugin-package-sdk-contract`；Studio `support-plugin-host-context-and-picker`；文档站 `document-plugin-host-context-and-picker`。本仓新能力规格和 design.md 中的类型是这些变更的共同契约依据。无需新增用户资料服务或账号副本，不涉及 FolderSpanAdmin、宣传素材或数据库结构调整。
