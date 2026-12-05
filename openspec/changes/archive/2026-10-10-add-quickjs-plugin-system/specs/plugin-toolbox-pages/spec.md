## Purpose

定义插件在工具箱中贡献页面的方式，以及声明式 UI 协议 v1：插件提交组件树，宿主按应用 Material 3 主题渲染，用户交互以事件形式回传给插件。整个过程不使用 WebView，也不执行插件提供的原生界面代码。

## ADDED Requirements

### Requirement: 工具箱页面入口

插件可以在清单 `contributes.toolboxPages` 中声明页面，每个页面包含 `id`、`title` 与可选的 `icon`。`title` MUST 为非空白字符串，不接受本地化对象；宿主直接显示该标题。

入口规则：
- 系统 SHALL 在工具箱中显示“插件”入口。
- 已启用插件声明的每个页面，SHALL 在官方入口之后显示为独立入口，按插件名称和页面声明顺序排列。
- 插件被停用、卸载或运行环境不可用时，对应入口 SHALL 消失。

页面导航规则：
- 打开页面后，系统 SHALL 显示带页面标题和返回按钮的页面。
- 同一插件的同一页面 SHALL 不在导航栈中重复叠加。

#### Scenario: 插件页面出现在工具箱
- **WHEN** 用户安装并启用一个声明了页面 `main` 的插件
- **THEN** 工具箱在官方入口之后出现该页面的入口

#### Scenario: 停用后入口消失
- **WHEN** 用户停用该插件
- **THEN** 工具箱中不再显示该插件的页面入口

### Requirement: 声明式组件树

插件 SHALL 通过 `ui.render(pageId, tree)` 提交页面的完整组件树，每次提交都替换上一次的内容。

组件树支持以下节点类型：`column`、`row`、`scroll`、`list`、`card`、`spacer`、`divider`、`text`、`icon`、`image`（仅限插件包内的 PNG、JPEG、WebP 资源）、`progress`、`button`、`iconButton`、`listItem`、`textField`、`switch`、`checkbox`。节点可带 `key`，用于保持列表项与输入状态。

样式限制：
- 样式 SHALL 仅限宿主定义的令牌：间距档位、对齐方式、排版等级、主题颜色角色、按钮风格。
- 系统 SHALL 不接受任意颜色值、尺寸像素值或字体。

校验规则：
- 超过 2000 个节点、嵌套深度超过 32、序列化超过 512 KiB、类型未知或属性非法的树，SHALL 被拒绝。
- 被拒绝时保留上一次的有效内容，并在插件日志中记录原因。

#### Scenario: 渲染组件树
- **WHEN** 插件提交包含标题文本、一个输入框和一个主按钮的 `column`
- **THEN** 页面按应用当前主题（含深色模式）显示这三个组件

#### Scenario: 非法树保留旧内容
- **WHEN** 插件提交包含未知节点类型 `webview` 的树
- **THEN** 页面保持上一次的内容，插件日志记录校验错误

### Requirement: 事件往返

组件的交互属性（如 `onClick`、`onChange`、`onToggle`）SHALL 由插件以函数的形式提供。用户交互时，系统 SHALL 把事件投递给插件，并调用对应函数：
- `textField` 事件携带当前文本；
- `switch` 与 `checkbox` 事件携带新状态；
- 列表项事件携带其 `key`。

`textField` 的文本 SHALL 在宿主本地即时更新，不等待插件重新渲染。插件重新渲染时提供的 `value` 与本地文本不同，则以插件提供的值为准。

#### Scenario: 点击按钮更新页面
- **WHEN** 用户点击按钮，插件在处理函数中更新计数并重新渲染
- **THEN** 页面显示新的计数

#### Scenario: 输入不卡顿
- **WHEN** 用户在插件页面的输入框中连续输入
- **THEN** 输入内容即时显示，插件收到对应的变更事件

### Requirement: 页面生命周期与状态

系统 SHALL 向插件投递页面的 `pageOpen` 与 `pageClose` 事件，并在页面上显示以下状态：
- 插件启动中：显示加载指示；
- 插件未提交内容：显示空白提示；
- 插件实例被终止：显示错误与“重新加载”按钮；
- 插件被停用：显示已停用提示。

插件 SHALL 能通过 `ui.toast(message)` 在当前页面显示短暂提示。

#### Scenario: 实例崩溃后重新加载
- **WHEN** 页面显示期间插件实例因超时被终止
- **THEN** 页面显示错误与“重新加载”按钮，点击后插件重新启动并再次渲染
