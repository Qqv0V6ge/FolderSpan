# FolderSpan 页面设计规范

本规范用于 FolderSpan 的 Compose Multiplatform（CMP）页面。Android、iOS、Desktop 与 Web 的页面共享同一套 `commonMain` Material 3 Widget 树；平台入口只负责承载共享 `App()` 和提供平台能力，页面不得直接堆叠大量一次性 UI。

## 0. Compose Multiplatform 技术边界

- 页面 UI 统一使用 Kotlin、`@Composable`、Compose `Modifier` 与 `androidx.compose.material3`。
- 浏览器只是 CMP 的一个运行目标，由 `ComposeViewport { App() }` 承载；共享页面禁止使用 HTML、CSS media query、DOM 布局、`@material/web` 或 Material Web Components。
- Android、iOS、Desktop、Web 不各自实现一套页面。布局根据当前 Compose 窗口的宽度、高度、不可占用分隔区域和输入能力适配，不根据平台名或设备型号适配。
- 只有系统集成（文件选择器、窗口控制、原生分享、折叠信息读取等）允许位于平台 source set，并通过接口或 `expect`/`actual` 向 `commonMain` 提供能力。

| 目标 | 平台承载方式 | 共享页面实现 |
|---|---|---|
| Android | `ComponentActivity.setContent { App() }` | `app/shared/src/commonMain` |
| iOS | `ComposeUIViewController { App() }` | `app/shared/src/commonMain` |
| Desktop | Compose `Window { App() }` | `app/shared/src/commonMain` |
| Web（JS/Wasm） | `ComposeViewport { App() }` | `app/shared/src/commonMain` |

## 1. 强制原则

1. 只使用 `androidx.compose.material3` 组件，不得混用 Material 2。
2. 按职责组合 Widget。按复用和阅读需要拆分，简单页面无需为每层创建一个包装函数。
3. 颜色、排版和形状必须来自 `MaterialTheme.colorScheme`、`MaterialTheme.typography` 与 `MaterialTheme.shapes`；标准 Material 3 组件优先使用默认尺寸，页面布局需要的间距和尺寸直接使用清晰的 Compose `Dp` 值，禁止创建页面私有令牌对象或自定义尺寸 `CompositionLocal`。
4. 页面必须支持五档窗口宽度、可滚动的矮窗口，以及宿主提供的双屏接缝/折叠铰链间隔。
5. 共享页面优先放在 `app/shared/src/commonMain`，Pro 独有页面沿用 `proMain/kotlin`。普通版与 Pro 共用的组件遵循既有模块依赖方向，平台 API 只能放在对应平台 source set。
6. 状态由页面入口接入，Widget 只接收不可变数据与事件回调，不直接访问 ViewModel、服务或全局状态。
7. 所有交互必须支持无障碍语义、至少 48dp 的触控目标，以及目标平台具备的触摸、键盘、鼠标/触控板等输入方式。

## 2. Widget 定义与分层

本项目中的 Widget 指职责单一、可组合、可独立预览的 `@Composable` 函数。

实现新 Widget 前必须先检查并复用以下组件目录，不得在页面内重复实现已有组件：

- `app/shared/src/commonMain/kotlin/com/folderspan/ui/components`
- `core/src/commonMain/kotlin/com/folderspan/ui/components`

| 层级 | 职责 | 示例 |
|---|---|---|
| 令牌 | 提供颜色、排版、形状及标准控件默认尺寸 | `MaterialTheme`、Material 3 组件默认值 |
| 基础 Widget | 包装一个 Material 3 组件或一个最小交互单元 | 图标按钮、属性行 |
| 组合 Widget | 组合多个基础 Widget，完成一个独立功能 | 文件列表项、搜索栏 |
| 页面区域 Widget | 形成可复用的页面区域 | 文件列表面板、文件详情面板 |
| 页面模板 | 只定义 Scaffold、导航槽和区域布局 | 列表—详情模板 |
| 页面入口 | 接入状态与回调，并组合模板及区域 | `PageDesignReferencePage` |

每个可复用 Widget 必须：

- 提供 `modifier: Modifier = Modifier`，并把它应用到根节点。
- 通过 slot 接收可变内容，通过参数接收数据，通过回调暴露事件。
- 不在 Composable 内硬编码颜色、字号或字体粗细。
- 不读取 ViewModel；只有页面入口可以连接状态容器。
- 为简单状态提供 `@Preview`，复杂运行时依赖不得为了预览而伪造完整容器。
- 按“是什么”命名，不按所在页面或视觉颜色命名。

## 3. FolderSpan 的 Material 3 Expressive 风格

沿用 `FolderSpanTheme` 提供的 `MaterialExpressiveTheme`，保持文件管理与办公工具的阅读密度。把注意力放在使用者当前选中的对象和下一步操作。优先删掉重复的页面说明、装饰性摘要与无用途的空面板。

### 颜色

下表的十六进制值仅供核对默认浅色截图。实现从 `MaterialTheme.colorScheme` 读取当前主题角色，采用与背景配套的 `on*` 内容色。暗色、动态取色、自定义配色交由宿主处理。

| 视觉任务 | 主题角色 | 默认浅色 |
| --- | --- | --- |
| 常规画布、需要分组对比的底面 | `surface`、`surfaceContainerLow` | `#F7FBEA`、`#F2F5E5` |
| 记录组、独立详情实体 | `surfaceContainerLowest` | `#FFFFFF` |
| 正文与次要信息 | `onSurface`、`onSurfaceVariant` | `#191D13`、`#424937` |
| 主操作、当前分区 | `primary` | `#3E6700` |
| 选中行或次级操作 | `secondaryContainer` | `#CCEEA1` |
| 已完成等积极状态、错误或危险操作 | `tertiary`、`error` | `#00694E`、`#BA1A1A` |

- 错误区域可用 `errorContainer` 和 `onErrorContainer`。状态要有文字或形状线索，不能仅靠颜色区分。
- 分隔线按需使用 `outlineVariant`。避免逐行画框、渐变底色、厚重阴影或硬编码白底黑字。

### 排版与内容层级

- 页面标题用 `titleLarge` 或 `headlineSmall`，区域标题用 `titleMedium` 并添加 `heading()`。只在确实要突出一个业务数值时用 `headlineMedium` 或 `headlineLarge`。
- 列表主信息用 `titleMedium`、`bodyLarge` 或标准 `ListItem` 样式。字段值可用 `titleSmall`，字段名和次要信息用 `bodyMedium` 或 `bodySmall`。状态短标签用 `labelMedium`，操作按钮沿用组件默认样式。
- 优先用系统和主题字体。名称、金额、大小、日期按比较任务对齐。界面文案复用 `AppStrings`，新增时同步 `core/src/commonMain/libres/strings/app_zhHans.xml` 与 `app_en.xml`，用用户理解的动作描述结果。

### 导航、分组与交互

- 标准顶栏保留页面名称、返回和高频操作。少量同级分区可用紧凑的单选胶囊导航，整体靠起始侧排列，选中项用 `primary` 与 `onPrimary`。宽窗按需显示图标，窄窗优先保留完整文字，空间不足时允许滚动并露出当前项。
- 默认以排版和留白组织层级。相关列表项可以连接成一组，首尾外角较大、组内接缝较小，单项保留完整外角。不要将每行做成一张悬浮卡片。选中行用柔和底色、字重和 `selected` 语义区分。目录可用加粗文字突出当前章节，说明和引用块可用缩进或浅色底分组。
- 工具、文件或设备的详情内容按需收口。仅当内容有独立业务意义时使用独立表面。交易凭单的缺口和虚线、媒体页的预览、传输页的进度分别服务于各自任务。
- 反馈紧邻触发点，响应用户操作。复制成功可原位短暂显示对勾，失败提供可理解的提示。按钮忙碌时避免重复提交。危险操作保留二次确认和权限校验，缺失数据不推断为零或成功。

### 字段和行尾操作对齐

- 只读键值明细通常让标签靠起始侧、值靠结束侧。表单按输入框起点对齐，数值表格按列对齐，独立的整列行操作用独立列。
- **带行内图标时，按整组的可见外缘对齐。** 例如有的行显示大小或日期，有的行显示编号和复制图标。将编号与图标作为一组靠结束侧排列，图标紧跟编号。无图标行的文字末端对齐图标可见外缘。不要给无图标行保留一个完整按钮宽度，也不要将短编号留在远离按钮的位置。
- 图标与文字可从 4–8dp 视觉间隙开始调节，触控范围保持至少 48×48dp。根据组件内边距和图标留白校准，不复制某一张截图的固定偏移。长标识符可换行，复制要得到完整原值。单行行距一致，多行按内容增高。
- 检查截图时比较文字、图标的实际像素边缘，同时检查语义边界和点击区域。仅比较文字右端或按钮容器边缘容易漏掉视觉错位。

### 间距

间距使用 4dp 基准；标准 Material 3 组件的触控尺寸优先沿用组件默认值，不在页面重复指定 48dp，也不为下列少量标准值额外创建尺寸令牌体系：

| Compose `Dp` 值 | 用途 |
|---:|---|
| `4.dp` | 图标与紧邻信息 |
| `8.dp` | 组件内部紧凑间距 |
| `16.dp` | 默认组件内部留白 |
| `24.dp` | 页面区域内部留白、区域间距 |
| `32.dp` | 大区域分隔 |

## 4. 多平台、多窗口与多屏幕

使用 `calculateWindowSizeClass` 判断可用宽度，结合 `WindowPaneMode` 和实际内容选择结构。布局测量扣除已占用的安全区域与分隔区域，避免重复扣减。列表行能否显示多列取决于列表窗格自身的宽度。旋转、分屏和窗口缩放时即时重排。

| 宽度级别 | 可用宽度 | 可选择的结构 |
| --- | --- | --- |
| Compact | < 600dp | 单栏，按需进入详情。返回恢复选中对象和滚动位置 |
| Medium | 600–839dp | 主从内容能独立阅读时使用双栏。空间紧张时先精简行内信息或保留单栏 |
| Expanded | 840–1199dp | 常用双栏，调整表单分组或增加网格列数 |
| Large | 1200–1599dp | 为可比较字段提供更多列，按需展示预览或辅助操作 |
| ExtraLarge | ≥ 1600dp | 按内容分配剩余空间。只有存在真实第三项任务时再使用第三栏 |

双栏和三栏都需要实际内容与独立的交互职责。列表与详情按工作量分配空间，避免空栏和固定比例。网格可参考 `calculateGridColumnCount`。

宽度决定导航结构、pane 数量和可读内容宽度。高度没有产生不同布局行为时，不得仅为保存断点而创建 `WindowHeightClass`；矮窗口通过区域滚动保证关键内容和操作可访问。只有产品行为确实随高度变化时，才增加对应的高度状态与测试。

页面入口接收平台无关的窗口信息，不接收平台枚举：

```kotlin
data class PageWindowInfo(
    val widthSizeClass: WindowSizeClass,
    val separatingPaneGap: Dp = 0.dp,
)
```

`separatingPaneGap` 表示双屏接缝或纵向折叠铰链的不可占用宽度。平台宿主负责读取原生窗口特征并转换成 Compose `Dp`；共享列表—详情模板把该区域作为两个 pane 之间的间隔。普通窗口传 `0.dp`。

强制要求：

- 页面和窗格以 `fillMaxSize()`、`weight()` 等占满可用空间。允许为内容留出适度内边距与栏间距。短内容按自然高度收口，不把背景色块拉满整窗。
- 禁止用 `widthIn(max = …)`、`sizeIn(maxWidth = …)` 或固定宽度外壳将整个页面居中。仅长篇正文可单独控制可读行宽。超宽窗通过重排字段、调整分栏与网格利用空间，避免把相关操作拉到远端。

- 内容较高时由区域自身滚动，不依赖固定屏幕高度。
- `Scaffold` 的 padding 必须传递给页面内容；系统栏、刘海和 IME 由宿主的 `WindowInsets` 处理。
- 页面 `body` 自身禁止设置顶部 padding；顶部空间只能来自 `Scaffold` 传入的内容 padding 或宿主处理的 `WindowInsets`，不得在 `body` 上重复叠加。
- 折叠屏或双屏不得把关键内容放在接缝/铰链区域；存在纵向分隔区域时，列表与详情分别落在两个 pane。
- 平台差异只能改变能力接入或交互增强，不能复制页面结构。例如鼠标平台可增加悬停和右键菜单，但同一动作仍应能通过标准 Material 3 控件完成。
- 不允许使用 `PlatformType`、User-Agent、设备品牌、平台名称或横竖屏布尔值决定页面 pane；这些信息必须先归一化为窗口能力。

## 5. 页面状态和数据流

页面入口接收一个 UI state，并向下传递最小数据：

```text
State / ViewModel
       ↓ state + callbacks
Page Entry
       ↓
Page Template
       ├── List Pane Widget
       │      └── List Item Widget
       └── Detail Pane Widget
              ├── Metadata Widget
              └── Action Widget
```

- 加载态使用 Material 3 进度组件，并设置 `LiveRegionMode.Polite`。
- 错误态使用 `errorContainer`，提供可恢复时的“重试”动作。
- 空态说明下一步操作，不使用空白页面表达“没有数据”。
- 标准加载、错误、空数据与内容状态必须优先复用 `core/src/commonMain/kotlin/com/folderspan/ui/components/pagestate` 中的 `PageStateLayout`、`PageViewState` 和 `resolvePageViewState`，并按需通过 slot 复用同一 core 组件体系中的 `LoadingBase`、`ErrorBase`、`ErrorEmptyData`；页面内不得重复编写互斥状态 `when` 分支。
- 选中项保留 `selected` 语义和可见的键盘焦点。用字重、形状或已有的选中图标补充颜色提示。
- 列表使用稳定 key，大数据集按需使用惰性列表或网格。刷新时保留可用内容、滚动位置和有效选择。刷新失败在原区域提供重试，追加失败保留此前加载的数据。选中项消失时清除过期详情，避免对错误对象执行操作。
- 窄窗系统返回与顶栏返回保持一致。宽窗是否默认选中首项取决于任务，自动预览不能直接触发写入。
- 临时 UI 状态尽量下沉；业务状态由页面入口提升。

## 6. 无障碍与输入

- Material 3 Button、IconButton、ListItem 等标准组件优先于自制点击区域。
- 图标按钮必须提供用途明确的 `contentDescription`；与文本重复的装饰图标使用 `null`。
- 页面和区域标题添加 `heading()`，动态错误使用 Assertive，普通状态使用 Polite。
- 自定义可点击 Widget 必须提供正确 role、状态描述和至少 48×48dp 的目标尺寸。
- 阅读顺序应与视觉顺序一致；双栏布局需要保持列表在详情之前。
- 正文和普通文字满足至少 4.5:1 对比度，大文字和必要边界至少 3:1。
- 具备指针输入的平台，其悬停提示不能成为唯一的信息来源；具备键盘输入的平台，其焦点必须可见。

## 7. 标准页面骨架

下面的骨架展示页面只负责组合 Widget。可运行实现见 `app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/design/PageDesignReference.kt`。

```kotlin
@Composable
fun FileListDetailPage(
    state: FileListDetailUiState,
    windowInfo: PageWindowInfo,
    onFileSelected: (String) -> Unit,
    onBackToList: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val layout = fileListDetailLayout(windowInfo)

    PageTemplate(
        modifier = modifier,
        topBar = {
            PageTopBarWidget(
                showBack = layout.singlePane && state.selectedFile != null,
                onBack = onBackToList,
            )
        },
    ) { contentModifier ->
        if (layout.singlePane) {
            if (state.selectedFile == null) {
                FileListPaneWidget(
                    files = state.files,
                    onFileSelected = onFileSelected,
                    modifier = contentModifier,
                )
            } else {
                FileDetailPaneWidget(
                    file = state.selectedFile,
                    modifier = contentModifier,
                )
            }
        } else {
            Row(
                modifier = contentModifier.fillMaxSize(),
            ) {
                FileListPaneWidget(
                    files = state.files,
                    onFileSelected = onFileSelected,
                    modifier = Modifier
                        .width(layout.listPaneWidth)
                        .fillMaxHeight(),
                )
                if (layout.paneSpacing > 0.dp) {
                    Spacer(Modifier.width(layout.paneSpacing).fillMaxHeight())
                } else {
                    VerticalDivider(
                        modifier = Modifier.fillMaxHeight(),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
                FileDetailPaneWidget(
                    file = state.selectedFile,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                )
            }
        }
    }
}
```

## 8. Preview、测试与验收

每个新页面至少覆盖 Compact、Medium、Expanded、Large、Extra-large 五档宽度，并额外覆盖一个横向矮窗口。推荐预览为 360×800、640×360、720×900、1024×768、1366×900、1600×900dp。涉及全宽适配时再检查 2560×1080dp 或实际超宽窗口。预览代表窗口能力，不代表某个固定平台。检查：

- 页面无横向或纵向溢出，长内容可以滚动。
- Compact 的列表/详情切换完整，返回动作可用。
- 对提供双栏的页面，核对列表与详情各自可读，切换窗口大小后选择、焦点和返回路径仍有效。
- 检查普通、选中、按下和焦点状态。列表、菜单、目录、提示与引用块的起始侧应无装饰竖线，切换选中项时文字和图标不横移。
- 用有记录、无记录、长名称、中英文和混合图标行检查信息层级。对齐修复应同时检查可见边缘、触控范围与操作结果。
- 所有宽度档位的页面 body 与 pane 填满 `Scaffold` 提供的可用空间；只有长篇正文文字本身可以限制可读行宽。
- 矮窗口下关键动作仍可通过滚动访问；双屏/折叠间隔没有内容覆盖。
- 亮色、暗色与动态配色下没有硬编码颜色造成的不可读内容。
- 放大字体后信息不被裁切，控件仍能操作。
- 键盘、鼠标和触摸均可完成主要流程。
- 布局选择逻辑有 `commonTest` 单元测试，并分别编译 JVM、Android、JS 与 Wasm 目标；需要浏览器执行环境的测试另行配置 Chrome。

## 9. 禁止事项

- 页面直接访问服务层或在区域 Widget 内注入 ViewModel。
- 页面内重复实现已有 `components/` Widget。
- 页面自行重复实现 `PageStateLayout` 已覆盖的加载、错误、空数据与内容状态切换。
- 在页面 `body` 上设置顶部 padding。
- 在内容左侧或逻辑起始侧绘制绿色或其他颜色的装饰竖线、选中条或强调色条。窗格分隔线、滚动条、时间轴连线和键盘焦点框按各自功能保留。
- 给页面、窗格、每条记录和字段逐层套同款卡片，或为填满空间添加无业务用途的图表和统计。
- 以密集边框或分隔线替代清晰的排版、留白和信息层级。
- 混用 Material 2 与 Material 3。
- 硬编码业务颜色、字号、任意圆角或散落间距。
- 只为手机编写布局，或在超宽屏拉伸正文。
- 用 `Box.clickable` 重做已有 Material 3 Button/ListItem 且遗漏语义。
- 通过设备名称、平台名称或方向判断布局，代替窗口宽度、高度与分隔区域能力。
- 在 Web 目标为共享页面另写 HTML/CSS/Material Web 版本。
