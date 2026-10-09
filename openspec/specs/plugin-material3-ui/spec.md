# plugin-material3-ui Specification

## Purpose

为跨平台插件提供与 Material 3 原生组件一致的完整 UI 能力，插件作者能够配置页面、组件插槽、状态和事件，用户在所有受支持的平台获得一致的可访问交互。

## Requirements

### Requirement: Material 3 组件与变体
插件 UI SHALL 覆盖官网 36 类组件及 Expressive 变体，并使用对应组件默认值与主题令牌。

#### Scenario: 原生默认组件
- **WHEN** 插件未覆盖组件样式
- **THEN** 同平台相同主题、字体和密度下的尺寸、外观、动效及语义 MUST 与原生组件一致

### Requirement: 页面所有权与状态
插件 SHALL 控制 Scaffold 和导航插槽，并获得可读取、可操作的组件状态控制器。系统返回 SHALL 依次关闭浮层、返回插件页面、退出插件。

#### Scenario: 页面与浮层
- **WHEN** 用户关闭模态面板或返回页面
- **THEN** 焦点恢复、页面状态隔离和返回顺序 MUST 正确，页面内边距只消费一次

### Requirement: 唯一协议与严格校验
系统 SHALL 仅支持 apiVersion=1 的当前 Material 3 UI 协议，拒绝其他 API 编号和非法 UI，不提供旧 UI 兼容、历史版本自动停用或迁移。非法更新 SHALL 保留最后一次有效 UI，错误 SHALL 包含组件路径。

#### Scenario: 非法更新
- **WHEN** 更新包含无效插槽、控制器或超出资源限制
- **THEN** 更新 MUST 被拒绝，不影响当前有效页面或其他插件

### Requirement: 全部组件验证
交付 SHALL 包含完整图库、协议测试、原生对照测试和跨平台构建验证，不得以可渲染代替行为一致性验收。

#### Scenario: 完成验收
- **WHEN** 实现宣告完成
- **THEN** 全部变体 MUST 具有接口、渲染实现、示例和对应行为验证记录

### Requirement: 插件页面浮层边界
插件浮层的内容、阴影、遮罩与事件拦截 SHALL 限制在插件页面范围内，包括嵌套弹窗、菜单、Tooltip、展开搜索与模态面板。

#### Scenario: 页面缩放与外部宿主操作
- **WHEN** 浮层打开后页面变窄、滚动或缩放
- **THEN** 浮层 MUST 重新约束尺寸和锚点位置，页面外的宿主操作 MUST 保持可用

### Requirement: 图库同时展示全部样式
图库分类页 SHALL 连续展示分类内全部工厂、样式、尺寸及支持的启用／禁用状态，不使用顶部按钮切换示例。

#### Scenario: 同一分类内交互
- **WHEN** 用户打开一个分类并操作其中的示例
- **THEN** 全部变体 MUST 已在同一页面内排列，每个示例状态 MUST 独立，源码查看 MUST 不替换组件展示

### Requirement: 图库展示全部可用图标
图库 SHALL 在同一滚动页面直接展示宿主支持的全部内置图标及演示包内的图标资源，并为每个图案标注可用于 `Icon` 的名称或资源路径。SDK 的内置图标清单 SHALL 与宿主实际图标映射一致。

#### Scenario: 浏览全部图标
- **WHEN** 用户从目录进入图标图库并调整窗口宽度
- **THEN** 全部图标 MUST 保留在同一页面中，网格 MUST 按可用宽度重排，最后一个图标 MUST 可以滚动访问，无需按钮切换图标集合

### Requirement: 图库展示全部布局
图库 SHALL 在同一滚动页面直接展示全部布局工厂的实际效果及各 Widget 独立的使用代码，懒列表与懒网格 SHALL 在有限预览范围内独立滚动。

#### Scenario: 浏览布局及源码
- **WHEN** 用户打开布局页、滚动懒布局或展开源码
- **THEN** 全部布局 MUST 保留在同页，四种懒布局的最后一项 MUST 可访问，Scaffold 的操作 MUST 更新示例内容，代码 MUST 不替换布局示例或包含整页文件

### Requirement: 工具箱入口继承插件图标
正式安装及开发插件的工具箱入口 SHALL 优先使用页面图标，未指定页面图标时 SHALL 使用插件顶层图标；包内图片 SHALL 保留原色。

#### Scenario: 仅声明插件图标
- **WHEN** 插件声明顶层包内图标且工具箱页面未声明图标
- **THEN** 工具箱入口 MUST 显示插件自定义图标，页面显式指定图标时 MUST 覆盖顶层图标

### Requirement: 单个 Widget 代码
组件、布局和图标代码查看 SHALL 仅显示所选 Widget 的调用及必要状态、事件和控制器，不包含图库导航或其他组件的分支。

#### Scenario: 查看组件代码
- **WHEN** 用户查看 Button、Row 或某个 Icon 字形的代码
- **THEN** 代码 MUST 使用对应公开工厂，MUST 可通过 SDK 类型校验，其他演示效果及已有交互状态 MUST 保留

### Requirement: 全量离线 Material Symbols
SDK 与宿主 SHALL 接入固定官方修订中的全部 Material Symbols，并提供 Outlined、Rounded、Sharp 的轮廓和填充字形。

#### Scenario: 浏览与搜索全部图标
- **WHEN** 用户打开图标图库、搜索名称或点击某个字形
- **THEN** 所有字形及包内图标 MUST 在同一个可滚动页面可访问，搜索 MUST 过滤名称，代码 MUST 包含所选样式和填充参数，字体 MUST 可离线使用，图库 MUST 遵守既有树资源限制

### Requirement: UI 与 SDK 演示页面分离
演示插件 SHALL 提供独立的 UI 图库和 SDK 功能工具箱页面，保持现有 SDK 包与导入方式。UI 目录 SHALL 仅展示组件、布局与图标；SDK 目录 SHALL 展示生命周期、导航与宿主 API 教程。

#### Scenario: 切换入口与返回目录
- **WHEN** 用户分别进入两个页面、搜索、打开子页并返回
- **THEN** 每个目录 MUST 独立保留搜索和导航状态，子页 MUST 返回所属目录，搜索 MUST 不混入另一目录的内容
