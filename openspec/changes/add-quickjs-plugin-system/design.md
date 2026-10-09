## Context

动机见 proposal.md。影响设计的现状与约束如下。

- **引擎（quickjs-kt 1.0.15）**
  - 已核对 Maven 制品与源码。
  - 支持 Android（AAR：arm64-v8a、armeabi-v7a、x86、x86_64，16 KB 对齐）。
  - 支持 JVM（jar 内置 linux x64/aarch64、macos x64/aarch64、windows x64 的 JNI 库）。
  - 支持 iosArm64 和 iosSimulatorArm64（cinterop klib 内嵌 `.a`）。
  - **不支持** js/wasmJs，**没有** Windows ARM64 原生库。
  - 只编译了 quickjs.c 核心，没有 std/os 模块，也没有 console 和 setTimeout。
  - 行为约束：
    - 根 `evaluate` 会一直等到结果 Promise 落定，并且本会话所有 async 绑定都结束；结果一直挂起时它会永远挂着。
    - `evaluationTimeoutMillis` 是从根 evaluate 开始计的墙钟截止时间，只在 JS 执行时检查。
    - 未处理的 rejection 会让根 evaluate 抛错。
    - Kotlin 不能直接调用 JS 函数值。
    - 每次原生调用都会 `JS_UpdateStackTop`，可以在不同线程上调用。
- **Web 引擎（quickjs-emscripten 0.32.0，MIT）**
  - 使用 `@jitl/quickjs-wasmfile-release-sync` variant，wasm 503 KB，通过 `new URL("emscripten-module.wasm", import.meta.url)` 或 `locateFile` 定位。
  - 提供同步模块加载器、`setMemoryLimit`、`setMaxStackSize`、`setInterruptHandler`、`executePendingJobs`。
  - 发布包没有 rejection tracker。本项目以固定的 0.32.0 源码和 Emscripten 5.0.1 构建定制 WASM，接入 `JS_SetHostPromiseRejectionTracker`。
- **项目现状（develop 3826735055）**
  - 工具箱的 7 个入口硬编码在 `ToolboxScreen.kt`。
  - 文件菜单 `FileMenu`/`FileMenuItems`（`ui/components/file/File.kt`）是固定回调加 `DiskMenuPermission` 布尔集合，菜单触发器由 `hasAnyFileCardMenuPermission` 控制。
  - 可复用的现有能力：
    - 文件：`FileEndpointResolver`/`FileEndpointGateway`/`FileContentReader`/`FileContentWriter`/`FileGatewayTaskSubmitter`（`core/.../service/mcp/file/`）
    - 敏感路径：`SensitiveFileAccessPolicy`
    - 通知：`LocalNotifier`
    - 隔离 HTTP 客户端范例：`ClipboardUrlHttpClientFactory`
    - 挂起式确认对话框：`SftpHostKeyTrust`
    - 反馈总线：`ClipboardFilePasteFeedbackBus`
  - 定时任务只有 `SyncState` 的进程内轮询，项目里没有 OS 级调度。
  - Web 端已有 sql.js worker 与 wasm 的复制任务和 webpack asset 规则可以参照。

## Goals / Non-Goals

**Goals:**
- 一套 Kotlin 公共实现覆盖全部平台，平台差异只留在引擎适配层和存储适配层。
- 插件代码不会拖垮宿主：有执行时间预算、内存上限、队列上限、自动停用；Web 上不占用主线程。
- 宿主接口全部经过权限检查、限额和既有安全边界（敏感路径、隔离网络客户端）。
- 可测试：运行时核心在 commonTest 中用假引擎测试，jvmTest 与浏览器测试使用真实引擎。

**Non-Goals:**
- 后台常驻执行（Android WorkManager、iOS BGTask）；进程外调度。
- 插件间通信、插件依赖其他插件、通用 npm 运行时依赖解析（普通第三方依赖仍由工具打包；FolderSpan 管理的 SDK 模块由宿主注册表解析）。
- 字节码分发（包内只允许源码，避免引擎版本绑定和不可信字节码）。
- 开发期热重载和调试器。

## Decisions

### 1. 模块与源码集
新增 `:plugin` 模块（包名 `com.folderspan.plugin`），依赖 `:core`，由 `:app:shared` 直接依赖；`:core` 不依赖它。Compose 渲染与界面放在 `:app:shared`（`ui/screen/plugin/`），`:plugin` 不引入 Compose，便于做纯逻辑测试。

插件与 Pro 共用 `includeProMain` 构建开关。默认或设为 `true` 时，一同包含 `:proMain`、`:plugin` 和 `:plugin:quickjs-patched`；设为 `false` 时一同移除，不提供独立插件开关。共享 UI 复用既有无插件源码与排除规则，Web 复用插件资源清理任务和精简依赖锁配置；CI/CD 沿用已有 `pro` / `no-pro` 矩阵与测试任务。

源码集划分：
- `commonMain`：协议、清单、zip、注册表、权限、宿主 API、调度、UI 树模型与校验。
- `quickjsMain`：android、jvm、ios 共用，放 quickjs-kt 引擎和 okio 存储。
- `webMain`：Worker 引擎宿主和 IndexedDB 存储。
- `jsMain` / `wasmJsMain`：各自一份 `@JsModule` external 声明，沿用仓库做法。

其他构建配置照抄 `core/build.gradle.kts`：JVM 11、`-Xwasm-use-new-exception-proposal`、Karma ChromeHeadless。

备选方案：放进 `:core`。没有采用，因为会让 core 引入原生引擎和 npm 包，加重所有平台的构建负担；独立模块可以随 Pro 从项目图中移除。

### 2. 时间片消息循环（不使用 async 绑定）
每个插件一个 `PluginInstance` actor，引擎只暴露两个同步绑定：
- `__fs_host.post(json)`：JS 向宿主发请求或事件，宿主追加到出站列表；
- `__fs_host.poll()`：JS 取回本片的入站消息。

一个时间片的执行过程：
1. 宿主调用 `evaluate` 执行预编译的 `__fs_runtime.dispatch()`。
2. prelude 取出入站消息：调用结果据此 resolve 或 reject 对应的 Promise，事件则转交给注册的处理函数。
3. 引擎执行完微任务队列后返回。
4. 宿主拿到出站请求，在协程中执行；完成后把结果放回入站队列，再调度下一片。

采用这种方式的原因：
- JS 永远不在 evaluate 内等待宿主 IO，`evaluationTimeoutMillis` 因此就等于纯 JS 执行预算（250 ms），同时绕开了“挂起 Promise 导致 evaluate 永远挂着”的问题。
- 两个平台的引擎只需要实现同一个很薄的 SPI：`suspend fun runSlice(inbound, budget): SliceResult`。

备选方案：quickjs-kt `asyncFunction`。没有采用，原因有三：evaluate 期间会独占实例，插件事件无法并发投递；超时会把 IO 等待时间也算进去；Web 端无法复用同一套语义。

### 3. 启动与模块加载
启动流程：
1. 校验签名清单中的 `apiVersion` 与 `runtimeModules`，从单一生成的 HostSdkRegistry 选择精确 ABI 及依赖闭包；缺少任一模块时不创建作者执行环境。
2. 执行内置 prelude。它由 `plugin/src/prelude/folderspan-runtime.js` 在构建期生成为 Kotlin 常量，提供 SDK 私有 `folderspan` 虚拟模块、console、定时器、Promise 调用表、base64 编解码、handler 注册表和 rejection 兜底。
3. 再以全局脚本执行 `import("plugin:/<main>").catch(__fs_report); undefined`，让入口模块的顶层 await 在之后的时间片中继续推进，不阻塞启动片。
4. ModuleLoader 区分三类来源：相对路径规范化到 `plugin:/` 并从插件包读取；受管 `@folderspan/sdk` import 按签名 ABI 规范化到不可覆盖的 `host:/` 并从宿主注册表读取；`folderspan` 只允许可信 `host:/` 模块解析。其他 bare import、网络 URL、绝对路径和作者对 `folderspan` 的直接导入一律拒绝。

Native loader 引用应用级只读宿主源码映射；Web Worker 从同一模块目录生成的资源清单按需加载并缓存源码。缓存不共享模块实例：每个插件仍有独立 QuickJS runtime/context、模块状态、回调和资源所有权。

Web 端未处理的 rejection 由定制 WASM 的引擎级 tracker 收集，在时间片微任务清空后记录日志，同片内已被处理的拒绝不记录。tracker 保留最近 500 条待处理拒绝，与日志容量一致；实例释放时清理引用。原生端采用本地 `:plugin:quickjs-patched` 模块，从固定的 quickjs-kt 1.0.15 发布源码生成 Kotlin 适配层，增加 `unhandledRejectionHandler`，在时间片结束后分发全部未处理拒绝；不再只向宿主抛出第一条。JNI 与 iOS cinterop 复用原有发布制品。仅包装全局 Promise 不能捕获游离 async 函数的内建 Promise，不作为完整保证。

定制引擎由 `plugin/wasm/build.py` 可复现构建，固定上游源码 SHA-256，C 扩展位于 `plugin/wasm/rejections.c`；产物与许可证放在 `plugin/src/webMain/resources/quickjs-custom/`。Worker 保留 npm 包的 FFI，仅替换 WASM 加载器。常规应用构建复用已生成产物，不要求开发者安装 Emscripten。

### 4. 实例管理与限额
`PluginRuntimeManager` 负责实例的启动、停止和故障处理：
- 按需启动，满足空闲条件 10 分钟后停止。
- 时间片超时、OOM 或引擎异常时丢弃实例，下次需要时重建。
- 滑动窗口内异常次数达到 3 次就自动停用，并通过全局反馈总线提示用户。
- 原生实例固定在平台对应的单一物理执行域，同一实例的时间片串行执行；图形实例遵循原 ComposeView/UIKit/Skiko UI 所有者的线程约束。
- 限额数值见各 spec；集中定义为 `PluginLimits` 常量，测试可以覆盖。

iOS 保持 256 KiB QuickJS 栈预算，为平台线程留出宿主调用栈余量。Android 同步 JNI/ART 与 Compose 回调经实测需要 512 KiB，其他平台保持 256 KiB；堆、超时和队列限额不变。Web 遇到不可恢复的 Wasm/调用栈错误或 VM 清理失败时终止原 Worker，通知所有旧实例失效；后续创建在新 Worker 中重新校验模块需求，普通 ABI 拒绝不重建 Worker。

### 5. Web Worker 引擎
- **Glue 与 Worker**：`webMain/resources/` 下放两个文件，`folderspan-plugin-web.mjs`（主线程 glue）与 `folderspan-plugin-engine.worker.mjs`。
  - glue 通过 `new Worker(new URL("./folderspan-plugin-engine.worker.mjs", import.meta.url), {type: "module"})` 创建唯一的 Worker。
  - Worker 内只加载一次 QuickJS WASM module，每个插件对应一个 runtime 加 context。
- **消息协议**：JSON 字符串，主线程发 `create` / `slice` / `dispose`，Worker 回 `ready` / `sliceResult` / `fatal`。
- **超时处理**：
  - 插件内的中断由 `setInterruptHandler(shouldInterruptAfterDeadline)` 负责。
  - 主线程另设看门狗，预算加 3 s 仍无响应就 `terminate` 并重建 Worker，此时所有 web 实例按“异常终止”处理。
- **Kotlin 绑定**：通过 `@JsModule("./folderspan-plugin-web.mjs")` 调用 glue，js 与 wasmJs 各声明一份 external。
- **打包**：glue 与 worker 通过 app/webApp 复制任务放入 processedResources，参照 `copySqlJsWorker*`。`app/webApp/webpack.config.d/quickjs-wasm.js` 为 `emscripten-module.wasm` 配置 `asset/resource`，参照 `app/shared/webpack.config.d/sqljs.js`。
- **备选方案**：
  - 主线程执行：死循环插件可能冻结页面，已被用户否决。
  - 每个插件一个 Worker：内存和 wasm 初始化开销成倍增加，没有采用。
  - 回退方案：如果 webpack 无法正确打包 module worker，就改为 Gradle 复制 npm 包 dist 作为静态目录，并改写 import specifier。这一点由 spike 任务验证。

### 6. 插件包与存储
- **zip 读取器**：自研，只解析 EOCD 与中央目录，支持 stored 和 deflate（inflate 用 korlibs-compression 6.0.0）。
  - 拒绝 zip64、加密条目与符号链接（external attributes）。
  - 解压时按条目声明大小与全局配额计量，超限立即中止。
- **存储抽象**：`PluginBlobStore` 提供 put/get/delete/list/atomic replace。
  - 原生端用 okio `FileSystem.SYSTEM`，根目录如下：
    - Android：`filesDir/plugins`
    - JVM：`resolveDesktopApplicationDataDirectory()/plugins`
    - iOS：`Library/Application Support/FolderSpan/plugins`
  - Web 端用版本 1 的 IndexedDB（库 `folderspan-plugins`，一次创建 blobs 和 keys）。
- **正式包**：唯一 v1 格式；`none` 为 ZIP，默认 `embedded-key` 和 `external-key` 为 `FSPKG001` AES-256-GCM 封套。完整清单、代码和资源认证成功后才确认权限。
- **存储布局**：正式插件独立分桶，`authenticated-v1/buckets/<随机桶>/<随机对象>` 保存完整包、独立注册记录及 KV；桶模式与包一致，加密桶导入并沿用包密钥。`packages/<id>/<version>/package.bin`、`data/<id>/kv.json` 和 `registry.json` 仅为桶内逻辑路径；全局注册表只在内存聚合。开发配对、注册表、版本包和 KV 在独立明文开发桶中保存。
- **安装事务**：暂停实例并刷入 KV，写完整新桶，最后原子替换独立 HMAC 认证索引，再清理无引用对象与密钥。失败保留旧桶，密钥缺失或认证失败不创建替代 AES 密钥。
- **KV**：内存 map 加 200 ms 防抖写入快照；实例停止或应用退出时立即写盘。
- **清理**：JVM 与 Android 的“清除应用数据”目录清单加入 `plugins`；敏感路径规则已覆盖应用数据目录，插件目录自然受保护。

### 7. 权限与文件访问
- **授权存储**：授权在各插件的独立注册记录中，由本机 HMAC 认证链保护；每次能力调用验证认证链和授权。
- **同意对话框**：`PluginConsentController` 采用 `SftpHostKeyTrust` 模式，用 StateFlow 请求配合 CompletableDeferred；没有宿主时直接拒绝。对话框宿主挂在 `App.kt` 的 `SftpHostKeyDialogHost` 旁边。
- **文件访问**：
  - 文件引用映射为 `FileLocator(FileEndpointRef(protocol, sourceId), path)`，由 `FileEndpointResolver` 解析。
  - 本地路径额外经过 `SensitiveFileAccessPolicy.deniedException(path)`（规范化加敏感规则）检查。
  - 远端路径受网关自身权限约束。
  - 读写复用 `FileContentReader` / `FileContentWriter`（字节数据以 base64 在协议中传输）。
  - 复制和移动使用 `FileGatewayTaskSubmitter`，进入任务列表。
  - 备选方案“授权句柄模型”已被用户否决，改为按路径访问加端点范围限制。
- **网络**：
  - 客户端通过 `createNoProxyHttpClient` 新建，不安装任何应用认证插件；Web 端设置 `credentials = "omit"`，参照 `ClipboardUrlHttpClientFactory`。
  - 关闭自动重定向，手动跟随最多 5 跳，每一跳都重新校验白名单与 https。
  - 响应流式计量，超过 4 MiB 即中止。

### 8. UI 协议 v1
- **提交与校验**：插件在 JS 侧用 SDK 构建树，函数属性被替换为 handler id。`ui.render` 通过 post 把 JSON 发给宿主，`:plugin` 负责解析和校验。
- **渲染**：`:app:shared` 的 `PluginUiRenderer` 把节点映射为 Material 3 组件，样式令牌映射到 `MaterialTheme`，图标通过固定的名字到 `ImageVector` 映射表（约 40 个）解析。
- **事件**：以 `uiEvent{pageId, handlerId, value}` 入站。
- **textField**：值在宿主本地保存，按节点 key 区分，只有插件提供了新 value 时才覆盖。
- **页面路由**：`PluginPageScreen(pluginId, pageId)`，`routeKey = "Plugin:$id/$page"`，避免被 AppNavigator 当作重复页面去重。
- **备选方案**：WebView、动态 Compose、逐控件命令式协议。没有采用，理由是一致性、安全性，以及整树提交更容易校验和测试。

### 9. 工具箱与文件菜单接入
- **工具箱**：`ToolboxEntry` 改用稳定 `id` 作为 key，新增官方入口“插件”，插件页面追加在官方入口之后。
- **文件菜单**：
  - `FileMenu` / `FileMenuItems` 新增带默认值的 `pluginActions: List<FileMenuAction>` 参数（每项自带回调），现有调用方不需要修改。
  - 触发门控改为 `hasAnyFileCardMenuPermission || pluginActions.isNotEmpty()`。
  - 匹配在 `:plugin` 的 `PluginFileActionMatcher` 中完成，输入为条目的 protocol、protocolId、扩展名、是否目录和选中数量。
- **通知**：点击时，`NotificationDeepLinkHandler` 识别 payload 中的 `pluginId`，把事件路由给插件。
- **闹钟**：`PluginAlarmScheduler` 仿照 `SyncState` 每秒轮询，在应用启动时补触发错过的闹钟。

### 10. 开发者资料
- `plugin/sdk/folderspan.d.ts` 提供类型声明。
- 当前正式示例为 `plugin/examples/sdk-showcase`，由 `:plugin:packageShowcasePlugin` 使用统一 TypeScript 工具与三种模式生成正式 `.fsplugin`。端到端测试使用 `build/widget-fixtures/` 的独立测试包，不替代正式分发产物；通用 Widget 项目夹具放在 `plugin/tooling/test/fixtures/widget-project`。
- `docs/product/plugin-development.md` 为开发文档。

## Risks / Trade-offs

- [quickjs-kt 无 Windows ARM64 原生库] → 引擎可用性检测捕获加载失败，插件功能显示为不可用，不影响应用其他功能。后续可以自行编译 JNI 库补齐。
- [iOS 仅能在 macOS 编译，本机 Linux 无法验证] → iOS 只用到已发布的 klib 和公共代码，接入点与 JVM 共用 `quickjsMain`。在任务中列为需要 macOS 验证的项目，最终答复中明确说明。
- [webpack 打包 module worker 与 wasm 资源的兼容性] → 先做 spike，失败时改用静态复制方案（见决策 5）。
- [R8 裁剪 JNI 回调类（consumer 规则未 keep `MemoryUsage` 等）] → Android 与 Desktop 的 ProGuard 规则加上 `-keep class com.dokar.quickjs.** { *; }`，release 构建做冒烟验证。
- [按路径访问的文件权限范围较大] → 限制手段有：默认仅 local、敏感路径强制排除、安装同意中明确展示端点范围、可随时撤销。风险在用户同意时如实说明。
- [闹钟只在进程存活期间触发，iOS 与 Web 后台不执行] → 规范和开发文档中明确说明；错过的闹钟只补触发一次。
- [Web 端插件网络请求受 CORS 限制] → 文档中说明，错误码为 `network_error`。
- [整树提交在大列表场景下有性能开销] → 节点上限 2000，渲染用 key 保持稳定；后续版本可以增加增量补丁协议。
- [quickjs-kt 与 quickjs-emscripten 的引擎版本不同（2026-06 与 2025-09）] → 只承诺 ES2023 语义，端到端测试同时在 JVM 与浏览器上运行示例插件。

## Migration Plan

新增功能，不涉及数据迁移。已有用户升级后，工具箱会多出“插件”入口，不存在默认插件。回滚时移除 `:plugin` 依赖和接入点即可，插件目录会作为残留数据，由“清除应用数据”清理。

## Open Questions

- 内置图标集已确定为固定的 39 个名称，见 `docs/product/plugin-development.md`；未知名称使用默认扩展图标。

## 归档验收边界

归档时完整共享 `check` 仍未通过：JVM 存在真实图表超时，Android Host 存在既有失败，Linux 原生工具链限制 iOS 任务。Windows/macOS 自有 JNI、定向插件与 UI 回归不等于安装包分发、真实系统 DPI/输入法或 iOS 真机验收；这些范围不能借定向通过补算。
