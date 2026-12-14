---
name: folderspan-page-design
description: 用 FolderSpan 客户端的 Material 3 Expressive 风格设计、重构或评审 Compose Multiplatform 页面。适用于文件列表、设置表单、工具网格、任务进度、账号与插件等页面的布局、交互、视觉对齐和多窗口适配。仅适用于 FolderSpan 客户端及其工作树，不用于文档站、管理后台、Plugin Studio 或其他项目。
---

# FolderSpan 客户端页面设计

让用户能快速找到对象、判断当前状态、完成下一步。跨页面统一导航、排版、反馈和操作习惯，按任务选择内容结构。保留用户已指定的页面方向。

## 先看项目

- 从工作区进入本次指定的客户端仓库或工作树，以下源码路径都相对该仓库根目录。遵守适用的 `AGENTS.md`，阅读[页面设计规范](references/PAGE_DESIGN_GUIDELINES.md)。入口与规范冲突时以规范为准，用户明确要求优先。
- 查看目标页面、相邻页面、入口和 UI 状态。保留路由参数、权限、业务判断、已有测试标记与无障碍语义。界面重构不改变数据含义。
- 新建或重排页面、调整分栏或页面状态时，参照 `app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/design/PageDesignReference.kt` 的入口、模板和状态传递方式。复用前查找 `core/src/commonMain/kotlin/com/folderspan/ui/components/` 和 `app/shared/src/commonMain/kotlin/com/folderspan/ui/components/`，用项目代码图定位，再读对应源码确认签名。
- 颜色、字体、形状和动效跟随 `FolderSpanTheme`。主题定义在 `core/src/commonMain/kotlin/com/folderspan/ui/theme/`。窗口分级参考 `core/src/commonMain/kotlin/com/folderspan/utils/WindowUtils.kt`。

## 按任务选布局

先确定用户在看什么、最常比较哪些信息、下一步做什么。新页面或大幅改版先用简短草图比较窄窗和宽窗，检查是否有重复标题、空面板、被拉远的操作或与业务无关的装饰。局部修正只处理受影响的区域。

| 任务 | 窄窗 | 宽窗 |
| --- | --- | --- |
| 浏览文件、设备或历史记录 | 主信息和关键状态放首行，次要信息放第二行，点入详情后返回原位置 | 根据列表自身宽度对齐可比字段，需要核对单条记录时再分出详情 |
| 修改设置、填写表单 | 标签、输入、说明和错误靠近，键盘弹出时仍可提交 | 相关字段成组，独立分区可并列。保持阅读和焦点顺序，不为填空增加预览栏 |
| 查找工具、插件或媒体 | 突出图标、名称和可用状态，内容过长时优先保留名称 | 按容器宽度调整网格列数。只有存在真实预览、筛选或详情时才加辅助区域 |
| 跟踪传输、同步或下载 | 保留当前对象、进度、异常和当前可执行动作 | 对齐进度、速度、状态与行操作，按需展开原因或日志，避免频繁刷新导致行跳动 |

## 落地与复核

1. 让页面占满可用窗口。禁止用固定最大宽度居中整页。根据窗格可用空间重排内容，控件与其作用对象保持邻近。具体断点、间距和主题角色见规范第 3、4 节。
2. 仅在存在同级分区时使用紧凑的胶囊导航。选中项用柔和底色、字重和选中语义区分。列表、菜单、目录、说明和引用块均不加左侧或起始侧装饰竖线。强调一处业务信息，例如文件预览、同步进度或交易金额。没有关键数值时无需数字摘要。
3. 区分首次加载、空数据、已有内容刷新失败和追加失败。优先使用 core 的 `pagestate/PageState.kt`、`PageStateLayout.kt`、`PageAppend.kt`。加载、空态、错误和通用状态按需复用 `loading/Loading.kt`、`error/Error.kt`、`status/StatusWidget.kt`。
4. 在真实主题和目标语言下检查长内容、空态和关键操作。核对手机、短横窗、桌面与超宽窗的截图，检查可见边缘和操作反馈。新增布局判断或修复交互缺陷时补对应测试。按仓库要求验证，区分实测、预览和未验证平台。
5. 评审任务给出具体位置、影响和修正建议。实施任务说明实际改动、验证方式与限制。仓库内 Markdown 有变更时同步 `md_descriptions_paths.md`。

## 参考案例的边界

有 Pro 模块时，可在 `proMain/kotlin/com/folderspan/pro/presentation/screen/` 下查看 `marketplace/MarketplacePage.kt` 的状态标记与连续分组，以及 `account/AccountManagementPage.kt` 的列表重排、复制反馈和整行对齐。凭单缺口、虚线、金额特写只适合相应业务。普通版不依赖私有模块，其他页面不照搬交易字段、分栏比例或控件偏移量。
