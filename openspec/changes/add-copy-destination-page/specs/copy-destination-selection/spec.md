# Spec Delta

## Purpose

让用户在独立页面中查找本机、设备和网络的可写位置，并查看原生分享的只读原因，将同一批文件复制到多个明确目录。页面提供搜索、类型过滤、分组折叠和持续保留的选择，并在不同窗口尺寸、双屏布局及多个独立窗口中保持操作与任务归属一致。

## ADDED Requirements

### Requirement: Copy destinations open as an independent page
系统 SHALL 从单个条目和批量菜单中“复制”右侧的箭头进入独立的“复制到”页面，并固定本次来源文件选择。点击“复制”文字 SHALL 保留原有普通复制、粘贴行为。页面 SHALL 提供返回操作，未提交时返回不创建复制任务。

#### Scenario: Open from a single item
- **WHEN** 用户点击某文件或文件夹“复制”右侧的箭头
- **THEN** 应用进入以该条目为来源的独立页面，而非目标选择弹窗
- **AND** 页面显示本次来源数量

#### Scenario: Open from batch selection
- **WHEN** 用户从批量菜单的复制箭头进入页面
- **THEN** 本次来源固定为进入时选中的条目，后续其他页面或窗口的选择变化不替换它们

#### Scenario: Keep ordinary copy
- **WHEN** 用户点击菜单中的“复制”文字
- **THEN** 原有待粘贴流程执行，不进入目标页面

### Requirement: Destination discovery covers writable endpoint types
页面 SHALL 汇总本机、设备、原生分享和网络中的目录，并以实际连接、授权范围、目录可访问性和复制写入能力判断是否可选。原生分享 SHALL 保持只读，显示具体原因且不能作为复制目标；其可读内容仍能作为复制来源。已知只读、离线、失权或当前来源组合不受支持的目标 SHALL 显示具体原因且不能新增到有效选择；已选目标失效时 SHALL 保留可移除的失效项，不自动替换目标。

#### Scenario: Mix destination types
- **WHEN** 当前存在可写的本机目录、设备目录和网络目录，以及有效的原生分享目录
- **THEN** 用户能在对应类型分组中找到并同时选择本机、设备和网络目录，原生分享目录显示只读原因且不能选择

#### Scenario: Legacy or read-only share
- **WHEN** 当前目标属于原生分享会话，包括缺失写能力字段的旧会话
- **THEN** 它不能作为复制目标，页面说明只读或不支持写入，不借用底层设备权限扩大授权

#### Scenario: Selected destination loses access
- **WHEN** 已选目标断开或写入授权被撤销
- **THEN** 已选列表标记该目标失效并保留移除入口，提交不能悄悄跳过或改投其他目标

### Requirement: Search and type filters preserve the full selection
页面 SHALL 提供搜索框和类型筛选，搜索匹配目标名称、连接名称与已知目标路径，类型筛选支持本机、设备、分享、网络的组合。搜索与类型条件 SHALL 同时生效，清除类型选择表示全部类型。筛选 SHALL 只改变可见结果，不移除已选目标；底部数量和查看已选 SHALL 始终反映全部选择。

#### Scenario: Search across types
- **WHEN** 用户输入名称或路径片段并限制为设备和网络类型
- **THEN** 仅这两类中匹配的目标可见，文本匹配忽略大小写
- **AND** 不为搜索遍历所有远端目录或文件内容

#### Scenario: Selected targets become filtered out
- **WHEN** 已选目标不再满足当前搜索或类型条件
- **THEN** 它仍保留在已选列表和总数量中，清除条件后恢复勾选显示

### Requirement: Collapse controls apply only to type groups
搜索框下方的工具行 SHALL 包含类型筛选和全部折叠/展开。每个类型分组 SHALL 能独立折叠并显示匹配数量与已选数量；折叠 SHALL 只隐藏组内目标，不改变选择。目录浏览 SHALL 使用独立的目录选择页面，不在目标行内展开目录树。

#### Scenario: Collapse a selected group
- **WHEN** 用户折叠包含已选目标的设备分组
- **THEN** 组内行被隐藏，组头和底部仍反映已选数量

#### Scenario: Search with collapsed groups
- **WHEN** 搜索或类型筛选变化时某分组已折叠
- **THEN** 该组保持折叠并更新匹配数量，用户可通过组头或全部展开查看结果

#### Scenario: Choose a subdirectory
- **WHEN** 用户点击目标行的“选择目录”
- **THEN** 进入该目标的目录选择页面，目标行不会变成可展开的目录树

### Requirement: Users select concrete independent destination directories
页面 SHALL 按具体目录支持跨类型多选及同一连接上的多个不同目录。未解析为有效目录的连接占位项 SHALL 先要求选择目录。相同位置经不同入口出现时 SHALL 视为一个目标；选中同一连接的父子重叠目标 SHALL 被拒绝并说明冲突，已有有效选择保持不变。

#### Scenario: Two directories on one device
- **WHEN** 用户选择同一设备上两个互不嵌套的可写目录
- **THEN** 两个目录都能加入选择，底部按两个位置计数

#### Scenario: Duplicate alias or nested destination
- **WHEN** 用户再次选择同一位置的别名，或选择与已选目录嵌套的目标
- **THEN** 相同位置不重复计数，嵌套位置说明冲突且不加入重复复制计划

### Requirement: Directory navigation preserves the destination draft
目录选择 SHALL 允许在授权范围内浏览并选择目录，禁止将普通文件作为目标。返回、取消目录选择或完成选择后，目标页面 SHALL 保留来源、已有选择、搜索、类型条件、分组状态和列表滚动位置。重复选择目录 SHALL 能追加新目标，不能隐式替换已选的其他位置。

#### Scenario: Return after choosing a directory
- **WHEN** 用户在设备目录选择页选定一个新目录后返回
- **THEN** 新目录加入相应分组，原有选择与页面浏览状态恢复

#### Scenario: Cancel directory browsing
- **WHEN** 用户在目录选择页执行返回或取消
- **THEN** 不新增或移除目标，返回此前的目标页面状态

### Requirement: More locations resolve to actual authorized destinations
页面 SHALL 提供“更多”或“选择其他位置”入口，接入平台已支持的目录选择能力。该入口 SHALL 返回明确的来源身份和具体可写目录并加入所属类型分组，不成为没有来源身份的第五种复制协议。平台不支持该能力或未授予访问时 SHALL 说明原因。

#### Scenario: Add another local directory
- **WHEN** 用户通过更多位置入口授予一个本机目录的访问权限
- **THEN** 目录在本机分组中出现，并经过与其他目标相同的校验和去重

#### Scenario: Cancel or deny a location grant
- **WHEN** 用户取消目录选择或拒绝授权
- **THEN** 原有来源及已选目标保持不变，不添加虚假路径

### Requirement: Destination selection has no remaining-space feature
该页面及其目标目录选择视图 SHALL NOT 展示剩余空间、容量占比、容量未知标签或提供空间筛选、排序和推荐，也 SHALL NOT 为此发起容量探测。未提供容量信息 SHALL NOT 成为不可选原因。现有传输层的实际写入失败和磁盘空间保护 SHALL 保留。

#### Scenario: Endpoint cannot report capacity
- **WHEN** 一个已授权可写目标无法返回剩余空间
- **THEN** 用户仍能正常选择它，界面中没有容量栏目、未知容量提示或空间筛选控件

#### Scenario: Storage fills during copying
- **WHEN** 已受理任务写入时目标返回空间不足错误
- **THEN** 任务保留实际失败结果和已有清理规则，页面不事先承诺空间充足

### Requirement: Submission actions remain visible and explain admission failures
页面 SHALL 固定显示已选位置总数、查看已选以及“复制到 N 个位置”。无有效目标或正在受理时 SHALL 禁用重复提交。提交前 SHALL 校验完整来源和目标选择；校验失败保留页面并定位原因，全部任务受理成功后返回来源页面，独立复制窗口则结束本次选择流程。受理结果 SHALL 与复制完成结果区分。

#### Scenario: Invalid destination before submission
- **WHEN** 用户提交时一个已选目标已失效
- **THEN** 本次校验不启动新的复制，页面保留全部选择并标明需处理的目标

#### Scenario: Successful admission
- **WHEN** 全部目标通过校验并成功登记到任务系统
- **THEN** 当前选择流程结束，任务可在任务页查看，反馈说明已提交而非已复制完成

#### Scenario: Only some targets are admitted
- **WHEN** 校验通过后任务登记阶段发生部分失败
- **THEN** 页面区分已受理目标和未受理目标，保留已受理任务身份，后续提交只处理未受理项

### Requirement: Destination states distinguish absence filtering and failure
页面 SHALL 区分加载、没有配置目标、搜索无匹配、已知目标均不可写以及加载失败，并为可恢复错误提供重试。单个目标的失败或缓慢探测 SHALL 不阻止其他已确认目标展示和选择；刷新 SHALL 不清空搜索和选择。

#### Scenario: No configured remote endpoints
- **WHEN** 没有设备、分享或网络配置
- **THEN** 页面仍展示实际可用的本机目录和更多位置入口，不报告已配置目标全部离线

#### Scenario: One endpoint fails to load
- **WHEN** 某网络连接超时而其他目标已加载
- **THEN** 其他目标保持可用，失败连接显示局部原因和重试入口

### Requirement: Layout adapts to window sizes and separating screens
页面 SHALL 在五档窗口宽度、矮窗口及双屏/折叠间隔下保持可操作。紧凑窗口使用单栏，较宽窗口使用目标列表与已选位置摘要双栏；目标行保持行式结构。标题、搜索与工具行、提交操作 SHALL 可达，仅对应内容区域滚动。窗口尺寸或分隔区域变化 SHALL 保留来源、选择、筛选和导航状态。

#### Scenario: Compact or short window
- **WHEN** 页面处于 360×800 或 640×360 的逻辑窗口
- **THEN** 搜索、分组列表和提交操作均可访问，长列表滚动，控件不因固定高度被裁切

#### Scenario: Wide and dual-screen layouts
- **WHEN** 页面处于 720×900、1024×768、1366×900 或 1600×900 的逻辑窗口，或存在分隔屏幕的接缝
- **THEN** 列表与已选摘要利用可用面板，操作不落入接缝或铰链区域，选择结果与紧凑布局一致

#### Scenario: Resize without restarting the selection
- **WHEN** 用户缩放窗口、切换分屏或改变折叠形态
- **THEN** 页面重新布局而不重新建立复制来源或丢失已选目标

### Requirement: Independent copy windows isolate drafts and navigation
桌面宿主 SHALL 提供将本次来源在新复制窗口中打开的操作，并允许多个复制窗口同时位于不同显示器。新窗口 SHALL 使用相同来源快照初始化独立的未选目标草稿；每个窗口的来源、目录导航、搜索、过滤、分组状态和选择 SHALL 相互隔离。能力不足的宿主 SHALL 不显示无法工作的窗口操作。

#### Scenario: Two copy windows on different monitors
- **WHEN** 用户在两个显示器各打开一个复制目标窗口并选择不同目标
- **THEN** 任一窗口的选择、搜索和目录返回不改变另一窗口，提交各自使用所属窗口的来源和目标

#### Scenario: Open another window from an existing draft
- **WHEN** 用户从已有目标页面选择在新窗口打开
- **THEN** 新窗口来源相同但目标初始未选，原窗口草稿保持不变，且该操作本身不提交任务

#### Scenario: Independent host instances
- **WHEN** 浏览器标签页或操作系统提供的独立应用窗口分别开始一次复制选择
- **THEN** 各实例的临时草稿不互相覆盖；它们仅能使用各自当前运行时和权限范围内的目标

### Requirement: Monitor changes and window closing preserve ownership
桌面复制窗口在不同缩放比例的显示器之间移动或显示器断开后，SHALL 更新自身尺寸、缩放和可见位置而不影响其他窗口。关闭一个复制窗口 SHALL 只释放该窗口未提交草稿及其浏览请求，不取消已受理任务、不关闭其他窗口，也不在仍有窗口时退出应用；应用明确退出时沿用原有任务退出策略。

#### Scenario: Move between monitors with different scale factors
- **WHEN** 用户将复制窗口从一个显示器移动到缩放比例不同的显示器
- **THEN** 该窗口文字、触控区域和布局按新窗口能力更新，其来源、选择和导航保持有效

#### Scenario: Close a copy window while tasks run
- **WHEN** 某窗口的复制已受理，用户随后关闭该窗口且应用仍运行
- **THEN** 复制任务继续由任务系统管理，其他窗口保持打开且不继承被关闭窗口的草稿

#### Scenario: A monitor is removed
- **WHEN** 承载复制窗口的显示器断开
- **THEN** 窗口恢复到剩余显示器的可见区域，并保持选择状态

### Requirement: Selection supports accessible input and localization
页面 SHALL 提供本地化的名称、不可用原因、已选数量和按钮文案，并支持键盘、指针及触摸操作。分组标题、折叠状态、多选状态和图标操作 SHALL 具备明确的可访问语义；宽屏和紧凑布局 SHALL 使用一致的选择规则。

#### Scenario: Keyboard selection and group control
- **WHEN** 用户只用键盘搜索、过滤、折叠分组和勾选目标
- **THEN** 焦点可见且能完成选择与提交，读取辅助技术能获知分组和选中状态

#### Scenario: Long labels and larger text
- **WHEN** 目标名称较长、界面使用英文或系统放大字体
- **THEN** 目标身份和路径可辨认，选择目录与提交操作不被遮挡
