## MODIFIED Requirements

### Requirement: 响应式上下文与主题

`build(context)` SHALL 提供宿主页面可用区域的逻辑宽高、主题模式和语言信息。`context.language` MUST 为已解析应用语言的完整标签，与公开 `i18n.locale` 一致，不能只取系统/浏览器语言或丢失脚本标签；语言 MUST 在首次构建前可用。窗口尺寸或相关上下文改变时，SDK SHALL 自动重建受影响页面，保留有效组件状态。基础组件 SHALL 默认继承宿主主题与无障碍语义；尺寸能力 SHALL 不取消现有图片来源、颜色角色和资源访问边界。

#### Scenario: 调整窗口宽度
- **WHEN** 一个根据页面宽度选择单列或多列布局的插件页面从窄窗口变为宽窗口
- **THEN** 页面自动切换布局，开发者无需监听平台窗口事件

#### Scenario: 切换深色模式
- **WHEN** 宿主切换为深色主题
- **THEN** 插件基础组件跟随主题更新，已有输入状态保持有效

#### Scenario: 首次构建具有正确语言
- **WHEN** 应用解析语言为 `zh-Hans` 并首次打开插件页面
- **THEN** 第一次有效构建中 `context.language` 和 `i18n.locale` 均为 `zh-Hans`，页面无需等待第二次构建才能翻译

#### Scenario: 语言切换保留交互状态
- **WHEN** 用户在有 StatefulWidget 状态、控制器和内部导航的页面上切换应用语言
- **THEN** SDK 自动以新完整标签重建打开页面，保留有效状态和宿主输入，不重复初始化或释放组件
