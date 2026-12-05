## 1. 模块骨架与风险验证

- [x] 1.1 在 `gradle/libs.versions.toml` 中固定以下版本：`quickjs-kt` 1.0.15（`io.github.dokar3:quickjs-kt`）、`korlibs-compression` 6.0.0。在 `settings.gradle.kts` 中 `include(":plugin")`。
- [x] 1.2 新建 `plugin/build.gradle.kts`。目标平台与编译参数对齐 `core/build.gradle.kts`：android、jvm、iosArm64、iosSimulatorArm64、js、wasmJs，JVM 11，Karma ChromeHeadless。
- [x] 1.3 在同一构建脚本中配置：自定义 `quickjsMain` 源码集（android、jvm、ios 依赖它）；js 与 wasmJs 的 npm 依赖，固定为 `quickjs-emscripten-core@0.32.0` 与 `@jitl/quickjs-wasmfile-release-sync@0.32.0`。
- [x] 1.4 Spike（jvmTest，真实引擎）。先验证以下行为：
  - 同步绑定 post/poll 可用；
  - 以时间片方式执行字节码；
  - `import()` 动态导入，以及跨时间片的顶层 await；
  - `for(;;)` 能被 250 ms 预算中断；
  - 内存超过 32 MiB 时终止；
  - 中断后能重建实例。
- [x] 1.5 Spike（Web）：Worker glue 能加载 QuickJS wasm 并完成一个时间片。验证方式为 `:plugin:jsBrowserTest` 与 `:plugin:wasmJsBrowserTest`，并确认 webApp 开发产物中包含 worker 与 wasm 资源。若失败，改用静态复制方案（design 决策 5）。
- [x] 1.6 让 `:app:shared` 依赖 `:plugin`。确认 `./gradlew --no-daemon :plugin:jvmTest :app:shared:jvmTest` 通过。

## 2. 插件包与清单

- [x] 2.1 实现 zip 中央目录读取器与 inflate：支持 stored/deflate；拒绝 zip64、加密条目、符号链接条目；按条目和全局配额计量。
- [x] 2.2 实现条目名校验：拒绝穿越、绝对路径、反斜杠、盘符、NUL，以及大小写不敏感的重名；实现数量与体积上限。
- [x] 2.3 实现清单模型与校验：id、semver、apiVersion、main、字符串名称与描述、图标名、permissions、`files.endpoints`、`network.hosts` 域名规则、`contributes`（toolboxPages、fileActions 的字符串标题与 when 条件）。
- [x] 2.4 在 commonTest 中覆盖 plugin-package 规范的全部场景，以及畸形清单和各类恶意 zip 夹具。

## 3. 存储与注册表

- [x] 3.1 定义 `PluginBlobStore` 抽象。在 `quickjsMain` 用 okio 实现（Android 与 iOS 的插件根目录，JVM 用 `resolveDesktopApplicationDataDirectory()/plugins`），在 `webMain` 用 IndexedDB glue 实现。
- [x] 3.2 实现各插件独立注册记录：版本、启停、授权、崩溃记录、闹钟；桶模式与包一致，独立 HMAC 认证索引原子替换，全局注册表仅在内存聚合。
- [x] 3.3 实现完整换桶事务：暂停并刷入 KV、原子提交认证索引、清理无引用对象与密钥；实现升级规则（禁止降级、新增权限需重新同意）和卸载时完整清理。
- [x] 3.4 实现 KV 存储：内存加防抖快照，停止时立即写盘；限额为单值 1 MiB、总量 5 MiB。
- [x] 3.5 把 `plugins` 加入 `ApplicationDataCleanup.{jvm,android}.kt` 的目录清单。
- [x] 3.6 编写测试：commonTest 使用内存 BlobStore；jvmTest 使用 okio 临时目录；浏览器测试覆盖 IndexedDB 读写。

## 4. 运行时核心

- [x] 4.1 定义协议模型：入站的 result、uiEvent、fileAction、alarm、notificationClick、pageOpen/Close、timer；出站的 call、render、toast、log。定义 `PluginEngine` SPI 与 `PluginLimits`。
- [x] 4.2 编写 prelude `plugin/src/prelude/folderspan-runtime.js`：`folderspan` 模块、console、定时器、Promise 调用表、handler 注册、rejection 兜底、base64。再写一个 Gradle 任务，把它生成为 Kotlin 常量。
- [x] 4.3 实现 `PluginInstance`（actor、时间片合并、在途调用与队列上限）和 `PluginRuntimeManager`（按需启动、空闲回收、异常终止、3 次自动停用、可用性状态）。
- [x] 4.4 在 `quickjsMain` 实现 quickjs-kt 引擎：ModuleLoader、内存与栈上限、`evaluationTimeoutMillis`、原生库加载失败时报告 Unavailable。
- [x] 4.5 在 `webMain` 实现 Worker 引擎：glue 与 worker 脚本、create/slice/dispose 协议、看门狗在超时后 terminate 并重建。js 与 wasmJs 各声明一份 external。
- [x] 4.6 编写测试：
  - commonTest 使用 FakeEngine，覆盖调度、限额、自动停用、空闲回收；
  - jvmTest 使用真实引擎，覆盖 plugin-quickjs-runtime 规范的场景；
  - 浏览器测试覆盖 Worker 引擎的时间片与看门狗。
- [x] 4.7 按用户选择定制 QuickJS WASM，保留所有未处理 Promise 拒绝的日志保证：固定源码与工具链、提供重建脚本和许可证，在 JS/Wasm 浏览器测试中验证游离 async 拒绝、已处理拒绝与实例继续运行。
- [x] 4.8 按用户选择维护 quickjs-kt 1.0.15 Kotlin 适配层补丁，复用原生库，暴露每个时间片全部未处理拒绝的回调，并验证 JVM 行为与 Android 打包。

## 5. 权限与同意

- [x] 5.1 实现授权模型与持久化，以及逐项撤销和恢复；在宿主调用分发层统一校验权限。
- [x] 5.2 实现 `PluginConsentController`（参照 `SftpHostKeyTrust` 的挂起确认方式，没有宿主时拒绝）。在 `App.kt` 挂载同意对话框宿主，对话框展示权限说明、端点范围与域名。
- [x] 5.3 实现文件引用解析：`local`/`device:`/`share:`/`network:` 映射为 `FileLocator`，并做端点范围检查；本地路径经 `SensitiveFileAccessPolicy` 校验。
- [x] 5.4 在 commonTest 中覆盖 plugin-permissions 规范的全部场景，包括私有目录、插件目录和未声明端点被拒绝。

## 6. 宿主 API

- [x] 6.1 `storage`：get/set/remove/keys/clear，处理配额错误。
- [x] 6.2 `fs`：
  - list/stat/readText/readBytes/writeText/writeBytes/mkdir/rename/delete 复用 `FileEndpointResolver`、`FileContentReader` 与 `FileContentWriter`；
  - copy/move 走 `FileGatewayTaskSubmitter`，返回任务 id 与结果计数。
- [x] 6.3 `net.fetch`：
  - 使用 `createNoProxyHttpClient` 构建隔离客户端，Web 上设 `credentials = "omit"`；
  - 白名单只允许 https，不允许 userinfo；重定向手动跟随最多 5 跳，每一跳都校验；
  - 限制响应 4 MiB、超时和并发数。
- [x] 6.4 `notify`：通过 `LocalNotifier` 显示和取消通知，标题带插件名前缀，每分钟 10 条限流；`NotificationDeepLinkHandler` 把点击路由给插件。
- [x] 6.5 `alarms`：实现持久化闹钟与 `PluginAlarmScheduler`（每秒轮询，启动时补触发错过的闹钟且只补一次）。定时器由 prelude 配合宿主计时实现，最小间隔 10 ms。
- [x] 6.6 日志：每个插件一个 500 条环形缓冲，单条截断 4 KiB；warn 及以上级别同时写入 LogKit。
- [x] 6.7 编写测试：
  - commonTest 覆盖 plugin-host-api 规范的场景，网络部分用 `ktor-client-mock`，文件部分使用内存或临时网关；
  - jvmTest 用真实引擎跑端到端调用。

## 7. 声明式 UI

- [x] 7.1 在 `:plugin` 实现 UI 树模型与校验：节点类型、令牌、限额；树非法时保留上一版并记录日志。
- [x] 7.2 在 `:app:shared` 实现 `PluginUiRenderer`：
  - Material 3 映射与主题令牌；
  - 固定图标映射表；
  - textField 本地状态；
  - 包内图片资源。
- [x] 7.3 实现 `PluginPageScreen`（routeKey 为 `Plugin:$id/$page`）：加载中、空白、崩溃后重新加载、已停用等状态；pageOpen/pageClose 事件；`ui.toast` 以 snackbar 显示。
- [x] 7.4 编写 Compose UI 测试（`:app:shared:jvmTest`）：渲染、事件往返、非法树、崩溃状态。

## 8. 应用接入

- [x] 8.1 Koin 中注册 `pluginModule`；`App.kt` 在启动时初始化运行时管理器和闹钟调度器。
- [x] 8.2 `ToolboxScreen` 改为稳定 id key，新增“插件”入口和已启用插件的页面入口。同步更新 `ToolboxScreenTest`。
- [x] 8.3 实现插件管理页与详情页：列表、空状态、启停、权限撤销与恢复、日志、卸载确认、运行环境不可用提示。
- [x] 8.4 实现“从文件安装”：原生端用 `FullSizeFileSelectorDialog` + `FileSelectorEntryRegion` 仅过滤 `.fsplugin`；Web 端在 app/shared webMain 中用 `<input type=file>`。正式三种模式与外部密钥选择由 encrypt-plugin-private-storage 验证。
- [x] 8.5 文件菜单：
  - `FileMenu`/`FileMenuItems` 增加带默认值的插件动作参数，插件动作单独分组；
  - 调整触发门控；
  - `FileScreen` 单项菜单与 `HomeScreen` 批量菜单接入 `PluginFileActionMatcher`，并投递 fileAction 事件。
- [x] 8.6 在 `core/src/commonMain/libres/strings/app_{en,zhHans}.xml` 中补齐中英文文案。
- [x] 8.7 Android `proguard-rules.pro` 与 Desktop `proguard-rules.pro` 加入 `-keep class com.dokar.quickjs.** { *; }`。
- [x] 8.8 `app/webApp`：新增复制 glue、worker 与 wasm 资源的任务，新增 `webpack.config.d/quickjs-wasm.js`。

## 9. 开发者资料

- [x] 9.1 编写 `plugin/sdk/folderspan.d.ts` 类型声明。
- [x] 9.2 编写页面、文件动作、KV、通知、闹钟示例并打包为 `.fsplugin`，作为 jvmTest 端到端测试夹具（早期示例现已移除，由 sdk-showcase 承接教程及宿主业务回归）。
- [x] 9.3 编写 `docs/product/plugin-development.md`：清单、权限、API、UI 协议、限额、平台限制（Windows ARM64、CORS、后台闹钟）。
- [x] 9.4 在 `md_descriptions_paths.md` 中登记新增的 md 文件。

## 10. 验证

- [x] 10.1 运行 `./gradlew --no-daemon :plugin:jvmTest :core:jvmTest :app:shared:jvmTest`，再以 `-PincludeProMain=false` 运行 `:app:shared:jvmTest`。
- [x] 10.2 运行 `./gradlew --no-daemon :plugin:jsBrowserTest :plugin:wasmJsBrowserTest`。
- [x] 10.3 构建 `./gradlew --no-daemon :app:androidApp:assembleDebug :app:webApp:jsBrowserDevelopmentExecutableDistribution :app:webApp:wasmJsBrowserDevelopmentExecutableDistribution`。
- [x] 10.4 Desktop 手工冒烟，运行 `:app:desktopApp:run`：安装示例插件，依次检查同意、页面交互、文件动作、KV 重启保留、通知点击、闹钟、日志、死循环插件被自动停用。
- [x] 10.5 Web 手工冒烟，运行 `:app:webApp:wasmJsBrowserDevelopmentRun`：重复 10.4 的核心流程，并确认死循环插件不会冻结页面。
- [x] 10.6 记录无法在 Linux 上验证的项目：iOS 编译与运行、Android 真机与 R8 release 运行、macOS/Windows 打包、Windows ARM64 不可用提示的真机表现。
- [x] 10.7 插件与 Pro 共用 `includeProMain` 开关，移除独立插件版本；CI 沿用 `pro` / `no-pro` 矩阵与测试任务；验证两种版本的项目图、共享 UI 测试与 Web 资源清理。

## 11. 宿主版本化 SDK 协调

- [x] 11.1 按 `host-versioned-plugin-sdk-runtime` 扩展签名清单 `runtimeModules`、安装/启用/启动兼容检查和已安装插件的不兼容状态，重建全部未发布包与夹具；未发布旧包拒绝执行，不增加应用升级/降级兼容逻辑。
- [x] 11.2 将 Native 与 Web 模块加载改为 `plugin:/`、`host:/` 和 SDK 私有 `folderspan` 三来源，拒绝作者直接导入底层桥接并保持实例隔离。
- [x] 11.3 运行清单、真实 QuickJS、JS/Wasm Worker、正式安装和跨平台冒烟，确认旧自包含 SDK 工作树产物失败关闭且不保留双轨执行路径。

## 最终收尾（2026-10-10）

- Desktop 最后一项真实系统通知点击通过：发送示例通知后离开插件页面，点击 GNOME 系统横幅，重新打开页面读取后台事件，出现 `notificationClick`、`id: showcase.notification`、`receivedAt: 1791564339493`。未注入点击回调或模拟系统信号。
- 用户授权临时关闭勿扰后执行验收；完成后恢复勿扰，复核 `show-banners=false`。本次 `--no-daemon :app:desktopApp:run` 以 SIGINT 结束，启动树 `remaining={}`，应用进程已退出。
- 当前 61/61 项完成，10.4 已勾选。此前的待验记录为当日历史；完整共享 `check` 的已记录失败及平台未验范围仍保留在 [相关设计与约束](design.md)。本变更未归档、提交或推送。

## 收尾验收（2026-10-09）

- Windows x64 自有 JNI 21/21、共享 UI 32/32、真实图库和 Desktop 编译通过；macOS arm64 自有 JNI 21/21、插件 24/24、共享 UI 6/6、日志回归 1/1 与便携 `.app` 构建通过。
- Desktop 安装、同意、页面交互、文件动作、KV 跨 JVM 保留、闹钟、日志和死循环自动停用已手工验证。系统通知已发送，但后台事件未出现实际点击，10.4 保留待验。
- Web 核心手工验收通过：正式安装、权限同意、首帧与交互、文件动作、KV/闹钟记录重载保留、死循环期间宿主导航、连续三次后自动停用与真实日志。当前无痕浏览器系统通知明确不可用，未模拟点击。修复主题传输后 JS/Wasm 回归各 2/2、插件浏览器各 86/86、实际 Webpack Worker 15 项通过。
- 当前 60/61 项完成，不归档。完整共享 `check` 仍有此前已记录的图表超时与 Android Host 失败、Linux iOS 工具限制；最终定向复验同样保留图表失败。原始证据、源码摘要、平台边界及进程退出结果见 [相关设计与约束](design.md)。

## 实施记录（2026-09-28）

- JVM 风险验证：`QuickJsSpikeTest` 已验证同步 post/poll、预编译时间片、动态导入和跨片顶层 await、250 ms 中断、32 MiB 内存限制与实例重建。
- 包校验：`PluginPackageTest` 与 `PluginManifestTest` 覆盖 stored/deflate、目录、穿越、大小写重复、加密、符号链接、zip64、压缩炸弹、截断、CRC、配额、清单字段、域名与 semver 排序；安装生命周期场景尚未实现，2.4 保持未完成。
- **设计决策已确认（2026-09-29）**：用户选择定制 WASM、保持当前规范。游离 async 函数绕过全局 Promise 包装的问题改用引擎级拒绝追踪解决，见设计决策 3 与新增任务 4.7。
- Wasm 测试的 Skiko 资源由 `:core:processSkikoRuntimeForKWasm` 提供；`:plugin` 复用已有任务，不添加 Compose UI 或 Compose Gradle 插件。
- 已通过 `:plugin:jvmTest`、`:plugin:jsBrowserTest`、`:plugin:wasmJsBrowserTest`（各 10 项）与 `:app:shared:jvmTest`（400 项），共 430 项测试；`openspec validate add-quickjs-plugin-system --strict` 通过。
- 已通过 `:app:webApp:jsBrowserDevelopmentExecutableDistribution` 与 `:app:webApp:wasmJsBrowserDevelopmentExecutableDistribution`；两个 `app/webApp/build/dist/<target>/developmentExecutable/` 目录均包含 glue、worker 与 QuickJS wasm。
- 本机验证命令使用 `./gradlew --no-daemon --max-workers=1 '-Dorg.gradle.jvmargs=-Xmx4096M -Dfile.encoding=UTF-8' -Pkotlin.compiler.execution.strategy=in-process`；浏览器测试通过 `CHROME_BIN` 使用本机缓存的 Chrome 148。默认 2 GiB 堆不足以同时链接多个平台，因此限制了并发并只覆盖本次命令的堆配置。构建及其已跟踪子进程均已退出。
- 当前完成 10/55 项，后续运行时、存储、权限、宿主 API、页面及完整端到端验证尚未完成。上述测试是本阶段的验证，不代表插件功能已完整实现。

## 平台验收边界（2026-09-30）

- 当前环境为 Linux。iOS 编译与运行、Android 真机及 R8 release 运行、macOS/Windows 打包和 Windows ARM64 不可用提示的真机表现需要对应平台继续验收，不能以 Linux 测试替代。
- 2026-09-28 的 10/55 与 430 项测试为当日历史记录；后续结果另行登记，不作为当前完整插件功能的验收依据。

## 测试清理问题（2026-09-30）

- 早期私有路径测试将符号链接指向真实应用数据目录，并使用 `File.deleteRecursively()` 清理别名目录；该函数会跟随目录符号链接，可能删除目标中的内容。由于缺少执行前快照，无法确认原有数据是否受影响。已改为链接到测试自己创建的夹具，并在递归清理前显式删除链接；后续测试不再通过链接清理真实应用目录。

## 自动验证与手工验收状态（2026-09-30）

- JVM 全量：`:plugin:jvmTest` 33 项、`:core:jvmTest` 1505 项（其中 3 项外部集成测试跳过）、`:app:shared:jvmTest` 404 项，共 1939 项通过、3 项跳过。关闭 Pro 后，`-PincludeProMain=false :plugin:jvmTest :app:shared:jvmTest` 分别通过 33 项和 286 项；该配置也复验了最新网络取消清理、引擎释放失败隔离与文件页提示代码。
- JS/Wasm 浏览器各 31 项通过，覆盖真实引擎、未处理拒绝、Worker 看门狗与重建、IndexedDB，以及公共运行时/权限/配额测试。`:core` 的 Skiko 资源同时提供给两种测试链接任务，避免插件模块额外引入 Compose Gradle 插件。
- 历史验证（旧示例及打包任务已移除，当前使用 sdk-showcase）：示例由 `:plugin:packageHelloPlugin` 生成到 `plugin/build/examples/hello-toolbox.fsplugin`，真实 JVM 端到端用例覆盖页面、文件动作、KV 重启保留、通知点击和错过闹钟。SDK 经 TypeScript strict/noEmit 校验，示例经 Node ES module 语法检查。
- 10.4/10.5 仍需手工验收：当前电脑控制工具未提供可连接的 Desktop 应用或浏览器（IAB 和 Chrome 均返回不可用），不能检查安装同意、系统通知点击及页面持续响应等完整用户流程。对应任务保持未勾选，不以构建或单元测试替代。
- Android debug 与 JS/Wasm Web 开发产物均构建成功。五种 APK 的 QuickJS 原生库已检查；两种 Web 目录中的 bridge、Worker、自定义 WASM 模块和二进制均与源码 SHA-256 一致。最后全量命令同时通过 JVM、双浏览器测试及上述三个构建目标，构建与已跟踪子进程均已退出。
- core 的 3 项跳过用例需要外部 FTP、SMB 或设备吞吐测试服务，当前未配置；没有将这些用例计入通过数。
- 最后以关闭 Pro 的配置再次验证，插件 33 项、共享 UI 286 项全部通过；构建及其已跟踪子进程均已退出。当前 55/57 项完成，仅 10.4/10.5 保留待手工验收，不归档。

## Pro 与插件版本绑定验证（2026-10-01）

- 移除独立的 `includePlugin` 构建属性，`:proMain`、`:plugin` 与 `:plugin:quickjs-patched` 一同受 `includeProMain` 控制。预览、发布和共享测试工作流已有的 `pro` / `no-pro` 矩阵及测试任务保持不变；此前关闭 Pro 仍包含插件的验证记录属于旧构建策略。
- Pro：`-PincludeProMain=true :app:shared:jvmTest :app:webApp:copyQuickJsResourcesToJs :app:webApp:copyQuickJsResourcesToWasmJs` 通过，共享 UI 406 项测试全部通过；临时 Gradle 初始化断言确认三个模块与共享 UI 插件依赖均存在，JS/Wasm 两套输出中的 5 个插件资源文件均与源码一致。
- no-pro：使用与 CI 相同的环境变量 `ORG_GRADLE_PROJECT_includeProMain=false` 执行 `:app:shared:jvmTest :app:webApp:jsProcessResources :app:webApp:wasmJsProcessResources` 通过，共享 UI 282 项测试全部通过，包含 `NoPluginIntegrationTest`；临时初始化断言确认三个模块与插件依赖均不存在，两套输出中的残留插件资源已删除，SQL wasm 保留，JS/Wasm Yarn 锁文件哈希不变。
- 额外执行的 Pro `:plugin:jvmTest` 共 42 项，39 项通过、3 项失败：`PluginDevelopmentConnectionTest.failedPairingRemovesPersistedCredentialAndRejectsV1BeforeApproval` 断言遇到虚拟时间超时；`PluginUiTreeTest.validatesTypesTokensPackagedImagesAndTreeLimits` 的旧断言仍要求拒绝新布局允许的 `width`；`PluginWidgetDevelopmentTest.realEnginePreservesStateInputAndContextRollsBackAndHotRestartsLatestBuild` 第 76 行断言失败。本次没有修改插件运行时代码，这些结果不计为全量测试通过。
- 所有 Gradle 命令使用 `--no-daemon --max-workers=1`、4 GiB Gradle 堆与 `-Pkotlin.compiler.execution.strategy=in-process`；每次成功或失败后均确认本次 Gradle 及已跟踪子进程退出。CI/CD 矩阵解析检查与 OpenSpec 严格校验通过。当前完成 56/58 项，10.4/10.5 仍待原有手工验收。
