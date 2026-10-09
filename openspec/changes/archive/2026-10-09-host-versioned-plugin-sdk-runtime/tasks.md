## 1. 契约协调与发布基线

- [x] 1.1 修订 `add-quickjs-plugin-system`、`add-plugin-development-mode-and-widget-sdk` 与 `add-plugin-canvas-and-charts` 的提案、设计、规范和任务，使其统一采用宿主 SDK、三来源模块解析、`runtimeModules` 与宿主参考目录边界。
- [x] 1.2 在开始实现前重新核对宿主和独立 plugin 仓库的本地及远端 tag、SDK/工具版本与应用发布版本；若出现包含旧自包含 SDK 契约的正式 tag，停止无迁移切换并重新评估兼容方案。
- [x] 1.3 固化受管模块规范名、精确 ABI 标识、直接依赖和 `runtimeModules` JSON 结构，生成合法、未知模块、ABI 不匹配和摘要漂移的共享测试向量。

## 2. HostSdkRegistry 生成与同源证明

- [x] 2.1 从 `@folderspan/sdk`、Material 3、Compose Graphics 与 Charts 的受版本控制源码生成机器可读模块目录，包含规范名、ABI、公开导出摘要、直接依赖、源码资源和内容摘要。
- [x] 2.2 由同一模块目录生成 Native 只读源码映射和 Web Worker 资源清单，禁止维护手写双份注册表。
- [x] 2.3 实现模块依赖闭包计算、循环依赖检测、未登记 bare import 拒绝和稳定规范化，确保每个受管子路径只有一个 ABI 来源。
- [x] 2.4 增加构建门槛，比较 npm 公开导出、ABI 元数据、Native 注册表、Web 注册表和源码摘要，任一漂移都阻止 SDK 或应用产物发布。

## 3. 清单需求与兼容状态

- [x] 3.1 扩展正式和开发清单模型、解析、规范化、签名输入与测试夹具，记录构建实际使用的 `runtimeModules` 精确 ABI 需求。
- [x] 3.2 在正式安装、开发 revision 更新、启用和实例启动前校验 `manifestVersion`、`apiVersion` 与全部运行时模块，未知或缺失模块在作者代码执行前失败关闭。
- [x] 3.3 对不满足当前模块需求的已安装插件显示“不兼容”状态并隐藏贡献入口；仅保留现有包和数据，不增加应用降级、兼容或迁移逻辑。
- [x] 3.4 使用生成注册表固化当前开发 ABI 与回归向量；本次不实现历史 ABI 留存、弃用或升级机制。

## 4. Native QuickJS 模块加载

- [x] 4.1 将 Native ModuleLoader 改为 `plugin:/` 包内模块、`host:/` 可信 SDK 模块和 SDK 私有 `folderspan` 桥接三来源解析，宿主模块优先级不可被插件包覆盖。
- [x] 4.2 限制 `folderspan` 只允许由可信 `host:/` 模块导入，作者入口、相对模块或伪造宿主来源直接导入时返回稳定模块错误。
- [x] 4.3 在应用级复用只读宿主源码缓存，同时保持每个插件 QuickJS context 的模块实例、全局状态、回调和资源所有权隔离。
- [x] 4.4 用真实 QuickJS 覆盖规范化、依赖闭包、同名覆盖、私有桥接、异常来源和多插件隔离，并验证基础插件不加载 Graphics、Charts 或完整 Compose 分片。

## 5. Web Worker 模块加载

- [x] 5.1 扩展 Worker 创建协议，只传插件包文件和签名模块需求，由 Worker 根据注册表加载所需宿主模块闭包。
- [x] 5.2 在 Worker 级缓存只读 SDK 源码和内容摘要，移除每个插件实例重复传输完整桥接或 SDK 源码的路径。
- [x] 5.3 保持每个 Web 插件独立 runtime/context、模块实例和资源所有权，Worker 看门狗重建后按清单重新校验并恢复兼容实例。
- [x] 5.4 在 JS 与 Wasm 浏览器测试中覆盖模块图一致性、缓存复用、实例隔离、同名覆盖拒绝、缺失 ABI 和 Worker 重建。
- [x] 5.5 将 Web 可见页面默认工厂切换到专用 Worker，移除 Main QuickJS 引擎与桥接；验证真实图形查询、位图显示、字体/环境、输入异步 ACK、无障碍及资源释放，并同步修订 Canvas/Charts 的旧 Main 输入契约和证据范围。

## 6. 工具链 external 与开发握手

- [x] 6.1 为 npm SDK 发布受管 import 到 ABI 的编译元数据，并配置 esbuild externalize `@folderspan/sdk` 及全部受管子路径，保留作者 import 名称。
- [x] 6.2 从 TypeScript/esbuild 实际模块图生成精确 `runtimeModules`，拒绝缺失、多余、冲突需求以及最终 bundle 中残留的 SDK 实现或 Compose 生成绑定。
- [x] 6.3 继续打包允许的普通纯 JavaScript 第三方依赖，并拒绝 Node、DOM、网络 URL、不支持的动态路径和未解析 bare import。
- [x] 6.4 扩展开发配对与每次 revision 发布前的能力握手，比较目标宿主 API 和模块 ABI；不兼容构建不替换上一成功版本，并在终端与宿主显示可操作诊断。
- [x] 6.5 保留插件业务源码映射，将宿主 SDK 错误帧标为稳定模块规范名和 ABI，不把宿主源码复制进开发包或正式包。

## 7. Compose 生成绑定分片

- [x] 7.1 从当前 Compose 单体生成文件提取运行时核心、包级声明和真实依赖图，记录 Widget、Material 3、Graphics、Text、Geometry、Unit 与 Charts 的加载闭包基线。
- [x] 7.2 修改生成器，输出稳定声明 ID 的运行时核心和按 Kotlin 包/能力划分的模块分片，禁止通过副作用注册完整声明全集。
- [x] 7.3 将 SDK 子路径映射到最小必要分片；基础 Widget、单个 Graphics 子路径和 Charts 不得隐式导入完整 `@folderspan/sdk/compose`。
- [x] 7.4 保留显式重量级 Compose 全集入口，并对完整入口与按需入口分别验证公开导出、同步语义、默认值、对象身份和 32 MiB QuickJS 限额。

## 8. 参考目录与 showcase 迁移

- [x] 8.1 从固定 Compose 1.12.1 基线生成独立的索引、详情块、来源摘要、生成器版本和内容摘要，供应用开发者中心、文档与测试夹具共同消费。
- [x] 8.2 在应用内开发者中心提供按名称、包、类型和声明 ID 的有界检索与详情读取，页面关闭时取消读取，资源故障不得影响插件运行。
- [x] 8.3 从正式 `sdk-showcase` 移除完整 Compose API 索引、SDK 实现和作为资源重复加入的整个 `src`，只保留可运行示例、选择性代码片段和插件专属资源。
- [x] 8.4 重新构建并签名默认模板、showcase、开发夹具和跨平台测试包，确认未发布旧自包含 SDK 产物被明确拒绝并提示重建。
- [x] 8.5 增加 ZIP 条目与来源报告，强制默认无大资源插件不超过 64 KiB、正式 `sdk-showcase` 不超过 192 KiB，并列出超限文件和模块来源。

## 9. 兼容、性能与跨平台验收

- [x] 9.1 增加清单签名、模块摘要、包内容、API/ABI 独立校验及缺少新字段的拒绝测试；不增加旧 ABI 或应用升级/降级测试。
- [x] 9.2 在 JVM 真实 QuickJS 和 Desktop 冒烟中验证基础、Material 3、Graphics、Charts、完整 Compose 入口、错误映射和多插件并行隔离。
- [x] 9.3 在 Android 与 iOS 验证宿主模块装配、安装兼容检查、页面运行与资源释放；未执行平台保持未完成。
- [x] 9.4 运行 JS/Wasm 浏览器测试和实际 Web 宿主冒烟，验证 Worker 缓存、启动、看门狗、开发 revision 与正式安装行为一致。
- [x] 9.5 记录 externalization 前后的插件包、`main.js`、冷启动解析、Worker 传输和 QuickJS 内存数据，确认体积下降没有转化为无界宿主初始化成本。
- [x] 9.6 所有 Gradle 命令使用 `--no-daemon`；常驻 Desktop/Web 验证结束后按进程树发送 SIGINT/SIGTERM，并确认本次 `gradlew` 及子进程退出。

## 10. 文档、规范与发布检查

- [x] 10.1 更新产品插件开发指南、SDK/工具 README、清单示例、故障排查和 ABI 生命周期说明，明确第三方依赖仍进包而宿主 SDK 不进包。
- [x] 10.2 按 `folderspan-plugin-docs-sync` 配置同步文档站的开发、Widget、组件、Canvas/Charts 与参考目录入口，并执行目标站实际存在的 typecheck/build/预览验证。
- [x] 10.3 更新 `md_descriptions_paths.md`、验证记录和需求-任务-证据映射，区分已自动通过、需真机验证和未执行平台。
- [x] 10.4 对本变更及三个相关活跃变更执行严格 OpenSpec 校验，确认不存在“SDK 打进插件”、单体 Compose 宿主模块或完整参考目录进入 showcase 的冲突要求。
- [x] 10.5 首次发布前再次核对 tag、ABI 清单、包体积与所有平台证据；仅在必需项完成后归档相关变更，提交、推送和发布另行授权。（2026-10-09 复核通过；本轮测试、摘要及平台证据范围见 verification.md。实际发布时若源码或 tag 变化需重新核对。）
