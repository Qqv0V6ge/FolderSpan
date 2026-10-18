# 插件市场目录视觉验收

final result: passed

## 对照与范围

- 设计源：`openspec/changes/add-plugin-marketplace/design-assets/app-store-catalog-selected.png`，用户选择的本轮第 1 张。
- 源图为 1403×1121 px，归一为 812×648 px；实现使用真实 Compose Skiko 离屏场景，812×648 dp，density=1、fontScale=1。此处不是 CSS 页面，没有浏览器缩放或设备外框。
- 实现入口：`MarketplaceCatalogContent`。浅色中文、目录成功状态、六条测试数据；选图中的示例内容仅用于测试，不加入生产目录。
- 完整对照：`proMain/build/reports/marketplace-design/pass1-comparison-812x648.png`，左为设计源、右为首轮实现。
- 首轮截图：`proMain/build/reports/marketplace-design/pass1-catalog-812x648-light.png`。
- 这是现有 Compose Multiplatform 页面改版，不是新建 Web 原型。离屏截图和语义交互用于组件验证，不替代浏览器、桌面原生窗口或移动端实机验收。

## 首轮问题

1. **P2，标题层级偏弱**：大标题与条目名称比选图更细，名称字号偏小。调整本页标题字重和条目文字样式，保留现有字体。
2. **P2，行内垂直对齐**：名称/简介及价格靠近 80dp 图标顶部，选图为居中。使用现有 Material ListItem 的布局能力修正，窄列保留简介空间。
3. **P2，排序状态不清晰**：所有排序标签均为绿色。未选中标签应使用 onSurfaceVariant，当前项保留品牌色和指示线。
4. **P2，列表起点偏低**：排序后多余间隔将列表下推约 16dp。收紧该处间距，恢复三行目录节奏。
5. **P2，结果切换打断搜索**：新增回归实证 Content→Empty 后 `Focused=false`、光标回到起点。搜索头部改为同一 LazyGrid 中的固定 key，结果区域单独使用共享状态组件，避免输入框随结果重建；修复后的回归已通过。

## 必查表面

| 表面 | 最终结论 |
| --- | --- |
| 字体与排版 | 复用产品字体与平台回退；标题和条目采用 Bold，中文衬线回退已消除。名称最多两行、摘要最多两行，价格与正文居中；英文放大字体允许换行/省略，完整内容仍可从详情查看。 |
| 间距与布局 | 24dp 页边距、双列和 80dp 分类符号符合目标结构；排序后的多余间隙已消除。窄屏 16dp 页边距、64dp 图标与单列，短窗可滚动；标准 Material 行内间隔和 Tab 指示线宽度保留。 |
| 颜色与令牌 | 沿用 FolderSpan 深浅主题；浅色背景略带绿、交互主色与效果图有差异，属于产品主题约束。未选中排序使用 onSurfaceVariant，选中项保留品牌色和指示线。 |
| 图像与图标 | 列表接口没有插件 logo/封面字段，采用已有 Material 分类符号；不将效果图中六个示例品牌图标带入真实目录。标准图标无模糊或拉伸。 |
| 文案与内容 | 固定控件使用中英文资源；作者名称/简介原文保留，真实内容来自服务端。价格为展示标签，整行进入原详情。 |

## 验证与后续

- 首轮市场定向 JVM 测试通过；覆盖搜索、排序、平台、进入详情、账户、键盘、筛选与整数金额校验、错误和追加重试。
- 已检查浅色 812×648、720×800、640×360、英文 812×648、筛选弹窗和目录错误截图；其余尺寸与修复后的同视口对照继续验证。
- 首轮结果为 blocked；以上五项已修复，后续同视口复查证据见下文。
- 额外范围：保留真实详情/购买/下载流程。本轮不验证线上目录服务、支付、原生输入法或屏幕阅读器。

## 第二轮对照

- 完整证据：`proMain/build/reports/marketplace-design/pass2-comparison-812x648.png`；排序与第一行放大对照：`proMain/build/reports/marketplace-design/pass2-comparison-detail.png`。
- 已解决：标题层级、行内居中、未选排序颜色、列表起点。812dp 保持两列三行，360dp 为单列，宽度 1366/1600dp 分别三列/四列；短窗口和放大字体可滚动访问所有操作。
- 搜索焦点修复已通过 Content→Empty→Content→Loading→Content 回归，输入内容保留；本轮 18 项定向市场测试均通过。
- 新发现 **P2，中文字体回退不一致**：条目 `SemiBold` 在当前 JVM 字体环境回退为衬线中文，与页面标题及参考的无衬线样式不符。统一条目为页面标题相同的 Bold 字重，再捕获并对照。第二轮结果为 blocked。
- 已查看 360dp 英文 130% 字体、360dp 中文筛选、640×360 短窗筛选、目录错误、深色和大屏截图；筛选内容可滚动，关闭操作始终可达。英文放大字体允许标题换行和摘要省略，整行仍可进入完整详情。

## 最终对照与结论

- 最终实际截图：`proMain/build/reports/marketplace-design/catalog-812x648-light.png`。
- 完整对照：`proMain/build/reports/marketplace-design/comparison-812x648.png`；局部对照：`proMain/build/reports/marketplace-design/comparison-detail.png`。均将同视口源图放左侧、实际渲染放右侧，逐项检查后记录。
- 中文名称现为与页面标题一致的无衬线粗体，名称、摘要和价格居中排列。六条内容在 812×648 首屏完整可见，排序选中/未选中区分明确。
- 另复查最终 360dp 中文、360dp 英文 130% 字体及中文筛选截图。搜索提示限制单行并省略，完整可访问名称保留，避免放大字体把单行输入框撑成双行。
- 无未解决的 P0/P1/P2。可接受差异：沿用应用字体、深浅色主题与 Material 标准组件；API 未提供品牌图片，使用已有分类符号。图中底部“示例内容”仅为概念图标注，不加入产品；评分和版本仍在详情中查看。
- P3：若未来目录契约提供批准后的插件图标，可在该入口展示真实图片；本轮不为效果图虚构 API 或素材。

## 最终验证记录

- `:proMain:jvmTest --tests 'com.folderspan.pro.presentation.screen.marketplace.*'`：18 项通过，包含 11 项目录 Compose 测试、1 项列数边界测试及 6 项既有页面状态/ViewModel 测试。
- `:proMain:compileAndroidMain :proMain:compileKotlinJs :proMain:compileKotlinWasmJs`：通过；JVM 编译包含在上述测试中。
- 命令共同参数：`--no-daemon --no-configuration-cache --max-workers=2 --no-parallel '-Dorg.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g' -Pkotlin.compiler.execution.strategy=in-process`。第一次多目标构建遇到默认 2GiB 堆内存不足，临时提高本次命令内存后通过，没有修改项目构建配置。
- 尺寸：360×800、640×360、720×800、812×648、1024×768、1366×900、1600×900；另含 812dp 深色/英文、360dp 英文 130% 字体、筛选错误、目录错误和空态。
- 主路径：搜索、排序、平台、详情/账号事件、Tab/Enter、分类标签、免费/付费、非法金额/倒置区间、125/1200 整数分、筛选恢复/清除、空结果/加载切换保焦点、刷新/追加独立重试。
- 验证为 Compose 组件运行与语义交互，不存在浏览器控制台检查；没有运行新 Web 原型或持久服务器。真实线上 API、原生窗口、移动端输入法、屏幕阅读器与 iOS 编译未验证。

## 后续调整：底部筛选面板

- 用户提供原筛选弹窗截图 `/tmp/codex-clipboard-8fXQBB.png`，明确要求使用 BottomSheet。原图是修改前界面，不是需要复制居中位置的设计目标；本轮以底部展开、保留筛选行为及操作可达性验收。
- 将 AlertDialog 替换为 Material 3 ModalBottomSheet，使用现有版本的 SheetState API，初次直接展开，标准拖动手柄与遮罩关闭，按钮关闭带隐藏动画。筛选内容滚动，关闭按钮保持在底部。
- 修改前同视口截图：`proMain/build/reports/marketplace-design/before-bottomsheet-filters-812x648-light.png`；修改后：`proMain/build/reports/marketplace-design/filters-812x648-light.png`；并排对照：`proMain/build/reports/marketplace-design/comparison-bottomsheet-812x648.png`。两侧均为 812×648、density=1、浅色中文、价格区间 1.25–12.00；已共同打开检查。
- 已查看 `filters-360x800-chinese-font100-dark.png`、`filters-812x648-chinese-font100-light.png`、`filters-640x360-chinese-font100-light.png`、`filters-360x800-english-font130-light.png`。字体/颜色沿用 Material 主题，间距与圆角使用标准 Sheet，底部贴边、宽屏居中限宽，短窗内容滚动而关闭按钮保持可见；文案、金额与分类图标未改变。无未解决的 P0/P1/P2。
- 初次贴底断言测量了 Material 拖动位移前的外层节点：报告 y=0、height=682，实际 360×800 截图为 y=118 至 800。改用内部内容节点验证真实位置后，严格贴底与固定关闭位置断言通过；未通过改动布局或放宽公差迁就测试。
- 18 项市场定向测试通过，包括五组 Sheet 尺寸/语言/字体/主题、滚动后应用、无障碍关闭后重开、按钮关闭动画及既有筛选校验。JVM/Android/JS/Wasm 编译通过，本轮构建及其子进程已退出；未做真机输入法、系统返回手势或屏幕阅读器验收。
