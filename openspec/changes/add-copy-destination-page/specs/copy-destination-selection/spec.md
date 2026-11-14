# Spec Delta

## Purpose

以 Material 3 单页网格将同一批来源复制到所选本机、设备和网络资源的主目录，按需追加更多目录，保留准确授权与后台任务归属。

## ADDED Requirements

### Requirement: Copy arrows open one resource selection page
系统 SHALL 从单项和批量菜单的复制箭头进入“复制到”页面，固定进入时的来源；复制文字 SHALL 保留待粘贴流程。页面 SHALL 不提供独立复制窗口功能，返回未提交页面 SHALL 不创建任务。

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
页面 SHALL 在每张资源卡片顶行提供“添加目录”按钮，直接复用现有 PathSelectorDialog 浏览目录，并在 Dialog 内通过平台既有入口授权其他本机目录，不新增目录路由。目录 Dialog SHALL 支持一次选择多个文件夹，整批核验后统一追加；任一项核验或选择冲突失败 SHALL 不新增任何位置。新增目录 SHALL 追加到现有选择，保持滚动、来源与其他勾选。相同位置的别名 SHALL 去重，父子重叠 SHALL 被拒绝。

#### Scenario: Add another folder on one resource
- **WHEN** 用户已勾选一个资源，又添加另一个不重叠的目录
- **THEN** 两个位置保持独立可选，完成目录选择后关闭 Dialog，新增位置列在同一张资源卡片内

#### Scenario: Cancel folder selection or authorization
- **WHEN** 用户取消目录浏览或拒绝平台目录授权
- **THEN** 不添加虚假路径，不清空原有选择

### Requirement: Saved locations can be removed from the draft
每条保存位置 SHALL 在 Checkbox 左侧提供移除 IconButton，只从本次草稿及选择中移除，不删除磁盘目录。默认目录被移除 SHALL 不因发现结果重新出现；资源卡片及添加入口 SHALL 保留，显式添加同一目录可恢复。已提交位置 SHALL 不可移除。

#### Scenario: Remove a selected folder
- **WHEN** 用户移除默认或追加的未提交目录
- **THEN** 该位置与选择被移除，其他位置和磁盘内容保持不变，仍可添加新的位置

### Requirement: Material 3 presents one clear selection flow
页面主体 SHALL 不显示重复来源说明或手动刷新入口，来源清单只通过顶栏文件按钮查看。页面 SHALL 使用现有 Material 3 主题、顶栏、图标、资源名称、路径和多选状态；选中资源具有明确的色调状态。页面 SHALL 使用随窗口宽度变化的自适应瀑布网格，每个资源只显示一张 Column 卡片，顶行按图标、名称、剩余空间、添加按钮和资源复选框排列，下方纵向展示该资源的所有保存位置；卡片根据目录数量、名称、路径与状态自然调整高度，底部固定显示数量和“复制”，不显示搜索、类型筛选、分组折叠、已选侧栏或独立已选视图。

#### Scenario: Select with mouse touch or keyboard
- **WHEN** 用户以鼠标、触摸或键盘操作资源行
- **THEN** 顶行和资源复选框具有一致的多选语义，可批量选择该资源的保存位置；单个位置可独立取消，不要求打开目录 Dialog 即可选择默认目录，批量选择失败回滚到原选择

#### Scenario: Resize or enlarge text
- **WHEN** 页面处于六种推荐尺寸、矮窗口、亮暗主题或较大字体
- **THEN** 路径可辨认、长列表可滚动、复制操作可达，重排不丢选择

### Requirement: Source files are visible from app bar
页面 SHALL 在顶栏显示带数量的来源文件按钮，点击使用与分享页面一致的 BottomSheet 展示本次复制请求的来源名称、路径、文件或目录类型及已知大小。清单 SHALL 只读并支持滚动，不读取或修改全局分享列表，不改变已捕获来源或目标选择。

#### Scenario: Inspect and close the source sheet
- **WHEN** 用户查看来源文件后关闭 BottomSheet
- **THEN** 页面保留全部目标选择和滚动，未提交前不创建复制任务或分享服务

#### Scenario: Independent requests keep separate source lists
- **WHEN** 两个复制请求具有不同的来源文件
- **THEN** 各自的 BottomSheet 仅显示对应请求进入时捕获的来源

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

### Requirement: Resource header shows optional free space
资源卡片顶行 SHALL 显示已有的剩余空间数据，本机可以读取主目录所在卷的容量；未提供、隐藏或查询失败 SHALL 显示未知，不能伪装为零。容量 SHALL NOT 改变排序、勾选或受理规则，不新增远程容量协议；实际传输错误和磁盘保护 SHALL 保留。

#### Scenario: Capacity is unavailable
- **WHEN** 可写资源无法报告容量
- **THEN** 仍可选择其主目录，实际写入失败由任务系统报告

### Requirement: Admission and background execution remain explicit
系统 SHALL 对完整来源和目标执行预检后受理，失败保留选择；成功 SHALL 返回来源页面并说明“已提交”。部分受理 SHALL 只补交未受理目标。已受理任务 SHALL 独立于页面继续运行，保留暂停、取消、重试、恢复和清理，不创建同步计划。

#### Scenario: Submit to mixed resources
- **WHEN** 用户向本机、设备和网络主目录提交同一批来源
- **THEN** 每个目标进入普通复制任务并保留独立结果，关闭页面不取消它们
