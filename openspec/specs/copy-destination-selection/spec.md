# copy-destination-selection Specification

## Purpose

以 Material 3 单页网格将同一批来源复制到所选本机、设备和网络资源的主目录，按需追加更多目录，保留准确授权与后台任务归属。

## Requirements

### Requirement: Copy arrows open one resource selection page
系统 SHALL 从单项和批量菜单的复制箭头进入“复制到”页面，捕获进入时的来源并允许在提交前显式编辑清单；复制文字 SHALL 保留待粘贴流程。页面 SHALL 不提供独立复制窗口功能，返回未提交页面 SHALL 不创建任务。

#### Scenario: Open and return without submitting
- **WHEN** 用户从单项或批量复制箭头进入页面后返回
- **THEN** 来源快照属于本次请求，且不创建复制任务或新窗口

### Requirement: Each resource defaults to its home directory
页面 SHALL 仅列出本机、Device 和网络资源，每个资源默认一个目录选项；勾选资源 SHALL 使用其主目录，不要求先浏览目录。本机使用用户主目录，设备使用服务端返回的首个授权默认目录，网络使用配置的逻辑根。原生分享 SHALL 保持可读来源且不出现在目标列表中。

#### Scenario: Select resources directly
- **WHEN** 用户勾选本机、某设备和某网络资源
- **THEN** 三个资源的默认主目录分别进入本次选择，不把所有磁盘根或挂载目录列成默认目标

#### Scenario: Device default directory respects authorization
- **WHEN** 设备返回用户主目录和其他根路径
- **THEN** 用户主目录优先返回并继续经过原有读取授权过滤，分享虚拟根不泄露物理主目录

### Requirement: Add folders without replacing existing destinations
页面 SHALL 在每张资源卡片顶行提供“添加目录”按钮，直接复用现有 PathSelectorDialog 浏览目录，不新增目录路由，也不显示“选择其他本机目录”入口。目录 Dialog SHALL 支持一次选择多个文件夹，整批核验后统一追加；任一项核验或选择冲突失败 SHALL 不新增任何位置。新增目录 SHALL 追加到现有选择，保持滚动、来源与其他勾选。相同位置的别名 SHALL 去重，父子重叠 SHALL 被拒绝。

#### Scenario: Add another folder on one resource
- **WHEN** 用户已勾选一个资源，又添加另一个不重叠的目录
- **THEN** 两个位置保持独立可选，完成目录选择后关闭 Dialog，新增位置列在同一张资源卡片内

#### Scenario: Cancel folder selection
- **WHEN** 用户取消目录浏览
- **THEN** 不添加虚假路径，不清空原有选择

### Requirement: Saved locations can be removed from the draft
每条保存位置 SHALL 在 Checkbox 左侧提供移除 IconButton，只从本次草稿及选择中移除，不删除磁盘目录。默认目录被移除 SHALL 不因发现结果重新出现；资源卡片及添加入口 SHALL 保留，显式添加同一目录可恢复。已提交位置 SHALL 不可移除。

#### Scenario: Remove a selected folder
- **WHEN** 用户移除默认或追加的未提交目录
- **THEN** 该位置与选择被移除，其他位置和磁盘内容保持不变，仍可添加新的位置

### Requirement: Material 3 presents one clear selection flow
页面主体 SHALL 不显示重复来源说明或手动刷新入口，来源清单只通过顶栏文件按钮查看。页面 SHALL 使用现有 Material 3 主题、顶栏、图标、资源名称、路径和多选状态；卡片 SHALL 使用紧凑的普通主题底色、选中底色和无底板类型图标；卡片内边距为 16 dp，网格左右与卡片间距为 8 dp，AppBar 到首张卡片的额外顶部间距为 0；选中资源具有明确的色调状态。页面 SHALL 使用随窗口宽度变化的自适应瀑布网格，每个资源只显示一张 Column 卡片，顶行按图标、名称、添加按钮和资源复选框排列，下方纵向展示该资源的所有保存位置；卡片根据目录数量、名称、路径与状态自然调整高度，右下角 EFAB 显示“复制”和已选数量，列表预留底部滚动空间以免遮挡末项；EFAB 在无选择、空来源、目标不可用或提交中时禁止提交并提供禁用语义和外观，不显示搜索、类型筛选、分组折叠、已选侧栏或独立已选视图。

#### Scenario: Select with mouse touch or keyboard
- **WHEN** 用户以鼠标、触摸或键盘操作资源行
- **THEN** 仅资源复选框具有批量多选操作，头部与路径内容不响应点击或显示悬停效果；加号和移除按钮独立操作，单个位置可通过其复选框独立取消，不要求打开目录 Dialog 即可选择默认目录，批量选择失败回滚到原选择

#### Scenario: Resize or enlarge text
- **WHEN** 页面处于六种推荐尺寸、矮窗口、亮暗主题或较大字体
- **THEN** 路径可辨认、长列表可滚动、复制操作可达，重排不丢选择

### Requirement: Source files are visible from app bar
页面 SHALL 在顶栏显示带数量的来源文件按钮，点击使用与分享页面一致的 BottomSheet 展示本次复制请求的来源名称、路径与文件大小，类型 SHALL 仅由图标表达，不重复显示“文件/文件夹”文字。清单 SHALL 支持滚动、批量添加文件和目录及逐项移除，数量与实际提交来源同步更新；不读取或修改全局分享列表，不删除源文件，不改变目标选择。来源为空 SHALL 禁用复制但保留添加入口。任何目标已受理后 SHALL 禁用来源编辑，补交使用同一批来源。

#### Scenario: Inspect and close the source sheet
- **WHEN** 用户查看来源文件后关闭 BottomSheet
- **THEN** 页面保留全部目标选择和滚动，未提交前不创建复制任务或分享服务

#### Scenario: Independent requests keep separate source lists
- **WHEN** 两个复制请求具有不同的来源文件
- **THEN** 各自的 BottomSheet 仅显示和修改对应请求的来源

### Requirement: Invalid targets retain a clear recovery action
系统 SHALL 保留当前写权限、连接和目录核验，拒绝已知只读、失联或失权的目标。已选目标失效 SHALL 保留并允许取消勾选。写权限预检 SHALL 是可选能力；旧设备缺少该 RPC SHALL 保留能力未知并继续已有复制链路，实际创建和写入仍由设备端鉴权。明确只读、拒绝授权、连接或目录错误 SHALL 保持失败。每个连接失败 SHALL 可局部重试。

#### Scenario: Existing device has no write preflight RPC
- **WHEN** 旧设备支持现有文件创建和写入，但没有新增的写权限预检 RPC
- **THEN** 用户仍可选择其目录并通过普通任务复制，不因缺少可选接口要求升级手机
- **AND** 同一 Session 的缺失能力不逐文件重复探测，实际拒绝写入仍报告该目标失败

#### Scenario: Replacing different object types needs safe authorization
- **WHEN** 覆盖需要先删除旧文件或目录，而设备无法确认写权限
- **THEN** 不先删旧目标，保留其内容并提示选择保留两者

#### Scenario: Revoke an already selected destination
- **WHEN** 已选目标失去权限或连接
- **THEN** 页面阻止提交，但允许用户取消该目标的勾选，其他选择保持不变

### Requirement: Resource cards omit free space
资源卡片 SHALL 不显示剩余空间、未知容量或其他容量占位；实际写入权限检查、磁盘保护与任务错误处理 SHALL 保留。

#### Scenario: Choose a destination without capacity information
- **WHEN** 用户查看本机、设备或网络资源卡片
- **THEN** 顶行只显示图标、名称、添加按钮和选择框，容量不影响选择与受理

### Requirement: Admission and background execution remain explicit
系统 SHALL 对完整来源和目标执行预检后受理，失败保留选择；成功 SHALL 返回来源页面并说明“已提交”。部分受理 SHALL 只补交未受理目标。已受理任务 SHALL 独立于页面继续运行，保留暂停、取消、重试、恢复和清理，不创建同步计划。

#### Scenario: Submit to mixed resources
- **WHEN** 用户向本机、设备和网络主目录提交同一批来源
- **THEN** 每个目标进入普通复制任务并保留独立结果，关闭页面不取消它们

### Requirement: Draft source edits preserve exact copy boundaries
新增来源 SHALL 从现有文件选择器捕获准确端点和对象引用，验证读取连接仍有效，按位置去重并拒绝与已选目标的自复制冲突；整批新增失败 SHALL 保持原清单。来源增删 SHALL 清理旧版本缓存并保留临时资源租约，不改变其他请求或已选目标。受理中与已有目标受理后 SHALL 冻结来源；零受理失败后 SHALL 可继续编辑。

#### Scenario: Add and remove source files before submission
- **WHEN** 用户批量添加文件及目录，再移除其中一个来源
- **THEN** 数量和实际任务仅包含剩余的去重来源，被移除的物理文件保持原样

#### Scenario: Clear and refill the source list
- **WHEN** 用户移除全部来源后再次添加文件
- **THEN** 空清单时不能受理，重新添加后可以向原有目标提交

#### Scenario: Retry after a failed preflight with edited sources
- **WHEN** 预检失败且没有目标受理，用户移除旧来源并添加新来源
- **THEN** 补交只验证当前来源，不复用已移除来源的校验缓存

### Requirement: Resource discovery follows live connection state
复制页面 SHALL 自动订阅设备及网络连接的新增、移除、改名和连接状态变化，重新发现当前资源且丢弃旧代次结果；不要求用户退出重进或手动刷新。已移除的未选资源及其缓存位置 SHALL 不再显示，已选失效位置 SHALL 保留准确身份并禁止提交、允许取消，已提交任务不被更换目标。请求关闭 SHALL 停止观察。

#### Scenario: Add and remove devices while the page stays open
- **WHEN** 用户保持复制页面打开，设备新增或离线移除
- **THEN** 新资源自动出现，未选的失效资源消失，其他选择保持

#### Scenario: A selected device goes offline
- **WHEN** 已选设备连接消失
- **THEN** 目标显示不可用并禁用提交，用户取消该位置后卡片消失，不按名称替换成其他连接
