## Why

当前正式插件把 `@folderspan/sdk`、完整 Compose 生成绑定和开发参考数据重复打进每个 `.fsplugin`，导致普通业务代码之外产生显著包体积、安装存储和启动解析成本。插件系统、Widget SDK 与 Canvas/Charts 尚未形成相关发布 tag，应在首次发布前把共享运行时收归宿主，并建立可演进、可验证的版本化模块契约，而不是发布后再背负自包含旧包兼容层。

## What Changes

- **BREAKING**：正式和开发构建不再把 `@folderspan/sdk` 及其受管子模块打进插件业务 bundle；`.fsplugin` 仅携带签名清单、插件业务模块、插件专属资源和签名。
- 新增宿主版本化 SDK 模块注册表，在 Native QuickJS 与 Web Worker 中以相同模块名称、依赖闭包和 ABI 代次提供 Widget、Material 3、Compose Graphics 与 Charts 运行时代码。
- Web 可见页面与后台插件统一在专用 Worker 执行，移除 Main 线程 QuickJS 执行路径；Main 只承载宿主 UI、远程位图及有界输入消息，消费结果通过异步确认返回。
- 扩展签名清单，记录构建实际使用的宿主运行时模块及 ABI 代次；安装、开发配对和启动均在执行作者代码前检查当前模块需求；不实现旧包兼容或升级/降级逻辑。
- 将 Compose 单体生成绑定拆为按包和能力加载的模块分片，基础 Widget 插件不得初始化未使用的 Graphics、Charts 或完整 Compose 声明集。
- 将完整 Compose API 索引和开发参考目录移出正式插件资源，归属应用内开发者中心、文档构建或测试夹具；`sdk-showcase` 只保留可运行示例和插件专属资源。
- 强化模块来源边界：插件包内相对模块、可信宿主 SDK 模块和底层 `folderspan` 桥接使用不同命名空间；作者业务模块不得直接导入底层桥接。
- 修订仍活跃的 `add-quickjs-plugin-system`、`add-plugin-development-mode-and-widget-sdk` 与 `add-plugin-canvas-and-charts` 规划，使其在归档前采用本变更的宿主 SDK 边界。

## Capabilities

### New Capabilities

- `plugin-host-sdk-runtime`: 宿主版本化 SDK 模块注册、可信模块解析、跨平台同源加载、按需依赖闭包与运行时隔离。
- `plugin-runtime-module-contract`: 插件签名清单中的宿主模块需求、ABI 有效性检查及当前未发布基线的直接切换。
- `plugin-sdk-package-boundary`: 开发工具 externalize 宿主 SDK、只打包插件代码与第三方依赖、开发握手校验及包体积边界。
- `plugin-developer-reference-catalog`: 完整 SDK/Compose 参考目录的宿主归属、按需读取、showcase 精简和测试资源边界。

### Modified Capabilities

无。相关插件基础、开发工具、Widget 与 Canvas/Charts 能力仍位于活跃变更中，尚未归档为主规范；本变更新增独立能力，并要求这些活跃变更在归档前消除冲突要求。

## Impact

- `plugin/tooling/`：esbuild external 规则、构建输入证明、清单生成、开发协议与诊断。
- `plugin/sdk/`、`plugin/graphics-api/`、`plugin/graphics-bindings/`：运行时模块清单、Compose 生成分片、ABI 元数据和兼容测试。
- `plugin/src/commonMain`、`quickjsMain`、`webMain`：清单模型、安装校验、模块解析、Native/Web 模块加载和 Worker 级缓存。
- `plugin/examples/sdk-showcase/` 与 `app/shared/`：开发参考目录归属、应用内开发者入口、正式示例资源和包体积验收。
- 现有未发布 `.fsplugin`、本地开发配对和示例产物需要重新构建；不为尚未发布的自包含 SDK 包增加正式兼容或迁移路径。
