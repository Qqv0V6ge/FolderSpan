# Proposal

## Why

远端开发者平台已经提供云端工程、开发会话和构建中继，FolderSpan 仍需接入平台开发 URL，才能让 Studio 的工程在不同网络的真实宿主中运行。本提案承接维护在独立 Studio 项目的 [add-plugin-developer-platform](/home/webb/FolderSpanProjects/folderspan-plugin-studio/openspec/changes/add-plugin-developer-platform/proposal.md) 中尚未实施的宿主任务，复用现有开发实例、权限和 DevTools 能力。

## What Changes

- 在开发页支持粘贴或打开可信 HTTPS 开发 URL，预览项目与权限，由用户确认后配对；继续支持现有本地 CLI。
- 接入一次性票据、Ed25519 设备证明、有限租约和 WSS 中继，按会话、epoch、设备和构建版本隔离。
- 校验完整构建摘要、清单和资源，再使用现有状态恢复与热重载；新权限需要再次确认，失败保留上一成功实例。
- 上报真实运行版本、日志和错误，接通已支持的重载、重启及检查能力；不把本地 DevTools 的断点能力直接声明成云端协议能力。
- 撤销、租约到期或中继换代立即停止相应开发实例；短暂断网只在有效租约内恢复。
- 补齐中英文、可访问状态和各平台的真实跨网络验证记录。

## Capabilities

### New Capabilities

- `plugin-cloud-development`：可信平台 URL、设备证明、租约、中继、构建接收与云端调试连接。

### Modified Capabilities

- `plugin-development-mode`：区分本地 CLI 重连与云端租约、epoch 失效后的停止及重新配对。

## Impact

- 本仓库的插件开发页面、平台链接入口、插件子模块开发传输与实例管理、语言资源、测试和产品文档；实现时按现有模块边界定位，不新增业务后端。
- 按用户本次指定，后端权威契约位于 `/home/webb/FolderSpanProjects/folder-span` 的 `services/plugin/definition/developer.api`、`docs/swagger/plugin/swagger.json` 和 `docs/services/plugin_developer_platform.md`。
- 配套 Studio 提案：`/home/webb/FolderSpanProjects/folderspan-plugin-studio/openspec/changes/add-studio-developer-platform/`，负责 `/connect` 网页落地、作者侧构建与设备控制。
- `add-plugin-devtools` 继续拥有检查器和运行时调试实现；`add-plugin-i18n` 继续拥有插件内容翻译；商城任务继续拥有购买和正式安装。本提案只连接云端开发链路，不改这些任务的完成状态。
- 实际开发域名、OSS、Nacos、网关部署属于后端环境依赖；缺少真实环境时保留联合验收，不把模拟测试当作真机通过。

## Non-goals

不实现 Studio、商城、云端编译、自动执行陌生链接、正式插件远程调试或新的包格式。宿主实现和本地协议验证已开展，源码、构建和真实设备验收分别以 tasks.md 的证据记录为准。
