## Purpose

定义插件作者使用 TypeScript Widget 编写可组合、可交互和可响应窗口变化的页面的公开契约，使页面状态、生命周期、事件绑定和刷新由 SDK 管理，并规定唯一 Widget 页面协议、宿主主题与资源边界。

## Requirements

### Requirement: 开发页直接提供项目配对

宿主插件开发页 SHALL 直接显示配对表单和已配对项目，不显示开发模式开关。进入页面 SHALL 准备开发连接并恢复已有可信项目；一次性链接仅填入表单，新项目 SHALL 由用户点击配对并审批权限后执行。存储不可用时 SHALL 保留表单和错误反馈，但禁止配对。

#### Scenario: 首次进入开发页
- **WHEN** 用户打开插件开发页且尚未配对任何项目
- **THEN** 直接显示一次性链接输入框与配对按钮，用户无需先开启开发模式

#### Scenario: 开发存储不可用
- **WHEN** 插件开发页收到存储不可用原因
- **THEN** 展示该原因与配对表单，输入与配对按钮禁用，不发送配对请求

### Requirement: 插件内部页面导航

BuildContext SHALL 提供 pageId、JSON arguments 及 navigator.push/pop/canPop。push SHALL 打开同一插件配置声明的 Widget 页面并返回结果 Promise；pop SHALL 返回 JSON 结果，未提供结果和宿主返回 SHALL 解出 null。每个入口 SHALL 维护独立栈，同一页面多次入栈 SHALL 使用独立实例。栈 SHALL 限制为 16 层，参数和结果各限制为 16 KiB 有限普通 JSON。未知页面、隐藏页面操作、无效数据或超限 SHALL 被拒绝。新页面构建或首次树提交失败 SHALL 回退原页面。状态快照 SHALL 仅接受包含 pages、navigation 和 controllers 的完整格式 1 结构，每个页面 SHALL 存在对应导航记录；缺少字段或导航记录 SHALL 拒绝恢复，不提供历史格式兼容或迁移。

#### Scenario: 列表进入详情并返回结果
- **WHEN** 列表页 push 详情页并传入条目参数，详情页 pop 返回修改结果
- **THEN** 详情页获得参数，列表页收到结果并保留原 state、输入、光标和滚动位置，详情实例被释放

#### Scenario: 宿主返回与根页退出
- **WHEN** 用户使用顶栏或系统返回
- **THEN** 有内部上一页时退栈，根页时退出宿主插件页面；旧 generation 或旧栈项的返回事件不会再退一层

#### Scenario: 开发重载恢复页面栈
- **WHEN** 详情页显示期间保存新代码触发重载
- **THEN** 格式 1 快照恢复栈、参数及各栈项 state，移除的页面及其后续项被截断，未完成 Promise 不跨实例恢复

#### Scenario: 拒绝不完整快照
- **WHEN** 快照缺少 pages、navigation、controllers 或某个页面的导航记录
- **THEN** SDK 拒绝恢复，不补齐旧结构或迁移状态；宿主保留上一成功代码与页面并提示恢复失败

#### Scenario: 关闭整个入口
- **WHEN** 宿主关闭含内部页面栈的插件入口
- **THEN** 全部实例被释放，仍等待的 push 解出 null，旧异步操作不再提交页面

### Requirement: Widget 页面与自定义组件

SDK SHALL 提供 `Widget`、`StatelessWidget`、`StatefulWidget<S>` 和 `build(context)` 契约，以及具有类型提示的基础组件构造函数。一个默认导出的 Widget 类 SHALL 能作为配置中声明的页面入口；有状态页面 SHALL 能在一个类中声明 `state`、实现 `build()` 和调用 `setState()`，无需另写状态类、页面打开/关闭监听或 `ui.render()`。开发者 SHALL 能使用同样的 Widget 契约组合可复用的自定义组件。

#### Scenario: 一个类完成计数页面
- **WHEN** 开发者默认导出一个含计数状态、文本和按钮的有状态 Widget，并将该文件配置为页面入口
- **THEN** 宿主打开页面时自动挂载并渲染它，开发者无需手工注册页面监听或提交组件树

#### Scenario: 自定义组件组合
- **WHEN** 两个页面复用同一个自定义 Widget
- **THEN** 两个页面分别显示该组件，各有状态实例的状态互不串用

### Requirement: 自动状态更新与生命周期

`setState()` SHALL 接受同步状态修改并自动安排重建；同一轮事件处理内的多次修改 SHALL 合并提交最新状态。`build()` SHALL 是同步的页面描述，不负责执行网络、文件或存储副作用。SDK SHALL 提供初始化和释放生命周期；普通重建 SHALL 不重复初始化。页面关闭后，该页面已释放的状态实例 SHALL 不再重建或提交内容，异步处理错误 SHALL 能被诊断。

#### Scenario: 修改状态即刷新
- **WHEN** 按钮回调通过 `setState()` 将计数从 4 改为 5
- **THEN** 页面自动显示 5，无需调用渲染函数

#### Scenario: 多次修改合并
- **WHEN** 一个同步回调连续调用两次 `setState()`
- **THEN** SDK 以最终状态提交页面，不为每次修改分别提交完整树

#### Scenario: 关闭后异步结果返回
- **WHEN** 页面关闭后，它之前发起的异步操作返回并尝试更新页面
- **THEN** 已释放的页面不会重建，也不会覆盖其他页面

### Requirement: 稳定组件身份

公开 `key` SHALL 在同一父组件的子组件范围内唯一；不同父组件下的相同局部 key SHALL 合法。SDK SHALL 使用入口页面、栈项 id、目标页面、组件类型、父级身份和局部 key 或位置来区分状态实例。相同身份的组件重建 SHALL 保留状态；类型改变或节点移除 SHALL 释放对应状态。列表重排需要保持项目身份时，开发者 SHALL 能提供稳定 key。

#### Scenario: 两张卡片包含同名输入框
- **WHEN** 两张具有不同 key 的卡片各包含一个 key 为 `name` 的输入框
- **THEN** 两个输入框均能渲染且输入状态相互独立

#### Scenario: 有 key 的列表重排
- **WHEN** 列表项目按不同顺序重建，但项目类型及其 key 保持不变
- **THEN** 状态跟随原项目，而不是跟随原列表位置

### Requirement: Widget 布局协议

API v1 SHALL 使用当前 Material 3 工厂与命名插槽，以 `Box`、`Row`、`Column`、`Spacer`、`Surface`、`Scaffold` 组合页面，以有序 `Modifier` 表达逻辑尺寸、最小/最大尺寸、留白、对齐和剩余空间分配。`Modifier.weight` SHALL 只在具有有限主轴约束的 Row/Column 子项中使用。`LazyColumn`、`LazyRow`、`LazyVerticalGrid`、`LazyHorizontalGrid` SHALL 按可见范围渲染，但提交的总节点仍受既有树限额约束。页面 SHALL 自己声明滚动容器，宿主 SHALL 不强制把所有 Widget 页面包在滚动布局中。

#### Scenario: 剩余空间布局
- **WHEN** 有限高度页面包含固定标题和一个通过 Modifier.weight 分配空间的懒列表
- **THEN** 标题保持自身高度，列表使用剩余高度并可独立滚动

#### Scenario: 非法布局提供诊断
- **WHEN** 插件提交负尺寸、非有限数值、互相矛盾的尺寸约束，或在无界主轴中使用 Modifier.weight
- **THEN** 系统拒绝该布局并提供组件位置和原因，宿主继续响应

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

### Requirement: 交互与输入连续性

SDK SHALL 自动绑定函数形式的组件事件并捕获同步与异步异常。输入框 SHALL 即时显示用户输入；相同身份的组件重建和状态恢复式重载 SHALL 保留有效的输入、选择范围和滚动位置，除非插件明确提交不同的受控值。晚到的旧交互或旧渲染结果 SHALL 不覆盖更新的输入状态或调用新实例中的无关回调。

#### Scenario: 连续输入时更新其他组件
- **WHEN** 用户连续输入文本，同时页面计数或其他组件发生重建
- **THEN** 输入字符完整保留，光标不会因无关重建跳回开头

#### Scenario: 旧回调失效
- **WHEN** 旧页面实例的事件在新实例已经接管之后到达
- **THEN** 系统不会按复用的回调编号调用新实例中的其他处理函数

### Requirement: 唯一 Widget 开发模式与资源边界

宿主 SHALL 只安装和执行 API v1 的 Widget 插件，不支持手写 JSON 树开发模式。所有配置页面 SHALL 默认导出 SDK Widget 类并通过开发工具装配；SDK SHALL 管理页面生命周期、事件绑定和树提交。公开 API SHALL 不提供 ui.render 或页面打开/关闭监听；构建 SHALL 拒绝作者直接导入底层 folderspan 桥接模块。声明页面但缺少 Widget 状态钩子的运行实例 SHALL 被拒绝。已存不支持 API 版本的插件 SHALL 停用且不能重新启用，提示使用新 SDK 重新构建；其用户数据 SHALL 不主动删除。新模式 SHALL 遵守既有执行预算、内存、宿主调用、UI 节点/深度/大小限制和图片来源限制。

#### Scenario: 拒绝不支持的 API 版本
- **WHEN** 用户尝试安装 apiVersion 非 1 的插件，或启动已存不支持版本的插件
- **THEN** 宿主拒绝安装或执行，提示重新构建，原有用户数据保留

#### Scenario: 拒绝手写页面
- **WHEN** 作者默认导出 JSON 对象作为页面，或直接导入底层桥接提交树
- **THEN** 构建失败并说明页面必须使用 Widget SDK

#### Scenario: 未注册 Widget 的包
- **WHEN** API v1 包声明工具箱页面，但运行入口没有注册 Widget 状态钩子
- **THEN** 宿主拒绝该页面实例并给出 Widget 注册诊断
