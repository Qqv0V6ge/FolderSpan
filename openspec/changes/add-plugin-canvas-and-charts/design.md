## Context

需求与交付范围见 [proposal.md](proposal.md)，公开行为分别由三份 [Canvas API](specs/plugin-canvas-compose-parity/spec.md)、[Canvas 执行](specs/plugin-canvas-execution/spec.md) 和 [图表](specs/plugin-charts/spec.md) 规范约束。

当前 SDK 的 `build()` 返回 Widget，`setState()` 合并后重建并提交整页树。`folderspan-runtime.js` 将普通函数属性登记成事件标识，宿主调用统一返回 Promise；这条链不能直接提供 Compose 同步查询或逐帧绘制。树上限为 2,000 节点、32 层和 512 KiB。QuickJS 堆为 32 MiB，切片预算为 250 ms，普通事件队列为 256，消息上限为 2 MiB。

原生 `QuickJsPluginEngine` 已可登记同步 host function；Web 使用同步 QuickJS WASM variant，但宿主与 Worker 之间的 `postMessage` 是异步的。现有绑定只有 `post` 和 `poll`，没有同步图形服务。共享应用已用 Compose Canvas 绘制图标，头像导出使用 ImageBitmap Canvas，`core` 已提供 PNG/JPEG/WebP 编码及明确的平台格式不可用错误；这些是集成点，不是完整 Canvas 实现。

实施发现 QuickJS Kotlin 1.0.15 的公开 evaluate 是 suspend，现有原生回调入口只处理 Promise 回调并丢弃 JS 返回值，无法直接执行 DrawScope 接收者 lambda。需要在拥有同一 QuickJS context 的原生库内添加同步 JS_Call 入口，保持异常传播、切片中断和所有原始 Promise 功能；Android 必须重建同库 JNI，不能将另一个 QuickJS 静态库连接到既有 context。Web 使用同 context 的 retained function 与同步 callFunction，回调中可重入图形操作，异常必须执行原生 finally 后回到原调用者。新增入口属于内部桥接，不改变公开 Compose 签名。

`plugin/` 为独立私有 Git 子模块。已有插件基础、Widget 和 Material 3 规范仍在活跃变更中，不能将本次新规范误写为不存在主规范的 MODIFIED 段，也不能关闭其他变更的未完成验收。

## Goals / Non-Goals

**Goals:**

- 用可重复生成的声明基线约束 API，确保相同方法及类型具有相同调用语义。
- 将同步查询与异步页面消息分开，让 Canvas 更新不依赖整页重建。
- 让所有目标平台调用相同版本的 Compose 图形语义，并以同平台原生程序检验结果。
- 将不可行或未验证的事项保留为阻断项，不能通过调整规范或伪造平台完成状态解决。

**Non-Goals:**

- 用 HTML Canvas2D、Flutter Canvas、WebGL 或浏览器 DOM 的接口替代已选定的 Compose API。
- 实现完整 Compose 编译器、全部 Composable 控件或将插件改为 Kotlin 动态模块；Canvas 的 Widget 承载适配与绘图 API 的一致性是分开的契约。
- 承诺 Kotlin 与 TypeScript 源文件可以逐字互换，或不同操作系统的字体栅格像素必然完全相同；比较的是可审查的语言表达映射及同平台同环境原生行为。
- 把任意原生对象或 GPU 句柄保存进 JSON 状态；不新增私有存储格式迁移、发布或远端写入。

## Decisions

### 1. 固定源码和编译产物，自动生成完整基线

以仓库当前 `composeMultiplatform = 1.12.1` 为基准，不以最新在线文档推定方法集合。已读取本地匹配源码包，SHA-256 如下；正式基线生成器还需解析编译产物中的公开可见性与实际平台依赖，不把源码文件列表当成完整 API 清单。

| Maven 源码坐标 | SHA-256 |
| --- | --- |
| `org.jetbrains.compose.foundation:foundation:1.12.1` | `bd7ac562e7284bcc15ff5c9e0bb9c7796217dceee4462638e15d00f1dcc7c73e` |
| `org.jetbrains.compose.ui:ui-graphics:1.12.1` | `e4105ba96ceeefaf9b6e9eb397a956b18d57f10b8d388b2e46b5b34cfacc494c` |
| `org.jetbrains.compose.ui:ui-text:1.12.1` | `89ba84c8e30dc38bb99a9225b7751c7a28c7b6c162d7cd0fdba4d0c06f45d4ac` |
| `org.jetbrains.compose.ui:ui-geometry:1.12.1` | `8d155f4336b651706aa2ff9fd67e59f4c2c833dd8a0deef5c033298bc01fc8c9` |
| `org.jetbrains.compose.ui:ui-unit:1.12.1` | `e58644366952f84b2496efbe0d164cfa18a9ab3baa66061054a98678b40b10b6` |

根声明是 foundation `Canvas` 入口、graphics `Canvas`、`DrawScope`、`DrawContext`、`DrawTransform`，以及以这些类型为接收者的公开扩展。从所有公开构造、成员、继承成员、参数、返回值、属性和泛型约束递归收集类型及其公开契约，包含文字测量/排版、路径运算/迭代/测量/命中、画刷/着色、颜色/单位、图层及共同声明中的原生载体；保留仍公开的弃用别名。

生成每项的稳定来源 id、完整签名、默认值表达、同步/suspend 标志、数值类别、nullability、可变性、来源摘要、TypeScript 对应项和测试证据。用编译器可见性过滤 internal/private 和编译器生成的非公开细节。覆盖报告由全集差集产生，不设置任意“覆盖百分比达到某值即可完成”的阈值。

同一生成输入产生三类不同交付物：npm 类型与 ABI 元数据、宿主运行时核心及按 Kotlin 包/能力划分的声明分片、应用开发者中心/文档使用的完整参考目录。运行模块不得依赖单体 `generated.ts` 的副作用注册，Graphics 或 Charts 子路径只加载真实依赖闭包；完整参考目录不进入 `.fsplugin` 或普通插件启动路径。

源码中的一个例子是 DrawScope 有 9 组直接绘图方法、19 个声明重载；这只用于交叉检查生成器，不能充当完整基线。`drawText`、`drawLayer` 等扩展、Canvas 低层操作及依赖类型都必须继续收集。

备选：按能力分类手写清单。该方式无法证明完整且容易漏掉重载、扩展和默认值，因此不采用。

官方语义参考：[绘图概览](https://developer.android.com/develop/ui/compose/graphics/draw/overview)、[DrawScope](https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/drawscope/DrawScope)、[Canvas](https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/Canvas)、[图层](https://developer.android.com/reference/kotlin/androidx/compose/ui/graphics/layer/GraphicsLayer)。版本与声明以固定产物为准。

### 2. 保留签名与返回方式，Widget 适配器单独命名

按原始 Kotlin 包区分 SDK 导出子路径，避免 foundation Canvas 入口与 graphics Canvas 工厂，以及现有 Material 3 的颜色角色类型发生名称碰撞。保留成员名及逐重载参数顺序；TypeScript overload 负责类型表达，运行时派发按原始类型分辨，不将全部参数改为重新设计的配置对象。语言映射说明接收者 lambda、扩展、运算符、命名参数调用和标准类型的表达方式，不能改变结果语义。

提供额外的 `CanvasWidget` 承载适配器，在现有 Widget 中创建受管理的 Canvas 声明上下文。foundation `Canvas` 调用在这个上下文中登记绘制入口，仍返回与原生 Unit 对应的 void；graphics `Canvas(ImageBitmap)` 仍返回低层 Canvas 对象。适配器自身返回 Widget，不能把它冒称为原生 Canvas 函数的相同返回值，也不能要求绘图方法统一 await。绘制回调在实际尺寸已确定后以同步 DrawScope 执行。

相同类型的修改、复制、引用身份、值比较和合法特殊数值在 SDK 中保留。资源对象是有实际宿主对象与操作的代理，不是无功能字符串。Float 等数值类别需要显式精度转换；合法的 `Unspecified` 值使用明确标记传输，不能依赖 JSON 将 NaN 转成 null。原生 `GraphicsLayer.toImageBitmap()` 是 suspend，映射为异步调用属于保留原有语义；同步 `TextMeasurer.measure()` 和 `Path.getBounds()` 则必须立即返回。

备选：Canvas 工厂返回 Widget 并将查询全部改为 Promise。它改变了已确认的返回类型和同步语义，因此不采用。

### 3. 同步图形服务与插件执行上下文共置

选择受管理的同步图形服务：插件执行域中保存图形 session、实际 Compose 资源和同步 host function。原生引擎绑定直接调用固定版本 Compose 图形/文字操作；Web 可见 Widget 页和后台插件统一使用专用 Worker，在 Worker 内执行 QuickJS-WASM、原 GraphicsHostBridge、同步查询和作者回调。JS/Wasm Main 共用独立链接的 JS 图形 Worker，其中 QuickJS 与 Skiko 各自使用 Wasm；Main 仅承载原生宿主 UI、远程位图及有界输入消息，并通过后续 ACK 获取消费结果；异步结果不用于回溯改变已经返回的 Main 输入事件。主题、字体和布局环境使用既有可验证载体传入 Worker，不传递 Main Kotlin 对象。两种平台执行域保持 32 MiB 堆/250 ms 切片约束；Android 的 JNI/ART 同步回调使用经实测的 512 KiB 栈预算，Desktop、iOS 与 Web Worker 保持 256 KiB。Web 不为同步查询往返另一个线程，不依靠 SharedArrayBuffer 阻塞主线程，也不以浏览器 Canvas2D 或 JS 自行近似文字/路径算法替代。

图形服务限定为 API 基线中的操作与其资源，不能提供任意 Kotlin 调用或逃逸文件/网络权限。实例内引擎和图形 session 串行执行；资源操作、查询与绘图保持同一顺序。平台要求特定线程的原生对象由该平台的执行/绘制适配器提供合法的拥有线程，不能通过跨线程直接触碰 UI 对象制造“同步成功”。

图形服务放入私有子模块中的独立 KMP 库 `plugin/graphics`（Gradle `:plugin:graphics`），仅依赖固定 Compose 图形、文字与必要字体/渲染后端，不依赖应用页面或 `:plugin` 业务运行时，避免循环依赖及把完整 UI 应用加载到 Worker。`:plugin` 接入该库与生成绑定，`:app:shared` 提供实际布局、上下文、显示及拥有线程适配；Web 构建生成只导出该图形服务的 Worker 可加载产物。模块遵守现有可选 plugin 子模块开关，缺少私有目录时不破坏普通应用构建。

架构按真实门槛逐项验收，实施先验证原生及 Web 的文字测量、路径查询、像素先写后读、图层录制与位图取得，特别核查 Worker 的字体、Skia、平台图层与线程约束。试验必须使用原生对照，验证失败时停止后续集成并修正执行/绘制适配器设计；完整 API 和平台要求保持不变。不能把失败改为“该平台不支持”后继续宣布完成。

实施期间用户明确要求完成全部可实施任务，只跳过当前环境确实不能执行的单项检查。因此，无 Mac、设备或浏览器受环境限制的实际运行检查保留为未执行，正式集成继续推进；代码或语义失败仍须修复，不能以跳过检查消除完整 API 与平台要求。

2026-10-08 用户确认在开发阶段直接采用 Worker-only，并扩大 `host-versioned-plugin-sdk-runtime` 范围迁移 Web 可见图形页面。此前 same-Main-owner 的 Parent ComposeScene 消费/放行、父滚动、键盘与 Final-pass 对照仅为旧实现证据，不能作为新 Worker 输入验收结论。新路径按有界异步输入及精确 ACK 验证；首绘制失败不得接受透明旧内容，尚失败的检查保持待修。原 VM 中断属于协作检查，原 C 内部分配/GC 已有超出单切片观测时间的负向；不能宣称硬实时停止，由 Main 看门狗终止卡住的 Worker。同步图形查询仍在 Worker 内执行，不用异步 host call、旧缓存或 WebView 替代。

### 4. 静态 UI 注册与画布内容分开传输

Widget 树只登记 Canvas 的稳定身份、布局、声明回调、无障碍信息和注册关系，仍受原有树限额。新增内部画布更新/资源通道，按 `(环境, pluginId/projectId, 入口, 栈项, wireKey, generation)` 定位 session，并为更新、资源修改和可见内容记录单调序号。

```text
Widget 构建 ── Canvas 声明/布局 ── 宿主页面
                                     │ 尺寸、输入、帧节奏
                                     ▼
QuickJS 执行域 ── 同步绑定 ── Compose 图形 session
                                     │ 完整有效绘制结果
                                     ▼
                              页面合成与显示
```

绘制会在 session 的工作目标中顺序执行；同步查询读取本次调用已修改的对象或目标表面。只有成功完成、预算内且代次有效的绘制事务能发布新可见内容。显示可采用同后端录制内容或完成的表面，但不能延迟执行到使同步读取观察旧画面，也不能在序列化时提前冻结可变资源而改变基线行为。结果通道使用有界批次与资源引用，尺寸/字节均校验，不把大图编码塞入每帧 UI 树。

普通局部失效和动画更新只更新目标 Canvas；既有 `setState()` 仍可改变 Widget 布局或业务状态，不给作者增加手写页面 JSON 的开发模式。

### 5. 资源所有权与同步读取顺序明确

维护宿主图形资源表，代理身份包含所属执行域、代次、资源类型和不可复用序号。路径与其派生查询结构、文字布局、Shader、ImageBitmap、Canvas 和 GraphicsLayer 使用基线对应的实际对象；执行复制、共享、修改和释放时按原生语义操作。宿主自身缓存随修改失效，查询保持原 API 的有效性契约；例如原 PathMeasure 绑定的 Path 修改后，作者须按原要求再次调用 setPath，不能把原未定义状态改造成隐式自动更新。绘制工作目标、图层输出和像素读取建立先写后读的完成顺序。

普通绘图对象使用页面代次的单一资源域，可在 `onDraw` 外构造，并由同页面多个 Canvas 显式共享。域身份仍包含环境、owner、入口、页面、canvas 和代次；这里的 canvas 是宿主生成的资源域 opaque id，各 Widget 的表面、帧和输入继续使用各自画布身份。所有共享对象使用同一原生资源表、类型证明、函数签名登记、回调引用计数和同步错误帧栈，不复制对象或根据外来引用自动切换域。常量缓存和 SDK 代理按完整域及安装代次隔离；同步嵌套调用在 finally 恢复原域。

移除一个 Canvas 只停止该画布并释放其原生表面别名，不释放其他画布仍使用的页面共享路径或回调。页面代次结束时资源域统一关闭。画布注册身份不可在同代次复用，避免旧帧或输入序号命中新画布；宿主需要为移除后重新登记的实例分配新的 opaque 身份。native close 失败的对象保持预算及依赖所有权，显式重试成功后才退款。原生 suspend 方法在挂起前预留预算并固定其输入对象，原协程返回或取消后在拥有上下文登记/清理；关闭使句柄立即失效，但不能提前释放仍被挂起方法使用的存储。作者 suspend 回调的执行域跨 await 恢复仍需真实运行验证，不能依靠长期占用全局 JS 域或同步等待实现。

包内图片/字体在包校验后读取，用户选定文件或网络字节仍通过现有权限接口取得，再交给图形服务解码。Canvas 资源构造不额外授予来源访问。复用 `core` 编码接口；PNG/JPEG/WebP 导出是额外的配套 API，遵守原有格式可用性与文件写入权限，不伪造原生 API 新签名。

JS 堆限制之外，宿主表面/GPU/字体与资源分配还需独立记账。预算覆盖实际字节、资源数量、离屏分配、路径复杂度和排队结果；在真实纹理与内存能力内确定各平台限额并固定测试。预算耗尽是沙箱边界诊断，不能以忽略操作或降低数值精度隐藏错误。

对原库私有 Native 拥有者，使用同原模块的静态 typed 生命周期入口，保留原 public 对象、方法、默认值、返回身份和错误。仅增加入口能访问的字段保持既有方法 Code 字节不变；原 ParagraphBuilder 的局部 ParagraphStyle/Skia Builder 无法在返回后取得时，允许精确白名单的构造登记与结果转移 hook，并保留原构造和原 callee，不复制方法 body 或使用反射。构造前由当前拥有域预留临时对象成本；转移成功仅清本次临时拥有者，失败保原 primary exception，清理失败进入仍计费的 quarantine。共享字体对象保持 borrowed，纯 Kotlin 值不虚加 Native disposer。新增库产物分别保存原摘要、源码、白名单 Code 差异与所有其他 Code 不变证明，不能沿用较早的全方法 Code0diff 报告；实际对象别名、缓存依赖、成功/失败/重入与末次物理释放另验后才接受该范围。

### 6. 完整输入轨迹与显示帧背压分别处理

Canvas 输入使用稳定身份、构建代次、序号和单调时间，暴露坐标系、指针/button/modifier/phase 等字段；对于压力等平台数据明确是否存在。原始坐标按 Compose 实际像素范围提供，额外视口坐标和逆变换明确分开，避免重叠变换两次。

批量投递连续移动可降低跨域开销，但完整手写轨迹与按下/抬起/取消事件不能被“只保留最新帧”策略丢弃。键盘仅投递到获得焦点的 Canvas，焦点变化释放按键；手势与页面滚动通过消费规则传播。资源/逻辑操作有序，只有过时显示请求可以合并。

额外的帧订阅提供单调 timestamp 与 delta，复用 Compose 显示帧节奏而不是普通 10 ms 定时器循环。每个画布最多一个未执行显示请求及一个正在执行的绘制，执行慢时合并下一次显示通知并记录诊断；逻辑输入另有有界队列和完整采样批次。恢复可见时重置上一帧时间，第一帧 delta 为零，后续报告实际间隔；不将隐藏时长作为一次游戏逻辑步长。没有可见/活动 Canvas 时停止帧订阅。

### 7. 图表使用共享布局算法和同一图形服务

提供十个类型化 Widget 工厂：`LineChart`、`AreaChart`、`BarChart`、`PieChart`、`DonutChart`、`ScatterChart`、`RadarChart`、`HeatmapChart`、`CandlestickChart` 和 `GraphChart`。它们是新增图表 API，不声称属于 Compose 自带 API；Canvas 一致性基线不因图表扩展改变。

采用数据驱动的共享布局/尺度计算及 Compose 绘制，不引入 ECharts 的浏览器运行时或另一个 Canvas 渲染语义。将数据校验、尺度/刻度、布局和命中几何放在可独立验证的共享逻辑中，复用同一图形服务的文字测量和路径操作；按实际 Canvas 尺寸重新布局。命中与可见图形使用同一布局结果和版本。

数据结构使用稳定 chart/series/item id。笛卡尔数据、扇区值、雷达维度、热力格子、OHLC、图节点/边各有显式结构；null 缺失与零值分开。数据更新不修改调用者数组。范围自动计算与手工配置分开，图例变化对自动范围按规范重算。格式化函数在插件执行域同步执行，布局需要的刻度值先由同步布局操作产生，再通过作者 formatter 生成文字并使用同一版本的测量/布局，不能将作者函数序列化成宿主原生 lambda。

关系图固定布局使用用户坐标；自动布局采用有界、确定性的力导向迭代并可按帧推进，图形与节点交互按稳定身份更新。大数据绘制使用显式的保留窗口和可选显示采样；原始数据保持可导出，命中身份不使用采样后临时数组位置。图表视口、系列显隐、选择和跟随最新数据配置分别存储。

备选：插件作者全部用 Canvas 手写图表，或每个图表单独接入外部渲染器。前者没有交付图表组件，后者引入多套度量与命中规则，因此不采用。

### 8. 主题与无障碍属于图表和交互 Canvas 的公开能力

Canvas 保留原生绘图色彩语义，主题角色到 Color 的转换通过额外的 SDK 适配工具完成，不能把 graphics Color 改成 Material 3 角色字符串。图表默认使用宿主颜色与字体，但每次绘图保持相同测量/颜色上下文。

图表为标题、摘要、图例和选择维护可访问语义，提供数据表查看入口；系列可使用形状/线型区别，键盘与触摸均可选择。提示复用插件页面内浮层和焦点/返回规则，不弹出越界窗口。Canvas 的作者定义交互区域需要可访问标签及焦点入口，不能因画成像素就隐藏操作语义。

### 9. 普通重建保留 session，重载按数据重建资源

普通重建中身份未变化的 Canvas 保留 session 与有效内容。导航覆盖的页面保留业务状态和资源描述，但暂停帧/输入；返回时重新确认尺寸和上下文。开发重载通过既有完整快照保存 JSON 业务状态、视口、选中 id 和资源来源描述，重建新代次实际对象；不添加任意 JS/native 对象序列化。

重载事务先建立新 session 并完成首个有效绘制，成功才切换可见结果并释放旧代次；失败保留旧实例。热重启清空临时状态，关闭/停止/崩溃取消帧、输入和资源任务。画布专用序号和 generation 检查遵守既有页面栈与事件身份规则，不复用旧回调编号调用新函数。

### 10. 以全集和原生对照完成验收

API 对照由固定基线生成签名测试、映射检查和待验收列表，行为验证覆盖每项公开契约，并对状态组合和边界输入增加有意义的场景。共用场景分别通过 SDK 调用与该平台原生 Compose 调用，比较返回值、对象语义、操作顺序、错误和像素。

确定性结果精确比较；像素使用相同字体与渲染配置，先运行原生自对照测量波动再决定容差。跨平台无需拿 Android 像素当 iOS 真值，但每个平台都必须通过本平台原生对照。Canvas 的动画/手写/查询及十种图表都需运行交互场景，不能由静态示例截图代替。

先通过 Android、Desktop、iOS、Web JS/Wasm 同步服务及关键原生对照门槛，再集成完整 API、帧通道和图表。这个先后关系是风险验证顺序，不是删减范围的首版。任何未映射 API、缺测试、失败或未执行平台都保留未完成。

实施期间用户明确没有 Mac，并要求先跳过 iOS 实际运行继续实施。因此允许继续其他平台和共享代码工作，iOS 实际运行仍是最终验收的未完成项；这个推进授权不把 iOS 或其 API/行为证据视为通过。

### 11. 版本、文档和交付按发布单元处理

2026-10-04 的只读核对结果如下。FileManager 和 plugin 均非浅克隆；宿主本地 tag 只有 `v1.0.0`，其对应提交为 `b8a624c65b43929f464e55404cc815932739e6a0`。宿主 `folderspan` 远端也只有该 tag，`origin` tag 列表为空；`v1.0.0` 不包含 plugin 或插件 UI 集成，且没有 `.gitmodules`。发布工作流以 `v*` 触发。plugin 本地和 origin tag 列表均为空。

| 发布单元 | 发布证据 | 兼容/迁移 | 版本决定 |
| --- | --- | --- | --- |
| 插件 SDK / 工具 / Canvas 新契约 | 独立 plugin 完整历史，本地及 origin 无 tag；当前两个 npm 包均为 0.1.0 | 不添加未发布接口兼容或旧资源迁移 | 保持 0.1.0；不因新增功能自动提升 |
| 插件 API / 包 / 私有存储 | 宿主已发布 tag 不含插件契约，plugin 无 tag；当前各为 1 | 新 Canvas 资源为内存态，既有包/存储不变，无迁移 | 保持 API 1 和既有包/存储版本 |
| 宿主应用 | `v1.0.0` 是应用发布 tag，但不含本次插件契约；打包版本由 releaseVersion 提供 | 不由应用 tag 推定插件有旧兼容义务 | 新应用内容正式发布时评估 releaseVersion 是否已进入下一未发布版本；本提案不指定新号或自动修改默认值 |

落地时先重新核对 tag；若发布状态变化，只重新评估受影响发布单元，不联动提升协议号。宿主与 plugin 分别提交实现，提案不会提交、推送或发布。

2026-10-06 已再次只读核对：两仓库仍非浅克隆，宿主本地仍仅上述 `v1.0.0`，其实际 tree 不含插件模块/集成与 `.gitmodules`；plugin 本地 tag 仍为空。当前 SDK/工具均为 `0.1.0`，API/manifest 保持 `1`，Android/Desktop 的 `releaseVersion` 默认仍为 `1.0.0`，发布工作流由 tag/显式输入提供版本。此次宿主 `folderspan` 的远端查询因 socket EPERM 失败，两个 `origin` 查询因系统 SSH 配置权限失败；当前远端发布历史完整性标记未知，不以 10-04 结果替代重新核对。依据本任务已授权的开发版本边界，保持 `0.1.0` 和 API/包/存储版本，不添加推测的旧接口兼容或内存资源迁移；宿主正式发布时必须另行选择新的应用版本，此实现不执行发布或改默认号。只读命令与源码摘要在 `plugin/graphics/build/release-status-local-and-remote-v2/verification.json`。

实现阶段按 `.codex/skills/folderspan-plugin-docs-sync/config.json` 解析教程位置，并使用 `folderspan-plugin-docs-sync` 同步当前公开能力。当前配置是 `/home/webb/WebstormProjects/file-manager-docs/docs/tutorial-plugin`；落地时重新读取配置，不硬编码该机器路径。新增 Canvas 全量参考/映射、图表使用和平台对照说明，更新 widgets、components/index、development、troubleshooting 等受影响页面、教程示例与导航。完整声明目录由宿主开发者中心和文档资源按需提供；唯一 sdk-showcase 只保留绘图、全部图表、帧/输入/资源/重载等可运行示例和选择性代码片段，不携带完整 API 索引或 SDK 源码。实现验证包括文档站 typecheck/build 及实际存在的插件项目/预览脚本。

## Risks / Trade-offs

- [Web Worker 加载同版本图形/文字后端或平台图层存在执行约束] → 将原生同步对照作为最前面的阻断门槛，使用共置的共享后端验证；失败修正拥有线程与表面适配，不改为 Promise 或减平台。
- [API 的传递类型集合比几何方法大得多] → 从编译产物闭包生成全集并与 TypeScript 导出双向核对，保留弃用别名和同步标记；不靠手写列表宣布完整。
- [语言映射改变 Float 精度、特殊值、重载或对象语义] → 逐类建立固定映射与原生对照，非公开句柄协议使用类型标记与资源身份而非通用 JSON 数值猜测。
- [原生资源内存不计入 QuickJS 堆] → 宿主单独记账，固定预算和分配失败验证；关闭、失败事务和重载均检查释放。
- [高频绘图影响输入与宿主响应] → 画布更新脱离整页树；显示请求合并而轨迹不丢，绘制事务受执行预算约束，并保留上一有效结果。
- [图表种类多且布局/命中/导出容易不一致] → 同一版本布局结果驱动绘制、事件和导出，分别验证十种类型及边界数据，不用通用截图代替类型验收。
- [开发恢复误保留原生句柄或旧回调] → 仅恢复业务数据和可重建描述，完整代次与身份检查；切换失败不释放上一有效实例。
- [当前 Linux 环境不能完成所有实际平台验收] → 本地先跑可用检查，Android/iOS/Desktop 各受支持发布目标与 Web JS/Wasm 的未执行项保持任务未完成，使用相应机器/CI 完成证据。

## Migration Plan

1. 生成固定 API 基线并完成语言映射；执行同步服务和同平台原生对照门槛，失败不进入宣布能力可用的阶段。
2. 在 plugin 子模块实现同步服务、资源与帧通道及完整类型，宿主接入 Widget 承载与绘制/交互；现有 API 1 页面继续按原契约工作。
3. 完成十种图表、唯一演示项目、逐项 API 与各平台验收，并同步 SDK/教程/验证证据与文档索引。
4. 新 Canvas 资源没有持久化升级迁移；发生运行或重载错误时保留上一有效画面，退出释放资源。需要回滚实现时恢复宿主和 plugin 对应提交，含新能力的插件在旧宿主上明确报未知能力，不伪造旧宿主完整支持。

## Open Questions

- 各平台图形预算的具体数值与基准测试设备在同步服务验证后依据实际内存/纹理能力确定；这不改变 API 集合、同步语义、平台范围或上述架构。
- 发布工程中的完整平台证据由对应平台机器或 CI 采集；当前提案不把没有运行的平台结果推定为通过。

同步结果通路可携带内部 `callbackUsage` 位图，按本次调用中不重复的 callback id 顺序报告 dispatch 与 native finally 完成后的真实 owner 状态；SDK 只删除 native 确认已无 owner 的登记。位图不回显 id，输出字节耗尽时仍保留在固定失败结果中，避免 callback registry 已满时再创建无界清理队列。已有 native owner 或其他在途调用持有的函数不能随失败回滚。进入原生调用之前的本地参数编码/子类准备错误只回滚本次新登记，保持旧 owner 不受影响。

原生异步 JSON 服务保持宿主的原 EvaluationSession，给每个在途调用创建受限 child Job。每次 coroutine resume 的 owning Runnable 安装该调用的 native callback scope 和错误帧，并在 finally 恢复；挂起期间不长期占用全局 scope。原取消/关闭先运行 native finally，再清理临时 lease 与调用帧。此机制只解决 native coroutine 所有权；JS 原生 await 的 reaction/async-state/job 仍需由同 QuickJS runtime 传播受信执行域，不能以覆写 Promise.then 或特定 esbuild 降级代替任意合法 await。
