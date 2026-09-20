## Purpose

定义无窗口 FolderSpan 与同版本、同宿主平台、同构建配置 Desktop GUI 的业务功能对等契约，使操作者能够通过 attached Web 完成全部适用业务操作，并在浏览器关闭后继续由 runtime 执行后台工作。明确平台交互替代、持久化归属和可重复验证的完成标准，避免仅展示入口而未接通实际能力。

## ADDED Requirements

### Requirement: GUI capability coverage is complete and traceable
系统 SHALL 以同版本、同宿主平台、同构建配置 Desktop GUI 中的页面、菜单动作、设置项及后台行为作为对等基线，逐项提供 headless 业务能力与 attached Web 入口。功能对照 SHALL 记录 GUI 入口、runtime 操作、Web 入口、状态/持久化归属、适用条件和验证证据。仅存在接口、按钮、模拟数据或编译成功 SHALL NOT 被视为功能已接通。未完成的业务能力 SHALL 保留为缺口，不得归入平台不适用项以宣称完成。

#### Scenario: Existing GUI action is assessed
- **WHEN** GUI 提供一个在当前宿主与构建配置下可用的业务动作
- **THEN** 对照表能定位其对应的 Web 操作和 runtime 结果
- **AND** 对等验收检查真实状态变化、失败反馈及适用的持久化行为

#### Scenario: Incomplete capability blocks parity completion
- **WHEN** 任一适用业务动作只有 Web 入口但没有有效 runtime 通路，或尚无验证证据
- **THEN** 该动作保持未完成状态
- **AND** 整体对等功能不能标记验收完成

### Requirement: File workflows preserve endpoint semantics
Attached Web SHALL 提供 GUI 已支持的 Local、Device、Share 和 Network 文件浏览、根目录、属性、筛选/排序、搜索、创建、重命名、复制、移动、删除、冲突选择及批量操作，并遵守各来源原有读写能力、权限、忽略规则和符号链接约束。源端点、目标端点和路径 SHALL 独立标识。浏览器选取或拖入文件 SHALL 显式导入选定的 runtime 端点；端点不可用 SHALL 返回错误而不是使用同名 Local 路径。

#### Scenario: Copy between two remote sources
- **WHEN** 用户从设备目录复制文件到已连接网盘，并选择 GUI 支持的冲突策略
- **THEN** runtime 从指定设备读取并写入指定网盘，按选择处理同名文件
- **AND** 两个端点的同名主机路径不受影响

#### Scenario: Read-only source cannot be changed
- **WHEN** 用户尝试修改只读分享中的文件
- **THEN** Web 按 GUI 的来源能力展示限制，runtime 同样拒绝越权写入

### Requirement: Content tools operate on runtime files
GUI 已提供的文件预览、图片缩略图、文本查看/编辑、编码与换行处理、内容搜索、文件分析及哈希 SHALL 能在 attached Web 对同一端点文件使用。读取 SHALL 支持有界范围或流式处理，编辑保存 SHALL 保留原有只读限制、来源变化检测、取消与安全替换行为。下载到浏览器与保存到 runtime SHALL 是明确区分的目标。

#### Scenario: Edit host file from Web
- **WHEN** 用户通过 Web 打开并修改 runtime 上的可写文本文件
- **THEN** 保存更新原端点文件，重新加载后显示已保存内容
- **AND** 文件在编辑期间被其他操作者改变时，系统按既有编辑安全规则提示冲突而非静默覆盖

#### Scenario: Inspect a large remote file
- **WHEN** 用户预览、搜索或计算大文件哈希
- **THEN** 系统按需读取或由 runtime 流式处理，并反馈进度和错误
- **AND** 不以将整个文件嵌入会话快照作为完成操作的条件

### Requirement: Network configurations are managed on the runtime
Attached Web SHALL 提供 GUI 已支持网盘协议的创建、测试、连接、断开、编辑、删除、保存开关和排序/固定等现有操作。主机密钥或证书确认 SHALL 能在 Web 明确决定，并绑定实际待处理请求。凭据 SHALL 由 runtime 持有；未编辑密码 SHALL 保持原值，清除密码 SHALL 是独立明确操作。临时连接与持久化配置 SHALL 保留各自原有生命周期。

#### Scenario: Persist and reuse a network drive
- **WHEN** 浏览器 A 创建并保存网盘，完成必要的信任确认和连接测试
- **THEN** 浏览器 B 能看到该条目且通过 runtime 访问它
- **AND** runtime 重启后保留已保存配置，而普通列表中不返回密码

#### Scenario: Delete or edit a drive
- **WHEN** 用户编辑非凭据字段或删除网盘
- **THEN** runtime 更新权威配置并让各浏览器获得一致结果
- **AND** 非凭据编辑不以空密码覆盖已有凭据，活动任务受到的影响遵循 GUI 规则

### Requirement: Personal file organization shares runtime state
书签、收藏、最近记录、已保存文件过滤规则与 GUI 中其他持久化文件组织配置 SHALL 在 runtime 管理。Web SHALL 支持各项原有的查看、打开、新增、修改、删除、排序或清理动作；书签 SHALL 保持 Local/Device/Network 作用域，收藏及最近记录 SHALL 保留端点身份。刷新浏览器 SHALL NOT 创建一份与 runtime 不同的业务记录。

#### Scenario: Scoped bookmark survives refresh
- **WHEN** 浏览器 A 为某个网盘目录添加书签后刷新页面
- **THEN** 该书签仍从 runtime 加载，并在浏览器 B 的相同作用域中可见
- **AND** 切换到另一网盘不会把书签解释为另一个端点的路径

### Requirement: File tasks expose complete GUI controls
Attached Web SHALL 显示 GUI 的任务进度、速度、当前条目、成功/失败项与检查点，并支持 GUI 已提供的暂停、继续、取消、失败项重试、结果查看及记录清理。任务 SHALL 在 runtime 执行和持久化；清理任务记录 SHALL 保留原有与取消运行的区别，重试 SHALL NOT 通过忽略失败来报告成功。

#### Scenario: Retry failed items after closing the browser
- **WHEN** 文件任务部分失败，提交任务的浏览器已关闭，另一浏览器请求重试失败项
- **THEN** runtime 只按既有重试规则处理目标失败项，并发布新的任务状态
- **AND** 已成功项与取消语义不因换浏览器而改变

### Requirement: Sync management and scheduling are independent of Web sessions
Attached Web SHALL 支持 GUI 中同步任务的创建/编辑、校验、复制配置、单项/批量启停和删除、立即运行、取消、失败项重试、运行记录及明细查看。runtime SHALL 执行调度并持久化定义和记录，遵守既有单向同步、端点组合、冲突/过滤/Ignore 规则、单任务运行互斥及 Pro 同步白名单。

#### Scenario: Scheduled sync runs with no browser
- **WHEN** 用户保存并启用有效同步计划，然后关闭所有浏览器
- **THEN** 到期后 runtime 执行计划，重新登录可查看结果和失败项
- **AND** runtime 重启后的计划恢复遵循 GUI 既有调度与恢复规则

### Requirement: Device and cross-network administration matches GUI
Attached Web SHALL 提供 GUI 中的设备发现/连接/断开、自动连接策略、待处理请求、证书信任、角色与路径权限管理、设备消息和历史，以及 WebRTC 服务器/房间配置及连接管理。runtime SHALL 拥有实际连接和身份，维持既有 LAN、WebRTC、消息去重和授权约束；浏览器 SHALL NOT 为了管理而注册为另一台业务设备。

#### Scenario: Permissions and messaging use the same device
- **WHEN** 用户通过 Web 修改设备权限并向已授权且在线的设备发送消息
- **THEN** runtime 对原设备身份应用权限并通过其现有连接发送消息
- **AND** 后续 GUI 或 Web 查看的是同一权限记录和消息历史

#### Scenario: Offline messaging preserves GUI behavior
- **WHEN** 设备离线时用户打开消息页面
- **THEN** 可查看 runtime 保存的历史，发送能力按 GUI 离线规则禁用
- **AND** 系统不新增隐式离线发送队列

### Requirement: Sharing and request decisions remain operable without GUI
Attached Web SHALL 支持 GUI 的文件分享、Easy Share、链接/会话管理、路径及上传权限、分享记录、设备发送/接收、待审批请求和撤销操作。后台分享 SHALL 按 runtime 设置运行；不存在浏览器时，等待请求 SHALL 按原有超时及授权策略处理，SHALL NOT 因没有窗口而自动批准。

#### Scenario: Sharing request is decided from Web
- **WHEN** runtime 收到需要审批的分享请求且 GUI 未运行
- **THEN** Web 能显示请求内容、有效期及允许的动作
- **AND** 一个浏览器作出决定后，其他浏览器显示最终结果且不能重复生效

### Requirement: Settings and optional account features target the host instance
GUI 中作用于宿主业务的设置、MCP、共享服务启停、日志/缓存和数据维护 SHALL 能由 Web 查询和修改，并保留 GUI 的确认、重启提示和失败反馈。主题、语言等共享设置 SHALL 双向同步；纯浏览器视口和临时表单状态 SHALL 保持会话独立。同构建配置启用的账号/Pro 功能 SHALL 包括 GUI 已有的登录/退出、账号管理、登录设备、配置同步、公告/通知、更新信息、反馈及目录浏览等入口，操作目标 SHALL 是 runtime 的业务身份与配置。

#### Scenario: Setting writes reach the runtime
- **WHEN** 浏览器 A 修改语言或服务设置并获得保存成功
- **THEN** runtime 持久化该设置，浏览器 B 获得更新，重启后仍保留
- **AND** 需要服务重启的设置遵循 GUI 的显式重启流程

#### Scenario: Runtime account is distinct from Web login
- **WHEN** 已通过 Web 管理鉴权的操作者登录或退出业务账号
- **THEN** runtime 更新业务账号会话和相关同步/连接状态
- **AND** Web 管理会话与业务账号会话维持各自的权限和退出边界，账号令牌不进入通用快照

### Requirement: Platform interactions have explicit browser equivalents
无窗口环境 SHALL 用 Web 可执行流程替代 GUI 的文件选择、下载后打开、剪贴板、系统分享和通知交互，并明确动作发生在浏览器还是宿主。托盘中的设备、分享和设置业务动作 SHALL 在 Web 可达；窗口位置、托盘图标和宿主原生打开方式等纯桌面展示 SHALL 标注不适用并给出可用替代。不得用不适用标记移除底层文件、连接或服务管理能力。

#### Scenario: Open a file without launching a host application
- **WHEN** 用户在 Web 选择 GUI 中的打开文件操作
- **THEN** 提供支持格式的浏览器预览，或明确下载到浏览器设备后打开的流程
- **AND** 不把宿主绝对路径传给浏览器当作本地文件，也不在 headless 宿主隐式启动桌面应用

#### Scenario: Native notification is unavailable
- **WHEN** runtime 产生业务通知而浏览器未获系统通知权限
- **THEN** 通知仍在 Web 通知中心可见并提供原有可用动作
- **AND** 系统通知权限不足不阻塞业务完成

### Requirement: Parity acceptance proves ownership and durability
每个适用业务能力 SHALL 具备可重复验证记录，覆盖成功、失败和权限拒绝；涉及持久化的能力 SHALL 验证刷新、第二浏览器和 runtime 重启，涉及后台执行的能力 SHALL 验证全部浏览器关闭时的行为。验收 SHALL 包含真实文件内容校验和可控真实协议端点，无法获得设备或账号的项目 SHALL 标记未验证。Desktop 与移动端既有能力 SHALL 保持回归通过；Web SHALL 验证统一登录与目标切换，不再提供 standalone 本地业务。

#### Scenario: Protocol tests pass but UI action is missing
- **WHEN** 管理 API 测试通过，但浏览器无法完成对应 GUI 业务流程
- **THEN** 功能对照仍标记该项未完成
- **AND** 不以 API 或编译结果代替端到端验收
