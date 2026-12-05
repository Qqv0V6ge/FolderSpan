# 原完整 Compose 映射范围的任务历史

2026-10-11 用户明确选择方案 A：稳定的插件 Canvas/图表 API，并要求保留丰富的绘图能力及后续扩展空间。本文件冻结调整前的 85 项任务及其原状态（62 项勾选、23 项未完成），仅用于追溯，不再作为当前实施清单。原失败、未执行平台与未闭环实验没有因范围调整变成通过；新范围见 [tasks.md](tasks.md)，设计与未验边界见 [相关设计与约束](design.md)。下文的任务编号及“完整 API”表述属于当时范围。

| 原任务范围 | 调整后的处置 |
| --- | --- |
| 1.2/1.4/4.15 等完整声明闭包与库存 | 保留当时来源和检查记录，转为后端参考；新验收使用明确公开合同，不再递归扩大全集 |
| 1.3/4.11/4.12/4.14 等通用泛型、Any/Array/Function1 和原类型全集 | 未完成部分移出当前核心映射门槛；有限回调/DTO/数值语义重新定义并验收，原草稿须隔离，不能标为已通过 |
| 3.3/3.5/6.6 等同步、拥有域、预算与失败清理 | 核心义务保留，已有修复只复用真实来源；新公开入口、借出字体和关闭失败仍需实际回归 |
| 2.4/2.5/2.6、10.6/10.7/10.8、12.3 等平台或全量检查 | 按新有限合同重验；历史未执行、失败和部分通过原样保留，不能补写平台通过 |
| 7/8 的十图内核与既有示例 | 按原明确范围复用；按图元自绘保留，新稳定入口/公开回调/示例迁移、冷启动和平台合同另验 |
| 完整原生字体体系与高级 GPU 暴露 | 未完成部分移出核心；默认宿主字体、有限排版和资源安全保留；授权字体资产与高级效果另定可选模块 |

---

以下为完整范围的实施任务。阶段顺序用于验证技术风险，不是删减功能的首版；未验证的能力不能宣称可用，不得修改已确认的一致性要求绕过失败。2026-10-10 用户撤销跳过 iOS 的约定，确认 macOS 和 Windows 均可通过 SSH 控制；继续执行 iOS 与 macOS/Windows Desktop 检查，未通过完整验收的任务仍保持未完成。真实检查与环境限制记录在 [相关设计与约束](design.md)。

用户进一步明确：完成全部可实施任务，只有确认当前环境不能完成的单项才跳过。平台执行缺口不阻止 SDK、引擎、页面、输入、示例和文档继续实现；跳过检查不等于该平台通过，也不免除完整 API 的实现与修复。2026-10-10 最新执行限制为“现在你只能测试本地”：后续只执行本地检查，不再连接远端；macOS、Windows、iOS 的完整目标继续保留为待验收。 随后用户明确指定 Android ADB 设备，本轮增加该真机检查：最新同步原生探针 2 项及真实 SDK 页面 1 项通过；完整 Android/iOS 与其他平台验收继续保留。

## 1. 固定完整 API 基线与语言映射

2026-10-10 本轮继续实现：指定 Android 改为有线 `1a094bab`（Redmi K30 Pro、Android 12/API 31），仅使用本地与此设备。当前缺项仍包含可本地实施的泛型返回映射、一般资源拥有域与 Worker 文字拥有者接线，不能将余项全部归因于 macOS/Windows/iOS 环境。完整任务仍以实际范围验收；本轮原生对照、构建失败及修复记录汇入 verification.md。 2026-10-11 有线 Android 的四项原生与两项 SDK 已实际通过；最新 SDK 271 项通过，原始数组的共用终端/只读声明/64 位及 Float NaN 转换修复已实施，真实 JNI 复验进行中。Any 固定返回已冻结源码与原生对照，Array/Function1、一般资源源证明及 Worker 完整接线仍在实施，不据局部通过勾选完整范围。

2026-10-06 原源码复核发现任务4.7明确要求的PathMeasure未被旧3117根闭包纳入；已补原factory/interface/五成员7项（旧声明删除0），42任务命名类型根/源码/元数据/继承差集0。正式3124成对publication、匹配全SDK28文件/176内层断言/3124类型与descriptor及852组件/1584终端全部0；Native3344源编译与原物理owner两项及真实SDK41/production97通过，1.2/4.15据此恢复完成。旧3117报告保冻结范围，4.7其余PathHitTester/完整API行为及平台验收继续。

2026-10-05 原默认值对照与PSI/编译元数据闭包继续发现并补齐标准Companion、原默认常量及同源public scalar property。当前正式基线为3117项，相对已冻结3100增加17、删除0；正式3221源与candidate差异0、3319源Host K2通过，匹配的完整SDK26测试文件/build/consumer/3117types/descriptor/layout检查全部0且来源未变。1.2/4.15据此恢复完成；1.3及原生行为/完整平台继续验收。旧3100及更早证据保留其实际范围。

- [x] 1.1 核对 Compose 1.12.1 各平台实际解析坐标，保存源码/编译产物摘要、公开 API 提取工具与可重复命令。（2026-10-10 Mac 独立源码实跑 verifyCanvasPlatformArtifacts，Android/JVM/iOS arm64/iOS simulator arm64/JS/Wasm 六类实际编译依赖图及 38 份锁定来源摘要核对通过；原始发布产物按各平台属性重新选择，未套用 compiler/runtime carrier。可重复 init script 与既有共同 API 提取器保留，报告为 plugin/build/canvas-apply-20261010/mac-platform-artifacts.json。此项只完成坐标、来源和产物核对，不代替逐声明 actual 与行为验收。）
- [x] 1.2 从 foundation Canvas、graphics Canvas、DrawScope/DrawContext/DrawTransform 和公开扩展生成全部声明及传递类型闭包，保留重载、公开继承成员和弃用别名。（当前3124项含原PathMeasure明确根，42任务类型根、公开实现子类/单例容器/同源公共工厂/常量/扩展/原默认表达式依赖与标准Float/Int Companion全纳；旧3117删除0、新增7、未解析source/type/inherited0、库存34正反0。正式成对publication4b3f35...与完整SDK同digest034bd...、852组件和1584终端一致，Native3344源编译0及原owner/SDK41实际0；逐项行为和平台仍第10节，不以共同闭包技术完整替代行为验收。）
- [ ] 1.3 建立 Kotlin 到 TypeScript 的逐项签名、参数顺序、默认值、数值、nullability、对象语义和同步/suspend 映射，明确两个 Canvas 入口的返回值与独立 Widget 适配。
- [x] 1.4 增加全集差集及重复映射检查，验证删除一个声明、重载或依赖成员会失败，生成未实现/未验证条目报告。

## 2. 同步图形服务的阻断验证

- [x] 2.1 创建无应用页面/业务运行时依赖的 `:plugin:graphics` KMP 库、固定图形/文字后端与可选子模块构建接入，验证无 plugin 目录的宿主构建配置仍成立。
- [x] 2.2 建立同平台原生 Compose 对照夹具，覆盖同步文字测量、修改路径后查询、像素先写后读、图层录制及原生 suspend 位图取得。
- [x] 2.3 在 Desktop QuickJS 中验证同步 host function、合法资源拥有线程、最新返回值和同步异常，并检查无需 await。
- [ ] 2.4 在 Android 和 iOS 分别验证相同同步夹具及平台字体/图层/离屏对象的线程与渲染约束，保存真实运行证据。（2026-10-10 指定 Redmi K30 Pro/Android12 最新原生同步探针 2/2、真实签名 SDK Canvas/LineChart 页面及关闭释放 1/1 通过；用户设置无限制后仍冻结的失败运行保留，测试 APK 增加前台入口后直接重测通过。完整相同 SDK 夹具、字体/图层/离屏及 iOS 仍待验收。）
- [ ] 2.5 生成 Worker 可加载的共享图形产物，在 Web JS 与 Web Wasm 分别验证 Worker 内同步查询、字体和同后端原生对照，不依赖主线程同步等待或 Canvas2D 近似替代。（2026-10-10 最新 JS/Wasm 独立 native 产物实际 strict link/打包及真实 Chromium Worker 基础运行检查均通过；两后端各保留 15 项断言类别，创建 1000 ms/执行 250 ms/32 MiB，原生像素、字体环境、即时 Path、输入 ACK/图表数据行及关闭有证。完整同字体 native 自对照和原 API/字体/图层范围仍待验收，不凭此勾选。）
- [ ] 2.6 核对五类目标的门槛报告及未通过项；全部通过后固定执行/表面适配器和图形预算，失败时修正设计并继续保留完整 API/平台要求。

## 3. 图形 session、资源与内部协议

- [ ] 3.1 实现原生和 Web 引擎的同步图形绑定，保持实例内资源修改、绘制和查询的执行顺序及错误语义。
- [x] 3.2 实现环境、插件/开发项目、页面栈项、画布、代次及不可复用资源序号的身份管理和类型检查。（完整域/session实例nonce与单调资源序号、原Native typed proof、pageInstance/route/graphics owner、输入显示票及代次守卫已实际接入；当前共享126项覆盖foreign session/env/project/page/canvas/generation、伪造类型/依赖/序号不复用与失效，正式Engine的双页/双Canvas/原C任务归属/输入和相干Main-Worker72项实际守卫另通过。3.2按身份管理和类型边界实现完成；新增PathMeasure具体类型映射、一般Native拥有域/缓存/预算和各平台全API行为分别仍1/3.3/3.5/4/10节，不把此勾选当全部类型全部行为验收。）
- [ ] 3.3 实现资源代理的对象身份、修改、共享、复制、依赖缓存失效和释放，验证同步查询不返回旧缓存。（2026-10-10 单一实际类型的纯声明合并缓存已复用，四项 SDK 回归确认最新值/接收者、后到类型证明、延迟父类注册及不相关接口歧义保持；未缓存查询返回值。完整资源语义和各目标仍待验收。）（2026-10-10 本轮修复 SolidColor.applyTo 清空原 Paint.shader 后仍保留旧依赖；实际 native 别名/最后关闭、滤镜与 PathEffect 保持回归通过。退役版本仅在原资源退休时触发 Brush 父节点元数据退款；完整资源与平台语义仍未齐备。）
- [x] 3.4 实现独立注册/更新/资源结果通道、单调序号及完整可见帧提交，拒绝旧代次、乱序和不完整内容。（原生 staged/atomic publication、保持已发布位图的失败/旧结果与 session 序号对照已实现；真实 Main + 独立 Worker 的 JS/Wasm 各 12 项覆盖旧代次/重放序号、乱序块/不完整内容、2 个未 ACK 快照、取消与晚到精确 ACK、不复活及旧 UI 位图租约/存储归零。其余平台完整一致性仍在第 10 节。）
- [ ] 3.5 实现宿主图形字节/表面/路径复杂度/排队资源预算与失败释放，覆盖耗尽、取消和插件停止时的记账。（2026-10-10 修复 TextLayoutInput 构造/复制保存引用时重复收费；仍保留原 4096 字节 header、资源计数与依赖租约，64 MiB 预算不变。JVM 文字样式缓存拒绝采用应用/其他所有者的原缓存值，改为原算法构造独立收费临时值；源所有者守卫和债务账未削弱。完整成本/生命周期范围继续未完成。）（2026-10-10 32 项元数据资源预算下原 Brush 已回收但父节点记录持续收费的真实反例已修；相同预算 64 轮创建/回收后全部退款通过，原 64 MiB/250 ms/32 MiB 限额未改。全范围成本与失败生命周期仍未完成。）（2026-10-10 本轮修复共享复合 Brush 分配预检的指数遍历及直接 createShader 漏检，按原 nestedCalls 限额提前拒绝，恰好 63 项分配计划保持；两项新 native 回归、四项 Brush 回归及三项 SDK/JNI 对照通过。原库仅既有 14 项精确 hook 有 Code 差异；Gradle carrier 改为声明产物 provider，清空本次生成目录后单次构建/运行通过。完整资源成本、成员和平台仍未齐备，证据见 verification.md 的复合 Brush 预检记录。）
- [x] 3.6 接入包资源、授权字节解码、像素读取与 core 图片编码，验证读取顺序、实际格式、透明度和既有文件/网络访问权限。（当前正式3117/nested SDK与最新Native的73/74实际原包PNG/JPEG/WebP解码、透明度/立即readPixels、40001字节分块/边界/同步修改/原GC通过；76实际当前HostApi/FileApi/EndpointApi/NetworkApi与平台actual及包资源三项确认撤销的文件读写/网络授权不进入I/O、包路径/范围限制保持。原core十图三格式30组逐字节对照与已发布帧/调用者位图快照编码、清理及有界结果通道已有真实证据。imageBytes只导入已取得的Uint8Array，不打开路径/URL；不新增权限。各设备/Browser及完整API所有平台仍第10节验收。）

## 4. 完整 Compose API 与依赖类型

- [ ] 4.1 实现几何、矩阵、颜色、Density、单位和标准类型映射，验证 Float 精度、合法特殊值、可空性、复制与值比较。
- [x] 4.2 实现 DrawScope 的全部绘图重载和默认参数，对照 color/Brush、图片源/目标范围及参数顺序。（原基线逐项核对DrawScope的19绘图重载+record、CanvasDrawScope的19自身绘图重载+draw，共40行实现清单无遗漏；原默认896/HIDDEN43及production108/110/115恢复对照保留，118以固定具体receiver调用18普通自身重载并完整64像素一致，120/122验证record默认/显式尺寸与恢复。自身HIDDEN旧九参drawImage精确022由原闭ASM invokevirtual CanvasDrawScope.drawImage-9jGpkUE和当前SDK→JNI四case独立验证全0，含High预热、None/Stroke、NaN/ColorFilter及72像素，不借接口旧43、普通选择器仍保持hidden。方法实现完成不等于所有参数/平台验收；ContentDrawScope.drawContent依赖、私有cachedPaint拥有域和完整设备/Browser分别继续4.14/3/10节。）
- [x] 4.3 实现 DrawContext、DrawTransform 及全部变换、裁剪、inset、作用域扩展，验证异常退出与嵌套恢复。（DrawContext全部六属性直接get/五setter含另一Canvas、DrawTransform全部九成员、全部scope/transform inset、裁剪与变换扩展/两顶层draw原中间default和null已实现；production108/110/115原250ms逐事件、全部Float rawbits/64像素及异常原对象===和嵌套恢复通过。原111冷重复读取超时、112/113 returned-enum与常量facade身份反例保留；SDK同域enum canonical getter修后115复用113原jar/oracle/预算，16组及五上下文谓词全0。默认裁剪/旋转等原896与HIDDEN43对应上下文另保；方法实现勾选不覆盖record、私有cachedPaint拥有域/精确heap或各设备/Browser验收，继续3/4其它/10节。）
- [x] 4.4 实现 graphics Canvas 工厂、全部公开操作和低层绘制重载，覆盖 save/restore/saveLayer、点集、顶点和原生平台行为。（完整共同根只有原Canvas(ImageBitmap)工厂，93原即时同步与异常恢复/修改后像素已验；原Canvas全部31方法在production107的29连续原250ms事件中真实调用，全部64像素与同Skia原Kotlin逐组一致：三裁剪/全部变换、两arc/radAlias/两oval/两rect、circle/image/imageRect/line/path/points/rawPoints/roundRect/vertices、Z/save/restore/saveLayer与原scope extensions。freeze完整3124SDK/最新fcdc Native/新UiText5088704+af946，K2与一项执行0。原生平台代理与共同入口全部已实现，Android/其余目标源另编译/原Web后端通过范围保留；此方法勾选不覆盖一般Canvas privateowner/所有平台设备行为，继续3.3/3.5/10节。）
- [x] 4.5 实现 Path 构造、绝对/相对线与曲线、圆弧、填充、子路径、变换、复制和仍公开的别名。（production132全部13原对照组通过，覆盖所有绝对/相对linear/quadratic两别名/cubic、arc/rad、oval/rect/roundRect方向、addPath/Matrix/translate/fill、copy/source独立修改、reverse默认/显式目标、SVG及divide默认/显式追加。原HIDDEN旧单参数三shape六case另精确原ABI+SDK通过。原namespace成本分派与SVG增长修复保留反例/未删输入；此方法实现勾选不覆盖一般Path精确heap/全部参数与各平台验收，继续3/10节。）
- [x] 4.6 实现路径运算、边界与迭代 API，验证复杂曲线和组合结果的同步返回与修改连续性。（同production132原同步13组覆盖全部五PathOperation、minus/and/or/xor/plus、未改输入的bounds/SVG、复杂曲线/默认与AsConic迭代、next两重载/offset/size、PathSegment type/weight/points、reset/rewind与Bezier方向。SVG成本由admitted fragment上界误放大修为预付原查询scratch/实际verb count≤bound/原输出预算及两次revision核，宿主额度和原算法未改，完整3378源/94检查0。原Conic computeDirection非终止在原库独立超时复现，宿主保守预算预检拒绝进入无界原调用；不造方向结果，此边界及一般拥有域/完整类型值与各平台仍单列。）
- [x] 4.7 实现 PathMeasure、PathHitTester 及闭包中的相关公开类型，验证长度、切线、分段与填充规则命中。（新PathMeasure完整原factory/interface/五成员、typed物理owner/canonical依赖/默认分段修改与成本已纳formal3124；原41完整SDK/JNI和原production97 Float rawbits/nullable/forceClosed/sync通过。原PathHitTester完整四ID由原K2与真实SDK/JNI84cases覆盖factory/defaulttolerance、40contains边界点、23update含显式路径修改后重设、empty/Winding/EvenOdd/Cubic/Conic及0.1/0.5/1容差、原empty特殊值，exactcallee/Absent/result都0；没有依赖未定义旧缓存行为。PathMeasure原super物理状态/close/退款另actual0；PathHitTester一般内部缓存字节预算与所有类型/设备/Browser全量行为仍3.3/3.5/10节，不以该方法实现勾选冒精确全heap或跨平台验收。）
- [ ] 4.8 实现 Brush、Shader 及渐变、图片、组合、变换等全部公开成员，验证可变资源和不同尺寸下结果。（2026-10-10 既有 Brush122 与 Paint/Shader55 生产对照已移入常规 JVM fixture/test，原像素与对象语义全部通过；此项全部成员、实际资源拥有域及各目标仍未完成，未凭两项测试勾选。）（2026-10-10 作者 ShaderBrush 原生产九阶段虚调用/缓存/尺寸/原错误/576 像素对照已移入常规 JVM 测试，原 Kotlin oracle 逐字不变；新增无显式 retry 的物理释放与借出字体可用检查通过。完整成员/拥有域及各平台仍未完成。）
- [x] 4.9 实现 Paint、Fill/Stroke、线帽/连接、PathEffect、ColorFilter、BlendMode 与依赖枚举/矩阵的完整语义。（Paint14成员与原NativePaint/三backing属性身份、全部29 BlendMode/4 FilterQuality/3 ColorFilter/4 PathEffect工厂及三cap×三join，由production117的55原250ms事件/完整64像素逐组对照通过；矩阵17原值方法另459/边界矩阵已验。原五值类全部40entry、equals全关系含29Blend的841比较、hash/toString与Stroke三配置五getter/相等/常量1068真SDK/JNI全0；Fill原INSTANCE/继承Any/error-null/self/Stroke/hash/string关系及两原foldedFloat常量8真SDK/JNI全0，未伪造原getcallee。原Value/Style/Fresh工厂完整实现完成，一般native缓存/资源/精确heap与全部设备/Browser行为仍3/10节，不将scope勾选冒全平台。新Font/Glyph其它依赖继续4.11/4.12。）
- [x] 4.10 实现 ImageBitmap 公开构造、属性、像素查询及相关扩展，验证色彩、透明度、共享与实际资源状态。（production131原250ms下五配置×三色域15组全部属性/透明度/prepareToDraw/readPixels/PixelMap共享buffer修改/offset-stride/原异常逐组一致；Gpu按原Skia实际N32→Argb回退预付成本，Android分支不套用。六ImageBitmap成员原exactSDK18组以及配置值类五entry全equals/hash/string和值、PixelMap直构造/五字段/合法点及负/越界原结果87组实际全0，原toPixelMap/readPixels默认896另保。原130冷中断负向仍记录，131同字节独立复测未改预算与断言；方法实现完成不冒所有冷路径性能、精确GPU/heap或其它平台，继续3/10节。）
- [ ] 4.11 实现文字样式、字体、AnnotatedString 与布局依赖类型的基线闭包，保持修改/复制及可空性契约。
- [ ] 4.12 实现 TextMeasurer 和文字布局结果的全部同步查询与绘制扩展，覆盖字体缩放、方向、换行、溢出和最新字体状态。（2026-10-10 TextMeasurer 五种缓存配置与 TextLayoutInput 构造/复制、Sans/Mono/Sans 最新字体状态的两套真实 SDK/JNI 对照已移入常规 JVM 测试，全部原观察与三组共 6144 像素及无显式 retry 的物理释放通过。随后 720 组布局查询及四种 drawText 共 8192 像素原对照已纳入普通 JVM 全量通过，新增无显式 retry 的物理释放检查。依赖失效省去图不变时的第二遍扫描，并新增重入/异常/挂起两项回归；首轮冷路径失败保留。全部语言语义、参数和平台仍未完成。）
- [x] 4.13 实现 GraphicsLayer、record/drawLayer、图层属性与效果、离屏图像和原生 suspend/取消语义。（逐3124原清单为22属性/6函数，没有未实现公开Layer方法；128/133/137/142全部可写字段与readonly outline/size/isReleased原回读、三轮廓/cached identity/outsets与原setOutline扩展、全部三CompositingStrategy、活跃变换/双shadow/Tint/Blur及Offset父效果链均真实原64像素一致，134不匹配raw默认光照反例保，135仅对齐同原Scene输入后通过。120/122/101原record/drawLayer/默认与显式尺寸恢复、实际Promise-await独立快照/重录/read/PNG先后有证；原Native21/Web18取消、retained callback/重入、实际endRecording/suspend resume边界与pin/异常优先级已有独立证据。该公开可调用实现完成不冒全部参数/设备或内部cachedLayerPaint/lazyImageFilter及一般精确heap，仍3/10节继续。）
- [ ] 4.14 实现共同公开声明中的原生载体代理、公开继承成员及完整闭包报告列出的其余成员；逐项验证，不能用字符串占位或删基线消除缺项。
- [x] 4.15 生成各源包 SDK 子路径导出与严格类型测试，核对所有 API、重载、默认值和同步/suspend 标记一致，并避免与现有 Material 3 导出冲突。（匹配3124正式完整基线的冻结全SDK build/28文件/consumer/3124 types/descriptor/layout/1584有限终端元数据及同树direct176内层断言退出0且sources/tools未变，whole b426bd...与direct8e1c7...；26原包模块/27 Compose子路径由compiler symbols生成。原PathMeasure nullable/readonly/sync/default负约束、五SAM同名工厂/真实SAM_CONVERSION与原抽象函数签名、852组件载体全核。正式Native mapping849547...同digest/+7/-0/未映射0、original3117逐decl未改；语言全语义/逐项行为与每平台仍1.3及第10节，不以签名/技术入口齐全代替验收。）

## 5. Widget 承载、尺寸与完整输入

- [x] 5.1 实现独立 CanvasWidget 承载适配与 foundation Canvas 声明上下文，保持基线 void 返回值，接入现有 Widget 身份和 UI 校验。
- [x] 5.2 接入实际布局尺寸、density/fontScale/layoutDirection、Modifier 和零尺寸行为，验证画布范围不同于页面范围的情况。（实际 UI 可撤销插件/页环境已接入；原 Compose 两页 locals/字体与 issued-instance guard 2 项、真实 SDK 两页 TextMeasurer/不同 Canvas 指标/原 graphicsLayer 位移/第二页独立更新及 UI registry 3 项、App Compose 编译通过，双 Canvas 缩小/零宽亦有真实对照。Android/Web coherent 源码及平台实际运行继续按第 10 节验收。）
- [x] 5.3 实现多画布局部失效重绘与宿主合成，验证画布更新不重建整页或重置其他输入/滚动状态。（真实 SDK 双 Canvas 的定向 owner 通知、静态工作派发、局部内容/尺寸/零宽更新、相邻帧序号/像素/身份和无整页 render 检查通过；原 Composition 记忆/效果保留与真实连续动画等待亦通过。当前正式 Engine 2 项及 App Compose 编译退出 0，证据见 verification.md；设备/浏览器完整交互继续按第 10 节验证。）
- [x] 5.4 实现指针、按钮、修饰键、时间、阶段、平台可用压力及完整连续采样批次，覆盖快速手写与取消。（原 UI 历史/实时采样、touch/pen/Eraser类型与真实压力、完整时序、取消与跨Canvas显示票隔离已由正式SDK/Engine37两项及此前原修饰位/Unicode/Worker16项数据ACK对照；历史carrier未提供pressure时保null。条件手势/父页面消费与Browser/硬件完整验收仍在5.5/5.6/10节，不据数据通过声称消费时点已解决。）
- [x] 5.5 实现多指缩放/平移、画布与视口坐标变换及手势消费，验证命中坐标与页面滚动传播。（Native真实原显示帧逆变换/新旧revision票及课程单指/双触点scale2位移-28/-32已通过；最终Web sameMain原ParentScene两目标消费/放行正反均通过，原SDK Pointer消费才阻父Final、Pixel wheel消费才阻父Scroll。原liveleaseprovider修复实际新图frame4却旧输入frame1负向，每次dispatch严验packet.geometry等于当时实际drawImage租约，未重tag/弱化旧票；最终54相干原源码检查退出0。Browser/hardware及新完整基线全目标仍第10节。）
- [x] 5.6 实现滚轮、键盘、焦点和失焦释放，覆盖操作不串用画布及旧代次输入失效。（正式Native SDK的37双Canvas实际连续历史/Unicode/按键重复/失焦释放及外来票拒绝，原Viewport坐标与阶段、无障碍41/Escape/返回焦点均已验；最终sameMain JS/Wasm原ParentScene Enter down/up消费父0次/放行父2次、Pixel wheel消费/放行与新UI租约输入票一致实际通过，最后UI租约关→物理owner/VM退清。54 scope含当前guard+provider和RootA11y/Eraser，保持旧3083相干底座范围；DOM Line/Page/真实硬件与完整新基线全平台执行仍第10节，不以Node冒Browser。）
- [x] 5.7 实现交互区域的标签/焦点等无障碍入口，验证触摸、键盘和辅助技术访问。（原 Parent ComposeScene/SemanticsOwner 与正式 3100 SDK 十图组合实际通过：真实摘要/RequestFocus/customAction 与数据行、覆盖后隐藏语义、原触摸/Escape/宿主返回和焦点还原、隐藏动作移除与原 owner/注册归零。40 的覆盖语义真实失败已修并保留，41 编译/检查退出 0；设备屏幕阅读器与 Browser 完整验收仍在第 10 节。）

## 6. 帧调度、离屏与开发生命周期

- [x] 6.1 接入宿主显示帧节奏、单调时间/delta 和开始/暂停/停止，验证第一帧与隐藏恢复规则。（原宿主显示时钟、原withFrameNanos独立等待与单时间戳已有正式30检查；当前matching3117唯一课程的55/58实际start/pause/close、隐藏不回调、恢复首帧delta0/后续16ms推进及倒退时间拒绝/作者状态不改检查0。57是夹具先snapshot消耗诊断的真实失败，58在读取诊断后再snapshot通过，生产时序未改；完整平台仍在10节。）
- [x] 6.2 实现显示请求合并和有界背压，验证慢绘制保持有效画面、逻辑顺序和完整输入轨迹。（当前纯共享126项检查包含单运行/单合并显示槽、实际delta、完整历史/取消、队列满原子拒整批/同序重试与持有帧字节上界。matching3117正式Engine60实际失败帧先绘蓝再原250ms超时，连续三次均保旧绿色位图/序号，停止自动重试、显式恢复及退出后原finally与旧租约可读；Worker独立数据与精确ACK通道亦有JS/Wasm实际12/16项。硬件/Browser与完整一般资源预算继续第10/3节，不将这些scope当全平台。）
- [x] 6.3 完成离屏绘制、有效结果取得与额外导出接口，验证同步查询和原生 suspend 调用顺序。（真实production Engine93完整原Canvas/ImageBitmap/即时readPixels、withSave原throw后状态恢复、后修改源仍保PNG独立64像素快照通过；95完整SDKv9+coherent Native14原rememberGraphicsLayer/record/drawLayer、原Promise toImageBitmap/await、重录蓝色后旧快照绿/新快照蓝、同步readPixels与PNG、旧有效显示绿帧保持实际0，原250ms/32MiB/256KiB不变。原Layer91未知owner负向保留，同Engine jar换Native修复才95通过；12个原Compose/Skiaowner/pin/budget/释放负向另0。Density/IntSize最终原guard增量、一般文字/所有API资源及各设备/Browser继续4/3/10节验收，不据离屏实现称全平台通过。）
- [x] 6.4 接入普通重建与页面栈覆盖/返回，保留有效 session 或可重建数据并暂停不可见页帧与输入。（matching3117新SDK与原Runtime/Repository/actor的课程64检查普通重建保同Canvas/Chart owner、作者完整JSON/笔画保持、覆盖时两Surface inactive但未关闭/帧与原输入不改状态、原旧位图保持、返回保身份/首帧delta0/随后16ms续帧、actor FIFO fence关闭后旧租约仍可读。61/62真实动画请求重置已由同Widget成功请求保留修复，63仅close入队缺fence失败，64完整通过；原十图导航/恢复12项亦已验。设备/Browser仍第10节。）
- [x] 6.5 接入完整开发快照、资源描述重建与代次切换，验证成功重载恢复笔画/视口，失败保留旧实例和画面。（当前 Native 正式 SDK/Runtime/Repository 31 项与 Web JS/Wasm 实际 core/plugin/ZIP/actor/独立 Worker 各 5 项通过：JSON 笔画/画笔/视口重建原 Path/Stroke，失败恢复同 VM/tree/frame，成功首有效帧先存在再关旧 VM，旧已持位图租约保持；取消亦有真实 Native 对照。完整平台执行与未调用第三方 IR ABI 门槛仍在第 10 节，不以局部实际执行称 whole-platform 通过。）
- [ ] 6.6 实现热重启、画布移除、关闭、停止、故障和 Worker 终止的资源/订阅释放，检查无晚到更新。（2026-10-10 Worker 晚到 create、订阅释放、故障/非法响应/发送失败及旧线程错误隔离已修，六项 transport 回归通过、JS/Wasm 源实际编译通过；共享原 FontCache 在弱键回收后缺少自动退休通知的 JVM 缺口已修：原像素/对象断言与无显式 retry 的整页物理释放检查通过，最后消费者/退款失败两项实际 native 回归及关闭后借出字体无缓存测量通过。全部热重启/移除/停止/故障和各平台生命周期仍待验收；历史失败与本轮修复证据分别保留于 canvas-local-20261010/disposal-failure 和 canvas-cache-20261010。）（2026-10-10 新增常规作者 ShaderBrush 关闭后的整页物理释放，未显式调用 retry，宿主借出字体身份/无缓存文字测量保持通过；完整生命周期与各平台仍未完成。）
- [x] 6.7 接入 API/绘制位置、页面/画布/代次的源码诊断，验证不泄露资源中的私有内容。（完整3117原descriptor/Native labels差集0及175原constructor规范、额外1576有限compiler/source终端，真实失败frame/ID/op与issued pageInstance/owner/原错误身份关联；私有receipt不作为公开字段，外送仅固定5标签/原stack/位置/页面和代次，拒伪字段/旧页/错误owner/replay、收费失败保原error。83/85的原input/sync/await/rethrow/build/openCtor/FloatArray和FontWeight、88原NativeFn1/cast/nestedCtor与成功getter不借source实际通过；89以最新SDKv8/完整Native13+resize原frame及broker/Cnext8项、App开发UI编译0。Main/isolatedWorker JS/Wasm真实Runtime诊断亦已通过，NodeSourceMap两项与教程真实例0。完整API所有方法行为、Paragraph等一般资源及Browser/设备/新WASM owners二进制仍第3/4/10节验收，不据诊断实现称全平台通过。）

## 7. 图表公共数据与布局契约

本组与第 8 组的勾选对应共享模型、尺度、布局、命中与原 Compose 绘制实现：原生 209 项、完整绑定 77 项以及十图生产页面的真实检查。实际宿主指针/键盘/滚轮承载继续在第 5 组实施；跨平台与完整交互验收继续保留在第 10 组，不据核心通过推断设备或浏览器通过。

- [x] 7.1 定义十种图表工厂及稳定 chart/series/item id 数据类型，分别校验缺失点、数值、OHLC、格子和图关系数据。
- [x] 7.2 实现线性/对数、数值/时间/类别尺度、自动/显式范围和单点/相同值/负数边界。
- [x] 7.3 实现共享刻度、网格、轴标题、单位和插件同步 formatter，验证同版本测量与排版。
- [x] 7.4 实现响应式轴/图例布局、长标签与字体缩放处理，保证可见几何和命中区域共用布局版本。
- [x] 7.5 实现原始数据、显示窗口/可选采样与视口/图例/选择状态分离，验证不修改作者数组或悄悄丢原始数据。

## 8. 十种图表全部落地

- [x] 8.1 实现 LineChart 多系列、零值和缺失点断线，并验证点/线命中。
- [x] 8.2 实现 AreaChart 多系列、区域缺失及填充，并验证图形与值对应。
- [x] 8.3 实现 BarChart 水平/垂直、分组/堆叠与负值，验证柱边界和选择身份。
- [x] 8.4 实现 PieChart 扇区、标签、负值拒绝及总量为零空态，验证扇区命中。
- [x] 8.5 实现 DonutChart 环形尺寸、中心内容和扇区交互，验证总量为零与导出。
- [x] 8.6 实现 ScatterChart 多系列散点和数据范围，验证重合点的确定选择规则。
- [x] 8.7 实现 RadarChart 多维度/系列、尺度与标签，验证点和区域对应。
- [x] 8.8 实现 HeatmapChart 合法格子、色标、缺失格子和坐标命中。
- [x] 8.9 实现 CandlestickChart OHLC 校验、时间坐标、涨跌表现和提示值。
- [x] 8.10 实现 GraphChart 节点/有向边、固定和有界确定自动布局，验证身份、拖动和边/节点选择。

## 9. 图表交互、主题与输出

9.1/9.2 的完成依据为共享内核与真实公开 SDK → HostPage → 原生图表的 14 项检查（`graphics/build/chart-input-native/20261005T074011443100Z`），含十图选择/提示、原始轨迹、图例、键盘、滚轮和多指视口；不代表硬件或全部平台验收。数据更新通知、完整无障碍 UI 与导航恢复继续在后续项实施。

- [x] 9.1 实现悬停/触摸/键盘提示和选择事件，验证重排、更新、隐藏系列及不同图表数据返回。
- [x] 9.2 实现图例显隐、自动范围重算、显式范围保持、缩放/平移和视口边界。
- [x] 9.3 实现替换/增量数据更新、跟随最新配置、选中项移除通知及独立画布更新。
- [x] 9.4 实现可关闭动画与减少动画偏好，验证结束状态与无动画一致、隐藏页面停止更新。
- [x] 9.5 实现宿主主题、空/加载/错误状态、非纯颜色区分、摘要和可访问数据表，复用页面内浮层与焦点/返回规则。
- [x] 9.6 实现当前有效视口/主题/系列图像导出和带身份原始数据导出，验证多图表导航与开发恢复。（真实十图 SDK → 正式 Runtime/Repository/原 Composer/Skia 12 项检查通过，Line 增量数据/身份、手动视口、主题、PNG、覆盖返回和开发新首帧保持；源码与证据见 verification.md。首次 managed 冷构建性能以及其它平台完整验收仍保持第 10 节未完成。）

## 10. 完整一致性与跨平台验收

- [ ] 10.1 为全集每项建立类型和行为证据，验证差集为空且测试真实调用实现而非镜像声明。
- [ ] 10.2 对照默认值、重载、Float/特殊值、可变资源、作用域、错误及同步返回，加入不能用 Promise/旧缓存通过的负向用例。
- [ ] 10.3 建立原生自对照及同字体/密度/色彩像素对照，记录有证据的容差，覆盖文字、图片、混合、剪裁与图层组合。
- [ ] 10.4 验证连续输入、局部更新、慢帧、取消、权限/资源预算、旧代次、导航、重载失败与关闭释放。
- [x] 10.5 验证十种图表的边界数据、布局、命中、动态更新、主题、无障碍及导出。（当前共享原测试62项覆盖十图边界/尺度/布局/命中/采样/动态窗口/动画；冻结SDKv8+相干Native13的实际27项覆盖十图原身份、批次/原观察者错误、滚轮/触摸/键盘、图例、精确Long时间、增量数据/移除通知、原Compose数据表/浮层/焦点及租约释放；正式Runtime94两项保持十图有效帧、Line追加身份/手动视口/主题PNG、覆盖返回与开发新首帧。既有三格式实际十图逐字节及非颜色/空态检查保留原范围。27项为独立5秒测试窗口，94为原250ms生产窗口，不混作所有图表冷路径性能或全平台验收；设备/Browser/iOS仍10.6未完成。）
- [ ] 10.6 在 Android、Desktop、iOS、Web JS、Web Wasm 分别执行完整原生对照和 Canvas/图表交互，记录实际平台与未运行项。
- [ ] 10.7 运行 SDK/工具/示例必要的 npm 检查及 `:plugin:jvmTest`、`:app:shared:jvmTest`、新增图形库和受影响目标检查；全部 Gradle 命令使用 `--no-daemon` 并确认本次进程树退出。（2026-10-10 最新本轮 graphics424、plugin147项中143通过/4条件跳过；shared首轮450中1项十图冷加载250ms中断，原源码全量复验450/450，失败保留。受影响 JS/Wasm 编译、两后端实际链接/Chromium Worker基础运行、tooling16和指定Android3项通过。SDK256/showcase144及实际文档站 typecheck/build沿用前轮相同冻结源码证据，非本轮重跑。Gradle 命令均使用 --no-daemon、所有自身进程树为空；原冷路径波动、完整 API 和各平台必需检查仍待验收，不将本地通过冒作全范围完成。）（2026-10-10 本轮 graphics426 全通过、plugin148 中144通过/4条件跳过；shared 全量450中十图原250ms中断1项，失败保留。其后十图采样定向和去除采样后的原源码shared全量450/450通过，未复现失败，不能认定冷路径稳定。JS/Wasm 受影响源码编译、tooling16、新夹具严格类型、真实文档站 typecheck/build 通过；进程树均为空，完整 API/平台检查仍未完成。）（本轮复合 Brush 预检与声明产物接线：独立快照 graphics428/plugin148 中144通过4跳过/shared450 全通过；当前工作区 SDK256/tooling16/showcase144、JS/Wasm 源编译与原生链接、真实 Chromium 每后端15类、指定Android3项及文档站通过，命令进程树归零。完整API/平台与原冷路径稳定性仍待验收，详见 verification.md。）
- [ ] 10.8 核对全部 API 证据和平台结果，缺项/失败/未执行保持任务未完成，不以部分截图或构建成功宣布完整。

## 11. 示例和文档同步

- [x] 11.1 扩展唯一 sdk-showcase 的 UI 目录，展示完整绘图 API 对照与十种图表/变体，并提供每项调用代码。（当前3124完整目录含3075份严格TypeScript调用/type/read配方和49份原Kotlin上下文，142资源与候选逐字一致、旧3117 ID删除0、新PathMeasure 7项全纳；真实Runtime/Repository/开发包98以冻结新SDK与matching Native实际搜索getSegment、逐字代码、仅ID快照、重载恢复相同完整代码、HIDDEN上下文、关闭取消无晚树全部0。十图/变体、Canvas和144 M3目录/课程已有实际原范围证据；3075代码只作为完整审查展示，逐项API行为和各设备/Browser仍第10节，不能把目录通过当所有代码已在SDK执行。）
- [x] 11.2 扩展 SDK 目录的完整交互绘画、动画、实时曲线和小游戏示例，包含帧/输入/资源/导出/重载行为。（唯一课程stateVersion3实际原Runtime/SDK两项与App Compose编译通过，包含连续笔画、单指平移/双触点缩放、键盘游戏、14显示帧实时追加/暂停、同原绘制体离屏PNG完整块、关闭及真实开发重载保状态/旧位图/独立原资源/采样14→28与12/24不同ID；当前3117 SDK的144 M3/4图形页strict源码检查亦退出0。设备/Browser及完整API/一般资源生命周期继续在第10节和第3/6组验证。）
- [x] 11.3 从 API 基线生成完整参考和语言对应文档，更新 plugin SDK、产品开发指南与真实平台验收记录。（3124共同基线/42任务根、3075严格TS配方/49原Kotlin上下文及原签名/anchor保留；SDK28-v2 whole/direct31文件211真实断言、Builder八方法的1144原Function1值调用及104直接Unit lambda均公开SDK→正式175宿主/JNI实际通过。文档区分原TypeArguments的R:Any、Function1静态值来源、NNUnit coercion与NullableUnit；十九公共TS例strict0、旧十八逐字保。其余泛型/作者接口、一般物理owner及全部平台仍继续，不以参考或局部原语言通过宣称完整行为。）
- [x] 11.4 按 folderspan-plugin-docs-sync 技能及实际配置同步文档站 Canvas/图表参考、widgets、components、development、troubleshooting 与导航/代码示例，遵循目标仓库说明。（2026-10-06 已实际应用校验过原 SHA 的文档与 SDK/工具包补丁；保留既有未提交修改，3473 个锚点按本站 MDX 标题语法保持原 ID，控制器命令明确在挂载后调用。真实站点 typecheck/build、144 预览、插件项目 install/sign/build 与 17 公开示例严格编译通过，四页 HTML 原锚点/本页链接缺失为零。实际目标摘要与检查见 plugin/docs-sync/records/target-applied-20261006T025729/verification.json；不冒完整原生或跨平台验收。）（后续SDK27增量已实际应用，18公开例、目标站build/typecheck/144预览与真实安装签名打包再次通过，见 `plugin/docs-sync/records/target-sdk27-applied-20261006/verification.json`。）
- [x] 11.5 在文档站运行实际存在的 typecheck/build、插件项目与 Widget 预览验证，检查链接及公开签名/默认值/同步语义；更新宿主 md_descriptions_paths.md。（SDK28-v2冻结源码与不变CLI001实际pack、project --install v16/sign/build/envelope/signature/assets/4306icons全0、临时项目/密钥无残留，原脚本未改；十九公开TS例严格ES2023/noDOM/noNode/noSkipLibCheck0，原十八例逐字保。review v32原typecheck/144预览/build全部0，四页HTML3559 IDs/7997本地目标缺失0。SDK443873字节/8aaf8f...、CLI19635/bcfa保持0.1.0未发布。另续作实际已应用SDK27、14当前目标SHA核一致；本线程SDK28增量补丁1089477字节/9cd627...以该真实目标为base、git apply --check0但未写新版目标，metadata两范围分别保。所有自身进程退出，不冒Browser/完整API或全平台。）

## 12. 最终交付检查

- [x] 12.1 重新核对宿主/plugin 发布 tag 和实际版本，分别决定兼容/迁移/版本要求，保持未发布 SDK/工具当前开发版本，不自动提升协议或添加旧格式兼容。（10-06两仓库非浅克隆、宿主本地v1.0.0实际tree不含插件/集成、plugin本地无tag；当前远端socket/SSH配置权限使查询失败，发布完整性标记未知而不推断从未发布。SDK/工具保持任务已授权0.1.0、API/manifest1，既有包/存储契约不变且Canvas资源仅内存态；宿主正式发布另选新releaseVersion，不在实施中发布/自动改号。完整只读证据与独立决定见design及release-status-local-and-remote-v2。）
- [ ] 12.2 执行严格 OpenSpec 校验及需求-任务-证据核对，检查不存在占位 API、删减范围或伪造平台通过。（2026-10-10 strict 格式校验通过，23 Requirement/全部 Scenario 的任务关联、3124 ID 技术映射及证据范围已核对并保留 requirements-audit.json；物理释放和逐项全部平台证据缺口仍在，完整占位排除/验收条件未完成，不因此勾选。）
- [ ] 12.3 汇总完整 API、所有平台、十种图表、文档和进程清理证据；所有必需项通过后才将本变更标记实现完成，提交/发布另按用户授权处理。

## 13. 宿主版本化 SDK 协调

- [x] 13.1 将 Compose 单体生成绑定拆为运行时核心和按包/能力模块分片，为 Graphics、Charts 与完整 Compose 入口生成精确 ABI 和依赖闭包。（2026-10-10 iOS 实跑发现图片导入/导出仍引用全集，初次勾选已撤回并修复为 Kotlin 与 graphics 包引用。修后 SDK build 和 246 项 Node 测试通过，新增真实 ESM 闭包回归保留公开图片函数并拒绝全集/无关包加载；31 个公开入口、64 个源码模块，Graphics 闭包由 32 降为 11，Charts 为 9，完整 Compose 显式入口为 28。逐项原生行为及跨平台门槛仍由 13.3/第 10 组验收。）
- [x] 13.2 将完整 API 对照目录迁移到宿主开发者中心、文档和测试资源，精简 sdk-showcase 为可运行示例与选择性代码片段，正式包不超过 192 KiB。（2026-10-10 独立源码复验 144 个示例严格类型检查及 Canvas/十图/课程检查通过；临时身份签名的正式包为 88688 字节，SHA-256 fe82b7f4ebdb923da1ec122a99f473e4f7d47ad4c18963202cd64fd5ce72ff12，参考目录未进入包；临时签名密钥已删除。宿主参考目录及文档迁移沿用已归档版本化 SDK 变更的既有实现与页面证据，后续完整 API 与跨平台验收仍由 13.3/第 10 组负责。）
- [ ] 13.3 验证 npm 类型、宿主 Native/Web 模块、参考目录和固定 Compose 1.12.1 基线摘要一致，并重新执行完整 API、32 MiB QuickJS 与跨平台对照门槛。
