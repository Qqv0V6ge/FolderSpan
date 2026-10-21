# DevTools 运行时接入与生产验证

## 当前结果

2026-10-12 完成锁定 QuickJS、现有补丁及原生/Web 调用链检查，并执行 Linux C 引擎基线探针。4 项基线检查通过；这些结果证明现有中断不能充当可恢复调试暂停，不证明新暂停实现已经失败或不可实现。后续已新增并通过真实 Native/WASM 暂停候选，详见文末证据；基线结果不改写，完整生产 DevTools 仍未验收。

原设计中的“在断点处可恢复地让出宿主拥有线程”不能只改一个中断回调：现有同步脚本调用栈，以及 JS → JNI/Kotlin → JS 的回调和宿主返回值都需要一起处理。任务 1.2 开始前需要固定这一恢复机制，不能用主线程阻塞、异常后重新执行或嵌套 UI 消息循环替代。

## 锁定来源与接入位置

使用 `plugin/quickjs-patched/native/source-lock.json` 中的 QuickJS commit `04be246001599f5995fa2f2d8c91a0f198d3f34c`。探针复用 `prepare_graphics_roots`，从校验摘要的归档重新解压，依次加入现有 job owner、异常/取消、弱引用保留及图形根补丁；不修改生产源码或原生库。

| 接入点 | 已确认的现状 | 调试实现必须处理的内容 |
|---|---|---|
| `JS_CallInternal` | 普通函数的 `JSStackFrame` 是 C 局部变量，参数/局部/操作数存储使用 `alloca`；JS 调用递归进入解释器 | 保留当前 PC/SP、局部值、上层调用返回位置及 C/宿主调用链，暂停后不能引用已返回栈上的指针 |
| `JSStackFrame` / `JSFunctionBytecode` | 有当前函数、参数、局部值、闭包引用、文件及 PC→源码位置信息；不属于现有公共检查 API | 受信的栈帧/变量检查、行列映射、引用代次及安全访问器展示 |
| `TOK_DEBUGGER` / 语句源码位置生成 | `debugger;` 被解析器跳过，源码位置信息不等同于可执行暂停钩子 | 增加真实语句检查点与 debugger 语句语义，不能依赖现有中断采样精确停到源码行 |
| `JS_SetInterruptHandler` / `js_poll_interrupts` | 返回 0 继续执行，非 0 抛不可捕获异常；同步函数退出时释放局部存储、关闭变量引用并弹栈 | 调试挂起必须区别于资源超限终止，恢复不能通过清除中断和重新调用实现 |
| generator/async 的 `OP_yield` / `OP_await` | 为其特定函数保存状态，普通递归 JS 调用没有对应暂停续体 | 不能把已有 async 状态当作任意同步调用栈的恢复实现 |
| job owner、异常边界和图形根补丁 | 任务归属及图形资源管理随执行边界、回调和 GC 生命周期维护 | 暂停不能先执行边界退出/清理再假装栈帧仍有效；销毁时必须释放所有保留状态 |

原生 `QuickJsPluginEngine` 把 `pluginDispatcher` 同时传给 `QuickJs.create`，默认值为 `Dispatchers.Main.immediate`。`runSlice` 使用这个上下文；图形 `invoke`、`executeDisplay`、`executeInput`、`invokeAmbient` 直接通过 `callFunctionSync` 重入脚本，部分需要同步返回 String/Boolean。JNI 入口持有递归 `js_mutex` 并调用 `JS_Call`；iOS 桥接同样同步调用 `JS_Call`。`GraphicsHostBridge` 在公开操作中断言实际资源拥有线程。

因此仅把 actor 移到后台线程也不解决全部问题：需要同时固定图形回调的线程、返回值与发布方式，禁止 UI 线程等待已经暂停的脚本。当前 `PluginInstance.pauseForReplacement` 只在已经结束的引擎入口之间暂停 actor，不能停住运行中的任意 JS 行。

Web 的 `evaluate` 和 `drainJobs` 分别同步调用 `evalCode`、`executePendingJobs`；既有 WASM 构建没有异步栈挂起配置。独立 Worker 只解决其他实例隔离，仍需可恢复地让出暂停目标自己的消息循环才能处理恢复和撤销。

参考 [QuickJS CDP 调试器的 Debug Flow](https://github.com/G-Yong/QuickJS-Debugger#debug-flow) 在断点处阻塞等待恢复；其栈检查 API 可供研究，但该暂停方式不能直接移植到当前主线程/Worker 架构。

## 最小私有接口职责

下列职责用于任务 1.2 的接入设计，不是已实现的符号或对作者公开的 SDK API：

- **配置/释放**：在开发实例执行业务模块前安装受信调试钩子，销毁或失去控制会话时释放；正式实例不启用。
- **暂停检查点**：提供当前源码位置、调用深度和暂停原因，并保留可恢复的执行状态；与资源中断终止区分。
- **推进**：继续、单步进入/跳过/退出和取消暂停；必须在原拥有上下文或经过验证的新开发执行架构中推进，不重放已发生的宿主副作用。
- **检查/求值**：按当前暂停代次获取栈帧、局部/闭包及对象属性；不自动执行 getter，显式求值单独受预算和原授权约束。
- **生命周期/预算**：累计实际执行时间、排除暂停等待，协调更新、断连和撤销，保留 job owner、同步 reentry、GC 根与图形资源释放顺序。

调用链影响范围包括锁定源码补丁生成、JNI 和 iOS 同步桥接、QuickJs Kotlin 适配、`PluginEngine`/actor、图形回调桥接，以及独立开发 Worker/WASM。需要更改执行线程或图形返回语义时，先修订 design.md 和对应测试计划，不能只修改默认 dispatcher。

## 已执行探针

新增 `plugin/quickjs-patched/debugger-spike/probe.c` 与 `verify.py`，复用已有源代码锁、补丁准备、编译和运行检查工具。探针只编译隔离的测试二进制，不接入 Gradle、JNI、真实应用或生产 WASM。

```bash
python3 plugin/quickjs-patched/debugger-spike/verify.py \
  --work plugin/build/devtools-pause-baseline-20261012-v2 \
  --archive-cache plugin/build/quickjs-custom/owned/archives
```

复验应改用新的 `--work` 目录；脚本拒绝覆盖已有证据。

| 检查 | 实际结果 |
|---|---|
| `debugger;` 后的语句 | 直接执行，没有暂停 |
| 中断钩子返回 0 | 同次求值继续完成循环，没有交还宿主 |
| 中断钩子返回非 0 | 嵌套调用因 `interrupted` 终止，业务 catch 不执行 |
| 清除中断并清空任务队列 | 不恢复原调用；可执行新求值，已捕获闭包值仍可读取 |

本次证据位于 `plugin/build/devtools-pause-baseline-20261012-v2/verification.json` 与 `stdout.txt`。生成的完整补丁源码摘要为 `c347710b2b9ea3b1d7a1b226f0998c18ac61150f4d85101bbc83e30952f19ad7`，探针二进制摘要为 `06d865d615be571097203e4d72c59cc32e4a9c25e79801ff82308ff8cd2e086f`；报告显式记录 `hostDebuggerAccepted: false`。

编译出现锁定上游 `js_default_module_normalize_name` 的 const 限定符警告，编译及四项断言均成功。编译器和测试进程已经退出。本轮未运行 Gradle、没有替换运行时产物，未实施或声称完成任何 DevTools 面板。

## 已选择的恢复机制与后续验证

用户于 2026-10-12 明确选择开发实例专用执行线程并重构 UI/图形桥接，开发与正式分开。design.md 已更新，恢复机制不再等待用户选择。

原生调试在开发专用线程上保留真实同步栈并接收检查/恢复命令；宿主主线程不等待脚本，UI 通过有界异步事件与最后已提交快照交互。正式实例保持原路径。Web 开发实例使用独立 Worker，并通过钩子内有界同步 HTTP 控制保留 Wasm/JS 栈；Asyncify 的宿主重入重放已由负向探针排除。上述新方案尚未完成全宿主先决验收；四项基线检查保持原有范围，不改写为完整调试通过。


## 专用线程与独立 Worker 的候选证据

用户已确定开发与正式执行路径分开，并于 2026-10-12 要求先忽略全平台验证。下面按实际执行范围登记，延期的平台没有计为通过。生产开发工厂及图形代理已开始接入；这些候选报告不代表正在修改的生产代码已经通过编译或应用页面验收。

| 实际验证 | 结果与证据 |
|---|---|
| 锁定 C 引擎调试补丁 | `plugin/quickjs-patched/build/debugger-candidate-12/verification.json`：19 项自检通过，真实断点、三种单步、闭包/局部编辑、const/TDZ、异常传播、取消和 UTF-16 源码列。仅 all/off 异常暂停，uncaught 仍待实现。 |
| Linux JNI 与执行预算 | `plugin/build/devtools-jni-candidate-06/verification.json`：11 项 JUnit（7 项原同步调用、线程重入及 3 项预算检查）；暂停 400ms 不消耗 250ms 事件预算，暂停前后的已消耗时间累计，嵌套 Kotlin→JS 回调不重放；Unicode/NUL 结果往返通过。 |
| Native TypeScript 映射 | `plugin/build/devtools-native-source-mapping-02/verification.json`：原始 TS 断点、行列、局部/闭包、三种单步及另一真实 VM 暂停期运行通过。复用锁定 esbuild 与 node:module SourceMap，没有另写映射解析器。 |
| 真实 Desktop 引擎及 actor | `plugin/build/devtools-actual-native-engine-04/verification.json`：冻结生产 QuickJsPluginEngine 副本、原 PluginInstance actor、真实 PluginPackage/main/prelude/runSlice，断点后续跑输出 43；暂停期间未改的正式默认 Main 工厂及 actor 输出 FORMAL:7。未验证 DesktopApp 页面。 |
| Desktop 完整 SDK / Canvas / UI | `plugin/build/devtools-native-thread-surface-20261012-v18/verification.json`：完整 SDK 以 host:/ 加载、作者代码以 plugin:/ 编译；32MiB 堆下真实 Canvas draw 暂停，另一实际 ComposeScene 继续显示旧画面并更新 UI，另一 VM 可运行；旧输入 ticket 拒绝，新输入仅执行一次，原帧 lease 和全部图形资源由拥有线程释放。 |
| Android 非 Main ComposeView | `plugin/build/devtools-android-compose-owner-20261012-v3/verification.json`：真实设备独立 HandlerThread/Looper、私有 VirtualDisplay/Presentation、attached anchor、独立 Lifecycle/SavedState/ViewModelStore，原 Android ComposeView/UiApplier 绘制通过；等待 400ms 时 Main 更新 37 次，资源与隔离 APK 进程释放。此报告不含 JNI 调试。 |
| Android JNI 编译 | `plugin/build/devtools-android-jni-candidate-02/verification.json`：四 ABI 编译成功，源码同冻结候选 12；编译不代表设备执行验收。 |
| WASM 原 owner runtime / Main broker | `plugin/build/devtools-wasm-broker-20261012-final/browser-sync-verification.json` 与 Firefox 报告：真实锁定引擎、原模块加载器/Promise 作业/前导代码、TS 映射/变量/三种单步，独立 250ms 求值预算，超过原 4 秒 watchdog 的 4.2 秒暂停仍保持在途请求；正式共享 Worker 的插件继续运行；服务失联时 Main 终止该开发 Worker。 |
| WASM Widget / Canvas / 主界面 | `plugin/build/devtools-wasm-graphics-broker-20261012/graphics-verification.json`：完整 Kotlin/Wasm/Skiko graphics-worker、真实 StatefulWidget/Canvas、TS drawRect 行断点及原 DrawScope，暂停时真实 Main 按钮、计时器、iframe 与正式共享 Worker 可用；恢复后红色像素正确，关闭无原生待清理资源。Main Kotlin registry 尚未验收。 |

冻结调试引擎 `quickjs.c` SHA-256 为 `a2da81f941cf52dd584b6c06a222ab61447bbd4984f2fc526396bba6ad533b32`。JNI 06 库 SHA-256 为 `16fb803e1f49ec8cdf98e60ba051f4ca64b65addd42b939950f51831f6216398`；Android 02 arm64 库为 `e02fb181554fbf33fbb796da68477574ecb10c69e4fae16d4327f45c4536052d`。各报告保留各自输入摘要，不把早期 SDK 图形报告误当作最终 JNI 06 复验。

Native 候选控制保持真实同步 C/JNI/Kotlin 栈，命令只由拥有线程执行。Web 使用钩子内有界同步 XHR 保持完整 JS/WASM 重入栈；Asyncify 负向验证会重放 JS 宿主副作用，因此未采用。Chromium/Firefox 的环境均为 crossOriginIsolated=false，没有关闭安全限制或要求 SharedArrayBuffer。

上述段落记录候选阶段，当时尚未完成生产代理、求值预算、对象句柄、异常模式及完整面板。后续生产验证单独登记如下，不改写早期报告的输入或范围；私有调试接口没有向插件作者 SDK 导出。

## 生产接入与本机验证（2026-10-13）

生产默认开发工厂已使用独立 Native owner 与 Main 图形代理，正式工厂保留原执行路径。宿主用独立控制轮询传递六字段目标身份，暂停时仍能执行 Main 检查和纯原子暂停/撤销。原生控制只在真实暂停回调中处理私有邮箱；Web 使用专用 Worker 与可信同步控制钩子。

| 已执行检查 | 证据和实际范围 |
|---|---|
| 私有 Native C11 / JNI09 | `plugin/build/development-debugger-jni-09/verification.json`：真实对象分页、失效引用、getter 不执行、全局/栈帧求值、可执行行、手动暂停及独立预算。JNI 12 项通过；未用日志代替真实暂停。 |
| 生产开发工厂与生命周期 | `plugin/build/devtools-production-integration-tests-05-results/`：4 个 `NativeDevelopmentDebuggerTest` 及共享 UI 高亮检查通过，使用真实生产端口。线程 shutdown 后等待 executor 及物理 Thread 退出；高亮不增加布局或输入层。 |
| 生产 Canvas 隔离对照 | `plugin/build/devtools-canvas-no-controller-baseline-08.processes.json` 与 `devtools-canvas-controller-profile-09.processes.json`：同专用 owner/Main 画面代理，关闭/开启控制桥分别 118/124 ms 首屏，通过原 250 ms 限额；仅测试用 headless Swing 心跳保持 EDT 活动，生产预算未扩大。 |
| 首次配对入口暂停 | `plugin/build/devtools-live-host-browser-03-results/_plugin_jvmTest/xml/TEST-com.folderspan.plugin.PluginDevelopmentInitialDebuggerPairingTest.xml`：真实 SDK 入口 `debugger`、实际 pause epoch、继续响应确认一次、入口执行一次、首屏和关闭后线程退出均通过。HTTP 只替代服务，不替代引擎。 |
| 生产 Web C11 | `plugin/build/devtools-production-web-rebind-worker-20261012/`：Chrome/Firefox 各 20 项真实 VM 检查，包括忙循环手动暂停、求值/对象、真实可执行行、初始断点、同 VM 重绑定不重播、错误重绑定拒绝、预算累计和离线撤销；所有进程退出。 |
| 浏览器界面 | `plugin/build/devtools-ui-browser-02/verification-{chromium,firefox}.json`：各 24 项真实浏览器检查，后端为明确标记的有界 API fixture，涵盖五面板、键盘操作、截断、历史源码、失效对象、断点禁用、Network 清空显示及旧宿主提示。此项不代替真实宿主端到端。 |
| 服务与分发 | `plugin/tooling/test/{dev,devtools}.test.mjs` 当前 10 项服务检查及完整工具 28 项通过：浏览器凭据独立、同源与 CSP、旧宿主兼容、目标占用/代次、暂停双通道、真实可执行行绑定、历史源码不误套新构建、截断和持久断点禁用状态。 |

`plugin/build/devtools-tooling-final-01.processes.json` 确认完整工具测试及全部子进程退出，正式 npm 包包含三个工具静态资源。

完整真实宿主与浏览器链路已通过，下文将最终内核、生产回归与端到端证据分开登记。Android、iOS、Web Wasm 宿主及其余 Desktop 的完整验收按用户要求延期，不能将编译或候选结果描述为全平台通过。

### 最终异常内核与生产回归

SDK 的单行压缩源码包含普通消费处理器及报告处理器，不能按整行或函数名统一标成透明。私有宿主策略复用已验 catalog URI 和 SHA-256，预登记精确 UTF-16 位置；首次同 realm 的实际模块编译核对完整源摘要，给确切 catch target 和处理器字节码身份打标并检查数量，后续同 URI 编译不继承。模板最多 8 个，源码最多 4 MiB，关闭时释放引用；作者代码和浏览器公开命令不能注册此策略。

- `plugin/quickjs-patched/build/trusted-exception-source-02/verification.json`：原 52 个脚本检查及真实 SDK 115 KiB 编译的 2 个 catch/2 个处理器、emoji/CRLF 相邻位置、源摘要不匹配及重编译隔离验证通过。摘要辅助另通过 18 个向量，见 `plugin/build/devtools-trusted-sha256/verification.json`。此 C 项实际编译 SDK，未将未链接其依赖的编译视为 SDK 执行。
- `plugin/build/uncaught-debugger-jni-02/verification.json`：11 项真实 JNI 检查通过，覆盖原同步调用、已加载前导脚本、原错误现场/闭包、取消及精确源登记；合成压缩 SDK 用于独立边界检查。全部 owner 线程退出。
- `plugin/build/devtools-production-final-native-04-results/`：生产默认开发工厂的 33 项插件回归和共享 UI 高亮检查通过；实际 SDK Widget `await` 后抛错在作者位置暂停，继续产生原 TS 诊断，真实浏览器五面板及暂停保存/编译失败保留旧版本已经走通。完整重连链路另记录最终端到端结果。
- `plugin/build/devtools-production-uncaught-worker-20261013/development-debugger-{chromium,firefox}.json`：Chrome/Firefox 各 26 项真实 WASM 检查通过，保留原 20 项回归，新增同步/await 未捕获及作者捕获、真实 SDK Widget async handler 两例。SDK 路径用有界 host ABI stub 执行真实 SDK，不声称完整 Web 应用页面验收。所有 browser/server/emcc 进程退出，产物已替换 tracked Web 资源。

最终 `quickjs.c` SHA-256：`7661e8cb490cee25e009d930c424201800994dcdc028c6a346f738a2f5e44edc`；私有 helper：`28ef7caebc1bbc54fe3d892a95d8af22180bc38fe79931d46788d2577a6db0ae`。JNI02 library：`c3dbbb02bfb9ce0faed910349034170e4db4e81889a6dc22547145f7807e05e1`；tracked WASM：`1b625329e3be0e7e4f1d61c26c5a83c5a3aa32b34a101f148ca802660d637f05`。报告的旧 `exceptionDebuggerQuickjsSha256` 记录流水线中间源；最终源键为 `trustedExceptionSourceQuickjsSha256`。

未捕获异常采用原抛出活栈的 catch 预测：当前 try/catch 和已登记的 Promise 链按实际元数据判断，未来同步处理只做有界预测；未来 `finally` 返回可能覆盖错误，但调试器仍可在原 throw 提前暂停。未声称可预知未来任意业务执行结果。

### 完整真实宿主端到端

`plugin/build/devtools-live-host-browser-final-11-results/_app_shared_jvmTest/xml/TEST-com.folderspan.ui.screen.plugin.PluginDevtoolsLiveUiTest.xml`：1 项真实端到端通过，没有跳过、失败或错误。使用生产默认开发工厂、真实 SDK Widget、实际开发管理器/HostApi、Compose 渲染、Node 开发服务和 Chromium 140；只模拟上游 HTTP 响应，引擎、调试协议、网络授权/记录和 KV 均走真实路径。不是 DesktopApp 入口或其他平台实机验收。

`app/shared/build/reports/plugin-devtools-live/verification.json` 记录 21 项检查及五面板截图：发布树与原生高亮、TS 真断点/调用栈/局部、栈帧与全局求值、对象属性、真实 SDK async 异常及 TS 诊断、暂停期网络/存储检查、保存后原调用只执行一次和新实例断点重绑、编译失败保留旧页与旧源、运行失败回退、暂停断开后继续及重新占用、服务重启后新 epoch/实例保留 count=7、离线撤销。相同 id 的正式插件在开发暂停期仍可点击，最终 count=1 和 KV 值 99 未受影响。

重启服务时，新工具地址可能只改变同一页面的 ticket fragment。工具页监听新 fragment 建立新会话、丢弃旧会话响应；测试使用原地址导航，没有通过强制 reload 绕开此入口。目标连接用完整六字段身份及实际 claim 回执确认，不能用旧页面的连接文字替代当前服务状态。

浏览器报告在清理前生成，资源退出由同轮 JUnit `finally` 的物理 owner 线程和本次 Node/browser 子进程断言、`plugin/build/devtools-live-host-browser-final-11.processes.json` 的 `exitCode=0, remaining=[]` 联合证明。此前 04 的插件 33 项及高亮 1 项独立通过，但其整轮曾因端到端断言失败退出 1，保留该历史，不写成整轮通过。

`plugin/build/devtools-platform-compile-final-06.log`：Android、JS、Wasm Kotlin 编译与最终源码 Android 四 ABI 库构建成功，其进程报告同样 `remaining=[]`；编译不能替代 Android 设备或其他平台完整验收。教程站 typecheck/build 成功日志位于 `/tmp/folderspan-devtools-docs-{typecheck,build}-20261013.log`。

真实浏览器端到端通过 `-PpluginDevtoolsBrowserAcceptance=true` 显式启用，普通 JVM 测试跳过这项外部浏览器验收。驱动默认加载可解析的 `playwright` 包和其浏览器，也可用 `PLAYWRIGHT_MODULE` 与 `CHROME_BIN` 指定已有环境，不依赖本机缓存目录。显式启用后，缺少浏览器环境或任何流程失败都使测试失败，不能转成跳过。第 11 轮确认启用时没有跳过；`plugin/build/devtools-live-browser-default-skip-12-results/` 确认默认配置只跳过此 1 项外部验收，其启动器同样 `exitCode=0, remaining=[]`。两个驱动文件作为 Gradle 测试输入跟踪，修改后会重新运行。

## WebSocket 通信调整与复验（2026-10-13）

浏览器与支持该能力的宿主调试链路默认使用 WebSocket；首帧鉴权，状态变化推送，RPC 使用递增编号关联结果。宿主通过合并的 VM 状态、命令完成和服务通知信号处理调试，不将旧 100 ms HTTP 轮询改成等频 WebSocket 轮询。仅配对、构建下载/更新、日志上传、旧服务兼容和 Web Worker 同步暂停控制保留 HTTP。同步暂停入口保留原 JS/Wasm 活栈，普通 WebSocket 回调不能替代该入口。

- `plugin/build/devtools-websocket-node-confirmed.{log,json}`：原 28 项和新增 8 项，共 36 项通过，实际 npm 子进程 `exitCode=0, remaining=[]`。包含双角色鉴权、准确 Origin/Host、64 条连接及第 65 条拒绝、32 在途请求、字节及输出限额、5 秒鉴权期限、真实 ping/pong 保活、断线清理及旧连接关闭不撤销新连接。真实空闲 16 秒跨过旧目标 15 秒存活期，没有状态/调试唤醒轮询。
- 同 Node 验证覆盖 Web 暂停通道联通：HTTP 发布真实协议暂停状态后，浏览器收到 WS 推送；浏览器 WS 栈请求由 HTTP 控制通道消费，关联结果沿 WS 返回且没有重放。该项验证服务传输，不将测试暂停状态当成另一次真实 Wasm VM 验收。
- `plugin/build/devtools-ui-websocket-01/verification-{chromium,firefox}.json`：Chrome 140 / Firefox 141 各 29 项通过，仍明确 `realQuickjsBackend=false`。保留原五面板检查，新增无效会话拒绝、暂停连接关闭后引用/控件清理、不重发或自动重连、新 ticket 同文档重建连接、空闲不周期查询状态；各进程报告 `remaining=[]`。
- `plugin/build/devtools-websocket-integration-02-results/`：宿主连接 3 项、原 Native 调试 4 项、原开发连接 2 项和首次入口配对 1 项均通过。覆盖背压下并发编号按实际发送顺序、32 在途上限、超时/晚回复不串请求、断线失败且不重放、10 秒虚拟空闲无查询。
- 同轮实际 Native SDK/Node 服务/Compose/Chromium 端到端通过，`app/shared/build/reports/plugin-devtools-live/verification.json` 记录 23 项及真实后端。包括此前全部 21 项业务/生命周期检查及 WS RPC、推送、新 ticket 重连；工具页仅进行 HTTP 会话初始化，状态推送和连接关闭均被捕获。结合 JUnit 清理断言和启动器 `exitCode=0, remaining=[]` 证明退出。
- `plugin/build/devtools-websocket-platform-03.{log,processes.json}`：新增 Ktor WebSockets 客户端的 Android、JS、Wasm Kotlin 编译通过，进程全部退出。该项不代替延期平台的实机运行。

首次正常网络 Gradle 被 SDK registry 连接拒绝的重试阻塞，已仅对本次进程树发送 SIGINT，记录 `devtools-websocket-integration-01` 的 `exitCode=130, remaining=[]`；随后离线缓存运行同一测试逻辑通过。Node 的一次完整断言通过后外层退出 143，原因未确定，原记录保留，最终以独立 Python 启动器直接记录的确认运行退出码 0 为准。

文档站 typecheck 通过；首次 build 因 Webpack 缓存恢复错误退出 13，执行项目 `npm run clear` 后正常 build 成功，日志为 `/tmp/folderspan-websocket-docs-{typecheck,build-02}-20261013.log`。`plugin` 本地与远端无发布 tag，非浅克隆，根 v1.0.0 不含该模块；保持私有版本 1，新增传输能力和固定 `ws@8.22.0` 依赖，不改变公共 SDK、包格式或持久化格式。

最后核对修正了多个项目同时初始化派生客户端、更新连接表的竞态：客户端创建和清空使用独立互斥锁，连接表使用不可变快照的原子增删；不改变已有项目注册表。`plugin/build/devtools-websocket-final-04-results/` 随后再次通过全部 10 项宿主检查和 23 项真实端到端检查，同轮 Android/JS/Wasm 编译成功；`devtools-websocket-final-04.processes.json` 确认 `exitCode=0, remaining=[]`，浏览器报告另保存为 `devtools-websocket-final-04-verification.json`。第 02/03 轮保留为修正前的实际范围，最终交付以第 04 轮为准。

## Sources 目录树、高亮及语法检查（2026-10-13）

Sources 增加构建路径目录树，文件的可访问名称保留完整路径，定位日志或栈帧时展开祖先。Node 复用现有 TypeScript 分类器和解析器，以 WebSocket `sourceAnalysis` RPC 分页返回词法范围，显式检查才返回全文基础语法诊断。分析只读取所选已保留构建，沿用会话、六字段目标、索引与 1 MiB 限额，不执行作者源码或增加依赖；单页词法标记、单行显示和诊断数量均有界。页面以文本节点显示标记，保留暂停行和断点状态，支持诊断行列跳转和跨页注释，旧分析结果不能覆盖新文件、分页或目标。只读历史源码继续绑定原构建，基础检查不包含类型检查。

- `plugin/build/devtools-sources-node-01.{log,json}`：完整离线 `npm test`（含 pretest fixtures）40/40 通过、0 跳过；实际 npm 子进程退出码 0，自身进程树 `remaining=[]`。包含原 36 项及新增 4 项源码分析检查，覆盖 TS/JS/TSX/JSON、模板/正则/跨行注释、UTF-16/行分隔符、完整源码诊断、数量限额、准确历史构建和 WS/HTTP 授权；不执行夹具作者代码。
- `plugin/build/devtools-sources-ui-01/verification-{chromium,firefox}.json`：Chromium 140 / Firefox 141 各 35 项通过，保留原 29 项并增加同名文件目录树/键盘折叠、真实 TypeScript 分类与诊断、Unicode/CRLF 和跨 250 行分页注释、260:16 错误跳转、迟到结果丢弃、暂停黄行/绑定蓝色行号/词法颜色叠加和历史构建分析归属。仍明确 `realQuickjsBackend=false`，不替代真实宿主验收；各启动器退出码 0，进程报告 `remaining=[]`。补充高亮返回等待后复验并目视 `source-analysis-chromium.png`，诊断下划线与词法颜色同时可见。
- `plugin/build/devtools-sources-live-01-results/_app_shared_jvmTest/xml/TEST-com.folderspan.ui.screen.plugin.PluginDevtoolsLiveUiTest.xml`：真实 Native SDK/Node 服务/Compose/Chromium 端到端 1 项通过，0 失败、错误或跳过。冻结浏览器报告 `plugin/build/devtools-sources-live-01-verification.json` 包含原 23 项和新增 2 项，共 25 项：实际 TS 目录树与颜色、通过 WS 检查精确原生构建；源码分析请求 15 次，其中显式检查 1 次。五面板、原栈暂停/恢复、保存与失败回退、重连/撤销和同 id 正式插件隔离均保留。结合同轮 JUnit 清理和 `devtools-sources-live-01.processes.json` 的 `exitCode=0, remaining=[]` 确认 owner、Node/browser、Gradle 及其子进程退出。

本轮只修改工具 Sources 与验收驱动，没有修改引擎、宿主或 Kotlin；不重复平台编译或将此前编译当成本轮实机验收。全平台真实闭环仍按用户要求延期，1.5/5.3 保留未完成。

同步本仓开发指南、工具 README 与文档站 development/troubleshooting 教程及两处 Markdown 索引。文档站 `npm run typecheck` 和 `npm run build` 均退出 0，日志为 `/tmp/folderspan-sources-docs-{typecheck,build}-20261013.log`，本轮未清缓存；OpenSpec 严格校验和根仓、plugin、文档站差异格式检查通过。任务共 37 项，35 项完成，2 项为已延期全平台验收。

## 私有目录、软件主题与自动连接（2026-10-13）

Application 新增私有文件子视图，沿用真实开发环境的 HostApi、私有 gateway 和原子块/索引提交；浏览器仅传根内逻辑路径。每页最多 64 条、每块读取 8 KiB，单次完整上传/编辑最多 16 KiB，二进制及较大文件只读预览和分块下载。所有修改携带不存在或 size/updatedAt 条件，在仓库提交锁中复核；文件修改时间单调递增并触及祖先目录，失败回滚不会删除其他调用新建的竞争目标。代码变更没有新增持久化格式，也未绕开原访问或容量限制。完整下载暂在浏览器内存组装，超大文件需改用流式保存，代码标记该限制。

软件实际 MaterialTheme 与已解析明暗模式发布 24 个颜色，当前/未来环境订阅单一 StateFlow 并唤醒已有调试泵；主题变化独立推送，关闭取消订阅。服务及 UI 只接受有界合法颜色，不接受任意 CSS。新工具会话或晚到可用目标自动 claim，尊重其他窗口占用和手动断开，显式选择目标恢复连接意图；不重连断开的 socket 或重放业务调用。Application 子标签复用主标签的方向键、Home/End、焦点和 tab 顺序。

- `plugin/build/devtools-files-node-01.{log,json}`：完整离线 `npm test`（含 pretest fixtures）42/42 通过、0 跳过、退出 0，自身 npm/node/esbuild 进程树 `remaining=[]`。新增检查验证私有文件能力与暂停 Main 通道、主题颜色边界与主题单独推送/去重；其余源码、配对、鉴权和 WS 回归保留。
- `plugin/build/devtools-files-platform-02-results/`：Inspector 7 项、公共私有目录 9 项、真实持久私有目录 6 项、开发主题 2 项，共插件 24 项，以及共享软件色板 1 项均通过，0 失败/错误/跳过。包含完整操作、同 id 正式/不同项目隔离、授权撤销、路径越界、16 KiB/8 KiB 限额、原子并发新建及覆写、失败不删竞争文件、同毫秒目录内容变化、主题唤醒/去重和订阅关闭。共享 Android 与插件 Android/JS/Wasm 编译通过；启动器 `exitCode=0, remaining=[]`。首轮 `devtools-files-platform-01` 因使用了不存在的旧 Android 任务名，在选择任务阶段退出 1，没有执行测试，进程已退出；修正为当前 `compileAndroidMain` 后第 02 轮通过。
- `plugin/build/devtools-files-ui-01/verification-{chromium,firefox}.json`：Chrome 140 / Firefox 141 原 35 项和新增 12 项，共各 47 项通过，Files 目录与 CRUD、完整 14,000 字节二进制上传/两块下载、18,000 字节文本只读、64 条分页、写冲突、迟到结果、自动连接/占用/手动断开及切目标、所有面板主题推送和安全 CSS 均验证。初次驱动在新增切目标后未恢复 Sources 就检查旧断点，失败记录保存在 `attempt-01`；只修正驱动恢复步骤，未削弱原断点检查。此组仍 `realQuickjsBackend=false`，不替代真实宿主。
- 最终 `plugin/build/devtools-files-ui-final-02/verification-{chromium,firefox}.json`：在上述 47 项基础上增加 Application 子标签 5 步键盘序列，共各 48 项通过；实际焦点、aria-selected、tabindex 0/-1 和视图显隐均核对。两组启动器退出 0，自身进程树 `remaining=[]`。旧 47 项证据保留；目录/冲突和明暗截图均已目视检查。
- `plugin/build/devtools-files-live-03-results/_app_shared_jvmTest/xml/TEST-com.folderspan.ui.screen.plugin.PluginDevtoolsLiveUiTest.xml`：真实 Native SDK/Node/Compose/Chromium 端到端 1 项通过、0 跳过，冻结浏览器报告 `devtools-files-live-03-verification.json` 共 28 项，保留原 25 项并新增打开/新 ticket 自动连接、实际软件 Light→Dark 色板推送、暂停期间私有文件保存与删除。软件主题经真实 MaterialTheme 序列化后由 Manager/环境传到 Node，不以 fixture 主题替代；Kotlin 使用真实 HostApi 再读确认开发内容，删除后文件不存在，同 id 正式 `/live.txt` 仍为 `formal-private`。同轮共享 JS/Wasm 编译通过；结合同轮 JUnit 清理断言和启动器 `exitCode=0, remaining=[]` 确认物理 owner、Node/browser、Gradle 及其子进程退出。

本仓指南、工具 README 与教程站 development/troubleshooting 和两处 Markdown 索引已同步。教程站 typecheck/build 日志为 `/tmp/folderspan-files-docs-{typecheck,build}-20261013.log`，均退出 0；严格校验与三仓差异格式检查通过。只读 Git 复核 plugin 非浅克隆、本地与远端无 tag；根 v1.0.0 不包含 plugin，保留当前工具/SDK 开发版本和私有协议 1，无持久化迁移。任务共 42 项，40 项完成；已延期全平台实机验收 1.5/5.3 不计为通过。

## 实际运行资源与独立私有文件主标签纠正（2026-10-13）

用户反馈当前 39871 仍是旧 UI，随后明确私有文件应为顶部独立标签，紧接 Application 右侧。实际监听进程的工作目录是 `plugin/examples/sdk-showcase`，CLI 来自该项目的 `node_modules/@folderspan/plugin-tools`；它与仓库 `plugin/tooling/src` 是独立快照。旧 HTML/JS/CSS 均返回 `Cache-Control: no-store`，因此不能归因为浏览器缓存。已安装工具和仓库同为 0.1.0，但资源内容不同；SDK 的 308 个分发文件一致，不需要同步 SDK 或更改版本。

只同步工具的 5 个变更文件及新增 `source-analysis.mjs`，保留原 SDK、依赖与锁文件、开发项目身份和配对。原文件备份与安装内容摘要位于 `plugin/build/devtools-installed-tool-fix-20261013/previous-src/`、`updated-files.json`。每次重启前核对确切 PID、启动时间、父进程、工作目录和 CLI，向本次服务发送 SIGINT，并仅清理其进程树；`restart.json`、`restart-columns.json`、`restart-files-tab.json` 均记录旧进程 `oldRemaining=[]`。最终已为用户保留新的 `npm run dev` 开发服务，继续监听 39871；它不是验证遗留服务。新工具链接和含访问凭据的服务日志仅保存在权限 0600 的本地产物中，不写入本文。

最终 UI 使用六个主标签：私有文件紧接 Application，沿用主标签的方向键、Home/End、焦点和面板切换。Application 只加载 KV，私有文件面板只加载目录和文件，缺失文件能力不影响 KV。保留现有操作 ID、WebSocket 命令、授权及冲突保护；窄屏时文件列表与编辑区上下排列。中间两列布局的 `devtools-application-columns-*` 证据仅记录当时验收，最终交付以 `devtools-private-files-tab-*` 和实际 39871 最终资源为准。

实际运行宿主发布 `dark=false`、`primary=#3e6700`、`surface=#f7fbea`、`onSurface=#191d13`，与软件当前 MaterialTheme 及默认色定义一致。真实服务浏览器只读核对 CSS 和宿主状态的值相同，未用测试夹具颜色替代。主题发布链路无需修改；旧工具固定蓝色资源是本次颜色不符的来源。只读浏览器验收结束后释放自身控制、关闭自身浏览器，没有修改用户 KV、私有文件或重启宿主实例。

`http-verification-files-tab.json` 确认实际 39871 返回最终 HTML、bundle 和 CSS：存在 `tab-files`/`panel-files`、主标签顺序正确，不包含旧子标签或两列布局，源码检查与私有文件 RPC 仍存在，三项响应继续 `no-store`。安装的六个相关源码文件与仓库当前文件逐字节一致。今后修改仓库源码仍不会自动更新安装快照；`npm ci` 会恢复锁文件对应的发布包，本仓示例可直接执行 `node ../../tooling/src/cli.mjs dev` 使用仓库源码。本次没有发布 npm 包。

本仓指南、工具 README、活跃提案/设计/规范与教程站 development/troubleshooting 及两处 Markdown 索引已同步。最终教程站 `npm run typecheck` 和 `npm run build` 均退出 0，日志为 `/tmp/folderspan-files-tab-docs-{typecheck,build}-20261013.log`。此前两列布局的首次 build 因 Webpack 缓存恢复错误退出 13，保留 `/tmp/folderspan-columns-docs-build-20261013.log`；执行站点 `npm run clear` 后第二次与最终构建均成功。

- `plugin/build/devtools-private-files-tab-ui-01/verification-{chromium,firefox}.json`：Chrome 140 / Firefox 141 各 48 项通过，原 Files/Sources/WS/自动连接检查保留，验证第六个主标签顺序、方向键及 Home/End、焦点/ARIA、六个面板主题，以及桌面/900/540 px 布局。该组仍明确 `realQuickjsBackend=false`；两组进程记录退出 0、`remaining=[]`，截图已目视核对。
- `plugin/build/devtools-private-files-tab-live-01-results/_app_shared_jvmTest/xml/TEST-com.folderspan.ui.screen.plugin.PluginDevtoolsLiveUiTest.xml`：真实 Native SDK/Node/Compose/Chromium 端到端 1 项通过，0 跳过/失败/错误；冻结报告 `devtools-private-files-tab-live-01-verification.json` 包含 29 项，确认独立 Files 主标签与 Application KV 分开，保留原五个核心面板、真实断点/恢复、同 id 正式隔离、实际 Light→Dark 主题推送及暂停期间文件保存/删除。结合同轮 JUnit 清理断言与启动器 `exitCode=0, remaining=[]` 确认 owner、browser、Node、Gradle 及其子进程退出。
- `plugin/build/devtools-installed-tool-fix-20261013/actual-files-tab-verification.json`：最终实际 39871 服务只读浏览器核对通过，六个主标签、Files 紧接 Application 右侧、两个面板独立显隐、CSS 与真实软件宿主主题一致；截图 `actual-files-tab-screenshot.png` 已目视核对。仅请求 elements/storageList/filesList，自动占用一次后主动断开一次，没有文件或 KV 修改、暂停或实例重启；浏览器启动器退出 0、`remaining=[]`，用户当前开发服务继续运行。首次检查把空目录零高度 tbody 当作可见区域，已只修正验收为表格可见且等待列表加载，不修改生产代码或削弱数据检查。

本轮仅调整工具 UI、验收驱动、本地安装副本与文档，没有修改 Kotlin、引擎或私有协议；不重复已通过的 Node 42 项和平台编译，也不把此前编译当成本轮全平台实机验证。用户要求延期的 1.5/5.3 继续保留。

最终 OpenSpec 严格校验通过，日志 `plugin/build/devtools-private-files-tab-openspec.log`；根仓、plugin、教程站差异格式及本轮未跟踪源码/文档检查通过。任务共 45 项，43 项完成，剩余 2 项均为用户已延期的全平台实机验收。验证所启动的进程均已退出，实际用户开发服务保留运行。

## Sources 内容滚动、选中对比与默认软件色板（2026-10-13）

用户提供长源码与 Elements 选中行截图。复现发现 Sources 网格可用高度为 660 px，但编辑器被内容最小尺寸撑到 5574 px，代码区本身没有可用纵向滚动范围，文档高度达到 5687 px。修复编辑器最小高度、受限网格行及外层溢出边界后，同一 1280×800 静态极长样本文档高度为 800 px，代码可视区域 596 px、内容 5510 px，纵横滚动各 1000 px 时工具栏、标签与底栏位置不变。540×760 静态样本文档高度为 760 px，代码可视区 293 px，目录和调试侧栏保持独立滚动；这些是布局复现，不作为真实引擎验收。

选中行父元素已使用配对的 `primaryContainer/onPrimaryContainer`，但 `.node-type`、`.node-key` 等子元素仍覆盖为普通文字角色。修复子文字与图标的颜色继承、选中悬停底色，并沿用同一规则修正源码文件图标、选中栈帧补充文字和 Network/私有文件行。普通未选中语义颜色和源码词法角色保持不变。

默认 CSS 原为 Material 紫色色板，现有 22 个角色改为软件 `core/src/commonMain/kotlin/com/folderspan/ui/theme/Color.kt` 的内置 Light/Dark 值；收到所选宿主实际主题后仍逐项覆盖。现有 `renderState` 在 claim 前应用所选目标主题，目标被占用或手动断开仍保留其主题，无需改动控制或宿主发布逻辑。初始化新增一次 `applyTheme()`，修复缺少 ticket 的页面在进入错误指引前未应用系统暗色的问题；目标消失或连接关闭继续清除旧宿主内联色板，不缓存另一宿主主题。

实际 39871 安装副本只更新 `app.js` 和 `style.css`，六个相关源码与仓库逐字节一致。`plugin/build/devtools-scroll-contrast-actual-01/updated-files.json`、`previous-src/` 和 `restart.json` 记录本次内容与确切进程身份；旧服务进程树 `oldRemaining=[]`，新的用户开发服务继续监听 39871。`http-verification.json` 确认实际 HTML/bundle/CSS 返回新版默认绿色亮暗值、滚动约束、选中样式及启动主题调用，三项响应继续 `no-store`。SDK、依赖、配对与项目身份未改，服务日志及完整工具链接仅保存在权限 0600 的本地文件中。

开发指南、工具 README、活跃设计/规范与教程站 development/troubleshooting 及两处 Markdown 索引已同步。教程站 `npm run typecheck` 和 `npm run build` 均退出 0，日志为 `/tmp/folderspan-scroll-contrast-docs-{typecheck,build}-20261013.log`，本轮无需清缓存。没有修改引擎、Kotlin 或服务协议，因此不重复先前 Node 42 项或平台编译；全平台实机项 1.5/5.3 仍按用户要求延期。

- `plugin/build/devtools-scroll-contrast-ui-01/verification-{chromium,firefox}.json`：Chrome 140 / Firefox 141 各 51 项通过，保留原 48 项；新增 600 行、每行 900 字符源码的纵横滚轮/触边、固定工具栏/标签/底栏、左右区域独立滚动，软件内置 Light/Dark 选中子文字继承及对比检查，以及无 ticket 冷启动/有效会话无目标时的默认 22 个颜色角色。默认值直接读取软件 Color.kt，不用 CSS 副本作为预期。该组仍 `realQuickjsBackend=false`；两组启动器退出 0、`remaining=[]`，截图已目视核对。
- `plugin/build/devtools-scroll-contrast-live-01-results/_app_shared_jvmTest/xml/TEST-com.folderspan.ui.screen.plugin.PluginDevtoolsLiveUiTest.xml`：真实 Native SDK/Node/Compose/Chromium 端到端 1 项通过，0 跳过/失败/错误；冻结报告 `devtools-scroll-contrast-live-01-verification.json` 包含 30 项。新增实际源码在 800×520 视口滚轮纵横滚动时外层位置不变、真实已发布 Button 的三个选中子 span 使用宿主 onPrimaryContainer 与配对背景；原断点、五核心面板、Files、隔离及主题推送保持通过。JUnit 清理断言及本次启动器 `exitCode=0, remaining=[]` 确认 owner、Node/browser、Gradle 及其子进程退出。
- `plugin/build/devtools-scroll-contrast-actual-01/actual-browser-sources-verification.json`：实际 39871 只读 Sources 范围通过，读取真实生成源码，桌面 1380×840 与窄屏 540×760 的文档尺寸等于视口；真实滚轮横移 600 px、纵移 500 px，工具栏/标签/底栏/源码工具栏及目录位置不变，软件主题 `primary=#3e6700`、`surface=#f7fbea` 一致。只发送读取命令，结束释放自己的控制并关闭浏览器；用户开发服务保留。
- 同目录的 `actual-browser-verification.json` 和 `actual-browser-elements-selection.json` 保留现场 Elements 后续 RPC 返回 504、未进入节点选择的失败与限制，不把源码范围成功写成整个现场验收成功。`actual-browser-elements-availability.json` 记录另一只读请求成功返回 255 节点/首 64 节点/1 页面；未添加虚假节点或触发业务操作。三组实际浏览器启动器均 `remaining=[]`，其中两组综合/Elements 验收退出 1，范围成功报告仅覆盖已完成的 Sources 与主题；选中配色由上述双浏览器及独立真实 Native 验收证明。

严格校验首次因追加后单条 Sources 规范超过 500 字符返回警告并退出 1，日志 `devtools-scroll-contrast-openspec.log` 保留；把独立滚动拆成单独 Requirement 后，`devtools-scroll-contrast-openspec-02.log` 校验通过。根仓、plugin、教程站差异格式及本轮未跟踪源码/文档检查通过。任务共 48 项，46 项完成，剩余两项仍为用户已延期的全平台实机验收。

## 应用 Logo 与刷新、短暂断线自动连接（2026-10-13）

用户要求左上角显示软件应用 Logo，并再次要求工具自动连接。Logo 使用共享应用 app_icon.png 的完整相同 PNG，31,496 字节，SHA-256 `75e177ab54deb6ae53915a34ef9af9580770b40812ad878505511304312f735b`，显示尺寸 28×28。静态服务显式增加 app-icon.png 与 image/png，CSP 仅开放同源图片；npm 现有 src 分发范围包含该资源，不增加依赖、favicon 或任意路径访问。

首次打开及迟到目标的自动连接已存在，本轮补齐去除地址 fragment 后刷新无法恢复、短暂传输断开无法恢复的行为。仅将 /session 已验证的 ticket 存当前标签 sessionStorage；刷新建立新工具会话，不重启插件 VM。临时握手或传输失败最多按 500/1000/2000/4000/8000 ms 重试五次，正常连接仍为状态推送。单一 timer、generation 与 AbortController 取消旧工作；关闭页面或新入口立即取消。恢复保留手动断开意图，不抢占其他窗口，旧求值和写入明确失败且不重放。401/403 或 socket 1008 清除失效入口并停止，服务重启换 ticket 后需新完整链接；浏览器禁止会话存储时，完整链接与当页恢复仍可用，刷新需要重新打开完整链接。

握手与业务数据错误处理分开，健康连接上的 Elements 504 或其他业务 403 只显示读取错误，不重建连接或清入口。审核曾担心业务错误被握手 catch 误当作重连原因，进一步核对发现原 refreshState/receiveState 已有会话守卫与错误处理；保留小范围 try 分界，并以真实业务错误回归核对，不将假设写成已观察到的生产故障。

- `plugin/build/devtools-logo-auto-node-01.{log,json}`：完整离线 Node 42 项通过，0 失败/取消/跳过，启动器退出 0、`remaining=[]`。原 HTTP 静态资源 fixture 验证 PNG 原图字节、image/png、同源图片 CSP、外站 Origin 拒绝及三个未知图片路径 404，没有新增重复 fixture。
- `plugin/build/devtools-logo-auto-pack-03-check.json`：最终 npm pack 的 18 个文件中，Logo、HTML/CSS/JS 及 dev.mjs 与最终源码逐字节一致，Logo 与软件原图一致；pack 启动器退出 0、`remaining=[]`。01/02 为此前 JS 中间态，仅最终 03 作为完整分发证据，本轮未发布 npm 包。
- `plugin/build/devtools-logo-auto-ui-01/verification-{chromium,firefox}.json`：Chrome 140 / Firefox 141 各 55 项通过，原 51 项保留，新增 Logo 字节/28 px/CSP、刷新恢复、短暂传输恢复及未确认请求不重放、手动断开保留/401 停止、健康业务错误保留连接。两组仍 `realQuickjsBackend=false`，启动器退出 0、`remaining=[]`。
- `plugin/build/devtools-logo-auto-live-02-results/_app_shared_jvmTest/xml/TEST-com.folderspan.ui.screen.plugin.PluginDevtoolsLiveUiTest.xml`：真实 Native SDK/Node/Compose/Chromium 端到端 1 项通过，0 跳过/失败/错误；冻结报告 `devtools-logo-auto-live-02-verification.json` 包含 31 项。新增真实 Logo 字节与加载尺寸、刷新后新工具会话自动重新控制同一宿主/revision/instance，VM 未重启；原 30 项行为保留。JUnit 清理断言及本轮启动器 `exitCode=0, remaining=[]` 确认 owner、Node/browser、Gradle 及其子进程退出。

真实宿主第 01 轮退出 1、`remaining=[]`：选择 helper 读到尚未控制后，自动 claim 在等待连接按钮启用前已完成，按钮因已连接保持禁用；故驱动在恢复构建阶段超时。失败记录确认 exact rev5 目标 `running/controlled=true/occupied=false`、UI 已连接且 claim 回执成功，Logo 与刷新阶段已通过。只修正 helper 等待“已连接或按钮可用”，再读确切目标状态决定手动 claim，保留完整六字段身份/运行/控制和 UI 状态最终断言，未延长超时或修改生产逻辑；第 02 轮通过。

实际 39871 已同步四个变更文件及新增 PNG，七个相关源码与安装副本逐字节一致。`plugin/build/devtools-logo-auto-actual-01/updated-files.json`、`previous-src/`、`restart.json` 保留内容与确切进程身份；旧服务 `oldRemaining=[]`，新用户开发服务继续监听 39871。`http-verification.json` 确认四个静态响应 no-store、同源图片 CSP、PNG 原图字节及新的连接逻辑；新链接带 ui 查询参数确保旧窗口整页加载新资源，访问入口与服务日志只保存为权限 0600 的本地文件。

教程与两处 Markdown 索引已同步，typecheck 退出 0。首次站点 build 因 Webpack 缓存恢复错误退出 13，日志 `/tmp/folderspan-logo-auto-docs-build-20261013.log` 保留；执行 `npm run clear` 后第二次 build 退出 0，日志 `/tmp/folderspan-logo-auto-docs-build-02-20261013.log`。本变更严格校验日志 `plugin/build/devtools-logo-auto-openspec.log` 通过；没有修改 Kotlin、引擎或私有协议，不重复平台编译或将编译算作延期实机验收。

`plugin/build/devtools-logo-auto-actual-01/actual-browser-verification.json`：实际 39871 Chrome 140 只读验收通过。打开自动 claim 一次，page.reload 缓存恢复再 claim 一次，前后六字段目标身份完全一致；报告只保留身份摘要，不输出 ticket 或缓存原值。Logo 两次 HTTP 响应均与原图字节相同，image/png、自然 512×512、显示 28×28，同源图片 CSP，页面/CSP 错误均为 0。仅观察自动 Elements 读取，没有求值、写入、暂停或重启 VM；最后主动断开自己的控制并关闭浏览器，启动器退出 0、`remaining=[]`，用户开发服务继续运行。初始及刷新后截图已保存于同目录。

最终安装七个相关源码与仓库一致，根仓、plugin、教程站差异格式和本轮未跟踪源/文档检查通过。任务共 52 项，50 项完成；只保留用户已延期的 1.5/5.3 两项全平台实机验证，不把本次浏览器、Native 或编译证明扩展为全平台通过。

## 页面显式连接入口（2026-10-13）

用户要求页面添加连接功能。顶部原生“连接设置”展示不含凭据的服务地址和独立服务状态，展开可填写完整 DevTools 链接，使用“连接服务”或 Enter 提交。“断开服务”取消请求、重试和 socket、释放控制并清除旧检查数据；当前已验证入口保留，可留空显式恢复。原目标操作明确为“连接实例/断开实例”。缺少入口或认证失效自动展开表单；错误链接在关闭当前连接前校验，不中断健康连接。成功后只清空已提交输入，作者新草稿保留；有效入口的刷新自动连接行为不变。

链接由标准 URL 解析，限制 HTTP/HTTPS、准确 /devtools 路径、无用户名密码及 fragment ticket；同源复用现有会话，其他来源整页导航到对应工具并保留 query，不将其凭据发送至当前服务。没有新增后端、公共接口、版本或依赖。界面和错误提示沿用软件主题，表单支持键盘、可访问错误状态和窄屏折行。

- `plugin/build/devtools-manual-connect-ui-final-02/verification-{chromium,firefox}.json`：Chrome 140 / Firefox 141 各 59 项通过，保留原 55 项；新增无 hash/cache 的页面表单、有效链接与 Enter、六类错误链接不发握手且保持连接、401 后新链接恢复、手动服务断开与缓存入口显式恢复、第二来源导航。第二来源只收到页面 GET，原服务未收到其 session POST；输入成功清空，状态不显示 ticket。两组仍 `realQuickjsBackend=false`，启动器退出 0、`remaining=[]`。首轮 01 混用了最后一行 submit 去重修改前后的 JS，保留历史但不作为最终源码完整证据；final-02 前后五资源摘要一致，JS SHA-256 为 `a556abfd3b0d604560621b51af0544f4bef4a4227b181437a8ddccbb5abaa864`。
- `plugin/build/devtools-manual-connect-node-01.{log,json}`：完整离线 Node 42 项通过，0 失败/取消/跳过，启动器退出 0、`remaining=[]`。
- `plugin/build/devtools-manual-connect-pack-01-check.json`：npm pack 18 个文件，app.js/index.html/style.css/dev.mjs/app-icon.png 与最终源码逐字节一致，JS 摘要与最终双浏览器一致，PNG 与软件原图一致；打包进程退出 0、`remaining=[]`，本轮未发布 npm 包。

教程开发流程和故障排查、本仓指南及工具 README 与两处 Markdown 索引已同步。`/tmp/folderspan-manual-connect-docs-typecheck-20261013.log`、`/tmp/folderspan-manual-connect-docs-build-20261013.log` 均退出 0；OpenSpec 严格校验通过。本轮没有修改宿主或引擎，没有重新运行 JVM/Gradle；Native 驱动已增加第 32 项表单断开后重连同一 VM 的验收并通过语法检查，不能把未执行的第 32 项记为通过。全平台实机仍按用户要求延期。

`plugin/build/devtools-manual-connect-actual-01/actual-browser-verification.json`：实际 39871 Chrome 140 只读验收通过。空 hash、空缓存的普通入口显示可操作表单且不发握手；填本机完整链接后建立服务连接并自动 claim，输入清空、地址 fragment 不暴露凭据。无效链接不发新握手或中断健康连接；手动断开服务后等待 1.4 秒无重连，留空显式恢复后六字段目标身份完全一致。640、641、800 px 的工具栏和表单控制都在视口内，文档宽度等于视口，Logo 显示 28 px、软件默认绿色正常、页面与 CSP 错误均为 0。仅发送 Elements 读取，未求值、写入、暂停或重启 VM；结束释放自己的实例控制、断开服务并关闭浏览器，启动器退出 0、remaining=[]。

实际安装备份并只同步 app.js/index.html/style.css 三个文件，其余 13 个生产源码与仓库相同，SDK、锁文件、项目身份和配对未改。当前服务已缓存 esbuild 脚本，单改文件不能更新运行 JS，因此精确重启原 npm 启动器 1179718/start10399199 的当前已核对进程树，旧 remaining=[]；新用户 npm 1816049/start11388588 继续监听 39871。`installed-verification.json` 与 `http-verification.json` 核对安装源码及四个 HTTP 资源，编译后 JS 的 SHA-256 为 `01effda963e042e49e7ae6437bdfb1ad5e0b4ae727f995fb8b70d142ff722c2a`，不同于原始 app.js 摘要，匹配当前源码的 esbuild 输出。新链接带 ui=20261013-manual-connect，地址及服务/浏览器日志均为权限 0600 本地文件；浏览器关闭，用户服务保留。

最终三仓差异格式及本轮未跟踪源/文档检查通过，`plugin/build/devtools-manual-connect-openspec-final.log` 严格校验通过。任务共 55 项，53 项完成；1.5/5.3 继续按用户要求保留为延期全平台实机验证，未把此次连接界面验证或旧 Native 31 项证明扩展为新一轮全平台验收。
