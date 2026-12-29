# Proposal — FolderSpan v2.1 插件扩展平台

## Why

提案启动时，QuickJS 插件可以制作页面，但文件菜单到页面需要自行传递状态，预览、搜索、存储来源和后台处理缺少统一接入方式。v2.1 要让开发者通过组合稳定的扩展点和宿主服务实现新功能，让用户能看懂、选择并撤销每一项接入。

## What Changes

- P0 建立声明式贡献、命令、事件、Provider、能力查询与委托边界。保留现有页面、动作、目录授权、签名和精确模块 ABI 检查。
- P1 将命令接入原生界面，打通临时选择、开页、返回、快捷键、任务进度和取消。交付 Markdown 预览、批量改名预演、照片属性三个独立插件。批量改名提交等待所有目标平台满足相同的原件保护条件。
- P2 补齐应用与窗口、嵌入视图、文件和媒体处理、分层数据、实时网络、设备和系统交互。让重型处理在宿主执行。
- P3 交付受限事件、目录监听、条件工作流、去重、恢复与停用管理。
- P4 交付动态文件来源、专业 Provider、插件服务协作，以及关闭所有 Web 页面后仍能执行授权命令与自动化的 Headless Pro。普通版行为保持不变。
- 五阶段都属于交付范围。CLI、Studio、参考文档与真实宿主按相同阶段验收。开发基线变更后用匹配工具重建受影响包，拒绝不兼容的模块，不静默升级授权。

## 当前进展（2026-12-27）

首页已接入插件搜索、分页和结果展示，仍需用真实第三方 Provider 复验。跨插件命令与 Provider 请求已接入宿主，公开 SDK 契约中的规划标记与权限声明仍需核对。正式存储、系统面板结果、动态来源事务写入、双向同步和 Headless Pro 独立执行均有未完成项。各阶段的交付目标见上文，已验证范围与后续工作见[验收记录](verification.md)和[任务清单](tasks.md)。

## Capabilities

### New Capabilities

- `plugin-extension-points` 扩展位置、条件匹配、批量渲染、用户排序与回退。
- `plugin-commands` 统一命令、调用上下文、委托、取消与结果。
- `plugin-providers` 宿主反向调用及各类提供器的发现、选择、隔离和降级。
- `plugin-navigation` 页面启动参数、返回值、深层链接、窗口和应用生命周期。
- `plugin-tasks` 插件与宿主任务的进度、归属、控制和恢复。
- `plugin-file-processing` 流式文件、批量计划、搜索、文本、文档与媒体引擎。
- `plugin-system-services` 应用、系统、设备、交互和媒体采集。
- `plugin-network-services` HTTP 扩展、长连接、上传下载、OAuth 与凭据使用。
- `plugin-data-storage` 同步、本地、会话、安全、缓存、数据库和私有文件分区。
- `plugin-automation` 事件订阅、文件监听、工作流和持久调度。
- `plugin-virtual-filesystems` 第三方文件来源的只读、读写、传输和同步。
- `plugin-services` 跨插件命令、类型化服务、版本协商、依赖与数据委托。
- `headless-plugin-execution` Rust Pro 独立无界面执行和持久授权。

### Modified Capabilities

- `plugin-package` 签名清单扩展、升级与贡献注册的一致性。
- `plugin-developer-tooling` 单一配置、契约生成、示例与兼容检查。
- `plugin-widget-sdk` 纯后台入口和受管嵌入式 Widget。
- `plugin-quickjs-runtime` 新激活时机、空闲与资源回收。
- `plugin-runtime-info` 分操作、资源和平台报告能力。
- `plugin-permissions` 新增权限和用户操作触发的临时授权。
- `plugin-file-actions` 现有动作适配和显式临时选择入口。
- `plugin-endpoint-sdk` 受限远端能力及动态来源发现。
- `headless-runtime` 限定 Pro 的后台执行例外。
- `headless-management-api` 鉴权管理、任务核对和撤销协议。

## Impact

涉及私有 `plugin/` 的 SDK、tooling、运行时和示例，客户端 `app/shared`、`core` 的文件网关、任务及界面，Rust Headless 管理协议与 Pro 专属执行器。公开仓库只同步可公开的接口、通用服务和测试，继续支持无插件构建。涉及文件、网络、后台和插件间数据共享的功能在交付前同步双语协议与权限说明。

配套 [Studio 提案](../../../../folderspan-plugin-studio/openspec/changes/expand-plugin-sdk-platform/proposal.md) 和[文档站提案](../../../../folder-span-docs/openspec/changes/expand-plugin-sdk-platform/proposal.md) 分别维护本仓库之外的实现与验收。并行变更 `add-mcp-plugin-tools` 定义委托参数，`expand-mcp-full-application-control` 负责鉴权和持久操作记录。本分支只提供 SDK 内部受限执行和回执接口，主控合入后接入适配器。与 `add-sync-rule-marketplace` 保持数据和可执行代码分离。
