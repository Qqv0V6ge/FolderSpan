# 插件 Material 3 UI 系统

UI 以 [Material 3 官方组件目录](https://m3.material.io/components) 为分类依据，直接调用 Compose Multiplatform Material3 1.12.0-alpha03 的原生组件。Expressive 默认值来自原生 `MaterialExpressiveTheme`；颜色继承宿主主题。SDK/tooling 0.1.0 生成唯一的 `apiVersion: 1`。UI 协议直接替换旧实现，不提供旧 UI 或企业组件的兼容接口。标准/模态 Side sheet 在 commonMain 按 [官方 Android Side sheet 令牌](https://github.com/material-components/material-components-android/tree/master/lib/java/com/google/android/material/sidesheet/res/values) 实现，因为该 Compose 版本尚无 Side sheet。

## 组件矩阵

| 官网分类 | SDK 原生工厂 |
| --- | --- |
| Buttons | `Button`, `ElevatedButton`, `FilledTonalButton`, `OutlinedButton`, `TextButton`, `ToggleButton`, `ElevatedToggleButton`, `TonalToggleButton`, `OutlinedToggleButton` |
| Icon buttons | `IconButton`, `FilledIconButton`, `FilledTonalIconButton`, `OutlinedIconButton`, `IconToggleButton`, `FilledIconToggleButton`, `FilledTonalIconToggleButton`, `OutlinedIconToggleButton` |
| FAB | `FloatingActionButton`, `SmallFloatingActionButton`, `MediumFloatingActionButton`, `LargeFloatingActionButton` |
| Extended FAB | `ExtendedFloatingActionButton`, `SmallExtendedFloatingActionButton`, `MediumExtendedFloatingActionButton`, `LargeExtendedFloatingActionButton` |
| FAB menu | `ToggleFloatingActionButton`, `FloatingActionButtonMenu`, `FloatingActionButtonMenuItem` |
| Button groups | `ButtonGroup`, `ButtonGroupItem` |
| Segmented buttons | `SingleChoiceSegmentedButtonRow`, `MultiChoiceSegmentedButtonRow`, `SegmentedButton` |
| Split buttons | `SplitButtonLayout`, `SplitButtonLeadingButton`, `SplitButtonTrailingButton` |
| Badges | `Badge`, `BadgedBox` |
| Loading indicator | `LoadingIndicator`, `ContainedLoadingIndicator` |
| Progress indicators | `CircularProgressIndicator`, `LinearProgressIndicator`, `CircularWavyProgressIndicator`, `LinearWavyProgressIndicator` |
| Snackbar | `SnackbarHost`, `Snackbar` |
| Tooltips | `TooltipBox`, `PlainTooltip`, `RichTooltip` |
| Cards | `Card`, `ElevatedCard`, `OutlinedCard` |
| Carousel | `HorizontalMultiBrowseCarousel`, `HorizontalUncontainedCarousel`, `HorizontalCenteredHeroCarousel` |
| Dialogs | `AlertDialog`, `BasicAlertDialog` |
| Divider | `HorizontalDivider`, `VerticalDivider` |
| Lists | `ListItem` |
| Bottom sheets | `ModalBottomSheet`, `BottomSheetScaffold` |
| Side sheets | `StandardSideSheet`, `ModalSideSheet` |
| Checkbox | `Checkbox`, `TriStateCheckbox` |
| Chips | `AssistChip`, `ElevatedAssistChip`, `FilterChip`, `ElevatedFilterChip`, `SuggestionChip`, `ElevatedSuggestionChip`, `InputChip` |
| Date pickers | `DatePicker`, `DateRangePicker`, `DatePickerDialog` |
| Menus | `DropdownMenu`, `DropdownMenuItem`, `DropdownMenuGroup`, `DropdownMenuLabel`, `ExposedDropdownMenuBox` |
| Radio button | `RadioButton` |
| Sliders | `Slider`, `VerticalSlider`, `RangeSlider` |
| Switch | `Switch` |
| Time pickers | `TimePicker`, `TimeInput`, `TimePickerDialog` |
| Text fields | `SecureTextField`, `OutlinedSecureTextField`, `TextField`, `OutlinedTextField` |
| App bars | `TopAppBar`, `CenterAlignedTopAppBar`, `MediumTopAppBar`, `LargeTopAppBar`, `MediumFlexibleTopAppBar`, `LargeFlexibleTopAppBar`, `BottomAppBar` |
| Navigation bar | `ShortNavigationBar`, `ShortNavigationBarItem`, `NavigationBar`, `NavigationBarItem` |
| Navigation drawer | `ModalNavigationDrawer`, `DismissibleNavigationDrawer`, `PermanentNavigationDrawer`, `ModalDrawerSheet`, `DismissibleDrawerSheet`, `PermanentDrawerSheet`, `NavigationDrawerItem` |
| Navigation rail | `NavigationRail`, `NavigationRailItem`, `WideNavigationRail`, `WideNavigationRailItem`, `ModalWideNavigationRail` |
| Search | `SearchBar`, `DockedSearchBar`, `TopSearchBar`, `ExpandedFullScreenSearchBar`, `ExpandedFullScreenContainedSearchBar`, `ExpandedDockedSearchBar`, `ExpandedDockedSearchBarWithGap` |
| Tabs | `PrimaryTabRow`, `SecondaryTabRow`, `PrimaryScrollableTabRow`, `SecondaryScrollableTabRow`, `Tab`, `LeadingIconTab` |
| Toolbars | `HorizontalFloatingToolbar`, `VerticalFloatingToolbar` |

布局工厂包括 `Box`、`Row`、`Column`、`LazyColumn`、`LazyRow`、`LazyVerticalGrid`、`LazyHorizontalGrid`、`Spacer`、`Surface`、`Scaffold`；内容基础包括 `Text`、`Icon`、`Image`。

## 插槽与 Modifier

插槽接收普通 Widget：`Button({content: Text('确定'), onClick})`；`TextField({value, onValueChange, label: Text('名称')})`；`Card({content})`；`AlertDialog({onDismissRequest, confirmButton, title, text})`。Scaffold 接收 content、topBar、bottomBar、floatingActionButton 和 snackbarHost，内容 Insets 只消费一次。SDK 自动分配包含插槽名的稳定路径；插槽中的自定义 StatefulWidget 具有独立生命周期。

`Modifier` 不可变且有序，数字为 dp：`Modifier.fillMaxWidth().padding(16).height(240)`。支持 width/height/size、widthIn/heightIn、fillMaxWidth/Height/Size、padding、weight、align、offset、aspectRatio、background、border、clip、alpha、verticalScroll/horizontalScroll、semantics 与 carouselMask。`weight` 仅用于有界 Row/Column 的直接子项；`align` 需要布局作用域，`carouselMask` 需要 Carousel。懒布局自带滚动，不要嵌套于同轴无限滚动容器。

颜色为宿主 ColorScheme 角色（包括 surfaceContainer 和 fixed 角色），或 `#RRGGBB` / `#RRGGBBAA`。排版提供完整的 15 个 M3 typography 角色。形状包括 none、extraSmall、small、medium、large、largeIncreased、extraLarge、extraLargeIncreased、extraExtraLarge、full。各组件只接受其原生 API 支持的样式参数；colors 的键对应原生颜色类参数，错误的字段不会静默忽略。

普通按钮、图标按钮和三种 Card 只覆盖 `colors.containerColor` 时，文字自动使用该主题背景对应的内容色，例如 `secondary/onSecondary`、`surfaceVariant/onSurfaceVariant`。显式 `contentColor` 优先；无法匹配主题背景的自定义颜色沿用按钮默认内容色，需由插件指定合适的文字色。普通切换按钮与图标切换按钮的选中态同样配对 `checkedContainerColor/checkedContentColor`。禁用颜色独立配置。普通按钮与切换按钮设置 `size` 后，默认垂直内边距会在高度不足时让出内容空间，因此 `size: 'large'` 配合 `Modifier.height(56)` 仍能显示文字；显式 `contentPadding` 按原值应用。

列表支持一至三行静态内容，以及原生点击、长按、选择和勾选变体；交互变体可分别覆盖普通、选择、按压、焦点、悬停和拖拽形状。菜单支持标准、选择、勾选、支撑文本和带标签的分组；分组位置决定原生连接形状。波浪进度条提供确定/不确定进度、幅度、波长和速度。时间对话框接收标题、确认/取消与输入模式切换插槽。

`ButtonGroup` 默认支持按压扩展与溢出菜单，必须提供 `overflowIndicator`；`connected: true` 使用原生连接 ToggleButton 形状，不接受溢出插槽或扩展比例。当前 Material3 alpha 的溢出测量会在非零最小宽度下抛错，渲染器在保留外层宽度约束的同时为原生测量解除最小宽度。

## 状态与命令

控制器保存在 Widget 实例字段，不在 build 中反复构造，也不在两个原生节点间共享：

```ts
private drawer = new DrawerState();
private snackbar = new SnackbarHostState();
// build:
ModalNavigationDrawer({controller: this.drawer, drawerContent, content});
// 用户事件：
await this.drawer.open();
const result = await this.snackbar.showSnackbar('已保存', {actionLabel: '撤销'});
```

控制器的 `state` 是已确认的原生状态，`onChange` 可订阅变化。Drawer 支持 open/close；Sheet 支持 show/hide/expand/partialExpand（Side sheet 没有部分展开）；Search 支持 expand/collapse；Tooltip 支持 show/dismiss；Snackbar 支持异步 showSnackbar/dismiss；Carousel 和懒布局支持立即/动画滚动；日期支持选择、显示月份和输入/日历模式；时间支持 setTime。命令 Promise 只在原生操作完成后确认，异步 Snackbar 返回 actionPerformed 或 dismissed。

每个组件命令队列最多 16 项。快照保存已确认状态，命令不重放；被覆盖页面和已销毁页面的待完成命令会被拒绝。滚动状态在停止滚动后回传，不跨 QuickJS 桥逐帧传输偏移。组件拥有原生焦点、键盘、手势、Ripple、状态层与语义。

## 边界与验证

UI JSON 最大 512 KiB、2000 节点、深度 32（命名插槽计入限制）；Modifier 最多 64 项。严格校验组件、属性、插槽、原生作用域、范围、资源路径和控制器命令。图片仅使用包内 PNG/JPEG/WebP。

对话框、菜单（含按钮组溢出菜单）、Tooltip、展开搜索和模态面板均由插件页面内的浮层承载。浮层内容、阴影、遮罩及点击拦截不得超出插件页面；页面变窄或缩放时重新约束尺寸与锚点位置。关闭页面会移除其全部浮层，嵌套浮层按最上层优先返回。

SDK 图库保留分类目录，每个分类页通过懒列表连续展示所有工厂和样式变体；按钮的五种尺寸、图标按钮的三种宽度、分体按钮的四种样式及支持的启用／禁用状态同时列出。每个示例有独立状态与控制器，源码展开不会替换组件展示。

「图标图库」在同一滚动页展示全部 4,306 个内置名称（4,299 个官方 Material Symbols 与 7 个便捷名称）及演示包内的图标资源，标注 `Icon` 使用的名称或路径。SDK 导出只读的 `BUILTIN_ICONS` 和 `BuiltinIconName`；图库通过页面上下文宽度调整网格列数，每个内置图标同时显示 Outlined、Rounded、Sharp 的轮廓及填充字形；支持名称搜索，点击字形查看单个 `Icon` 的代码。通过 `Icon(name, {style, filled})` 使用对应字形，字体离线分发。图库的 `LazyVerticalGrid` 使用 `iconNames` 和 `onIconClick`，宿主仅创建可见单元，不展开数万棵 SDK 子树；清单仍受 512 KiB 大小限制，包内图标继续校验资源路径。真实渲染测试核对全量清单、字形覆盖与实际滚动。

「布局」页连续展示全部 10 个布局工厂，包含层叠、横向／纵向排列、权重、间距、四种可独立滚动的懒列表／网格、Surface 及 Scaffold 插槽与交互。代码入口位于各 Widget 标题旁，只展示当前 Widget 的必要状态、事件、控制器与构建代码；展开保留全部示例和独立状态，不显示整页文件；工具箱入口的页面图标优先于插件顶层图标，未指定页面图标时继承插件图标。

宿主保留系统返回和 Esc：关闭最上层浮层，再退插件内部页面栈，最后退出插件；`navigator.exit()` 可显式退出。插件负责自己的顶栏和返回按钮。安装、启用、运行和开发配对统一校验 `apiVersion: 1`，其他编号直接拒绝；不按历史编号识别、自动停用或迁移已存储插件。旧 UI 结构直接由当前严格协议拒绝。

开发与平台要求见[插件开发指南](plugin-development.md)。iOS/macOS 需要对应平台环境验证；Linux 上的 JVM/Android/Web 编译不能替代 Apple 平台验收。
