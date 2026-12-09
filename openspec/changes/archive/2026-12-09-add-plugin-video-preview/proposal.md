# Proposal

## Why

插件可以选取和读取视频文件，但要观看仍须离开插件，系统打开文件也不能在全部平台提供同样的体验。接入 Nucleus Media Player，让插件在一批交付的所有 FolderSpan 图形客户端中请求应用内视频预览。

## What Changes

- 在公开 SDK 增加 `ui.openVideoPreview(ref: FileRef): Promise<void>`。用户从插件按钮或文件菜单主动触发后，播放界面由宿主管理并归属发起操作的窗口或独立插件容器。支持打开、播放、暂停、拖动进度和关闭，不要求插件自行绘制播放器。
- 首批支持 Android、iOS、Windows/macOS/Linux 桌面端各自的 x64 与 ARM64，以及 Web JS/Wasm。移动端用 Android 模拟器和 iOS ARM64 模拟器运行实际客户端验收，桌面端用各架构可运行的构建产物验收。以同一个 H.264/AAC MP4 验证各目标，缺失 Linux 系统 GStreamer 或所需解码器时说明原因，不用外部应用、下载或 Studio 模拟充当应用内播放。
- 原生宿主仅播放已获 `files.read` 和当前目录授权的本地文件。Web JS/Wasm 补齐经浏览器用户主动选择、在当前会话授权的本地媒体引用，不接受桌面绝对路径。宿主为播放器管理可跳转的受控媒体源，不向插件额外暴露解析后的系统路径、播放地址、凭据或媒体字节，不创建分享链接或上传视频。关窗、插件停用或重载、撤权后停止并释放播放资源。
- 通过 `runtime.getInfo().capabilities.videoPreview` 报告宿主实现和当前可用状态，实际打开和后续读取仍校验当前授权。非法引用、未授权、缺文件、缺实现或取消沿用既有宿主错误语义。
- **BREAKING（现有未发布开发基线）**：为 Nucleus 3.0.x 接入 Compose Multiplatform 1.13 及必要的桌面窗口运行时，依照实际变更重生成 Compose 宿主模块 ABI、可信 SDK 模块、工具与 Web JS/Wasm 配套制品。同批验证普通及独立插件窗口、文件选择、Canvas/Charts 和插件打包加载。不能把旧构建产物标为新 ABI 来通过校验。

### Non-goals

内嵌 VideoPreview 和 AudioPlayer Widget 由独立变更 [add-plugin-media-widgets](../2026-12-09-add-plugin-media-widgets/proposal.md) 定义。

不在插件布局内嵌任意播放器，不新增远端端点播放、转码、媒体库、后台播放、字幕管理或云端视频服务。不改变普通文件打开和链接分享预览行为，不以 Nucleus 覆盖多平台推断每个平台都能解码所有视频格式。

移动真机验证和桌面安装包验收不在本提案范围。可运行桌面应用的逐架构实播仍在范围内，不要求 MSI、DMG 等安装流程或安装包签名验收，也不改变既有发布规则。

## Capabilities

### New Capabilities

- `plugin-video-preview`: 宿主管理的本地视频预览、发起容器归属、播放操作以及授权和退出生命周期。

### Modified Capabilities

- `plugin-host-api`: 可信 SDK 提供异步预览入口及可区分的打开失败语义。
- `plugin-runtime-info`: 增加只读的 `videoPreview` 支持和就绪状态，不等同于文件授权。

## Impact

- 客户端涉及插件宿主与 SDK/工具生成、客户端共享 UI、桌面窗口与打包、移动端及 Web JS/Wasm。验收覆盖已授权 MP4、越权和撤权、关闭释放、Linux 缺解码依赖，以及现有插件 Canvas/Charts 对新 Compose 基线的回归。Headless 如分发配套插件 Web 制品，需核对锁定与普通/Pro 配套契约，播放仍在浏览器，不在 Rust 宿主内解码。
- 配套提案为 Studio `add-studio-plugin-video-preview`、后端 `align-plugin-video-preview-sdk-contract`、Admin `add-plugin-video-preview-review`，分别负责模拟宿主/SDK、签名包校验、审核证据。发布前同步中英文开发文档和涉及的协议说明，不将私有插件模块同步到开源客户端。
- 发布依据为已核对的客户端 `v1.0.0`–`v1.1.2` 标签（未含插件子模块），以及插件本机和上游未见 `sdk-v*`、`plugin-tools-v*` 正式标签。按当前插件开发基线评估 ABI 重建，不增加历史 ABI 兼容层或数据迁移，也不因本提案自动提升应用、包格式或 SDK 版本。Nucleus 目标与依赖见[媒体模块](https://nucleusframework.dev/en/docs/media/)及[版本兼容](https://nucleusframework.dev/en/docs/start/install/#compatibility)。
