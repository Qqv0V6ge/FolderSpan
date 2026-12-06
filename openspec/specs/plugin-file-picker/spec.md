# plugin-file-picker Specification

## Purpose

让插件通过宿主已有文件选择界面取得可用于现有文件 API 的引用，同时将目录发现、浏览、筛选和确认全部限定在当前用户批准的范围内，避免选择界面变成扩大权限或绕过安全文件网关的入口。

## Requirements

### Requirement: 文件和目录选择接口
公开 SDK SHALL 提供 `fs.pick(options: FilePickerOptions): Promise<SelectedFile[] | null>`。initialDirectory SHALL 为必填 FileRef，限定本次选择的端点；multiple 默认 false。displayConstraints 与 selectionConstraints SHALL 分别支持 allowedKinds、allowedExtensions、minSizeBytes、maxSizeBytes，省略时不增加约束。成功 SHALL 返回非空结果，保留原始端点身份及可用于 fs 的 ref；取消 SHALL 返回 null。

#### Scenario: 单选文件
- **WHEN** 插件指定已授权初始目录、限制选择文件，并省略 multiple
- **THEN** 用户只能确认一个符合约束的文件，返回长度为一的 SelectedFile 数组

#### Scenario: 多选文件和目录
- **WHEN** 插件允许文件和目录并开启 multiple
- **THEN** 用户可以确认同一端点中的多个合格条目，文件引用可直接用于后续 fs 调用

#### Scenario: 用户取消
- **WHEN** 用户通过取消按钮或返回操作关闭选择器
- **THEN** Promise 完成为 null，不创建文件、任务或目录授权

### Requirement: 授权约束覆盖所有入口
选择器 SHALL 要求当前声明并获准的 files.read，且只显示可安全访问的已批准目录根及其范围内内容。目录发现、书签、面包屑、导航、加载条目和确认结果 SHALL 受同一当前授权、端点能力与敏感路径保护约束。选择 SHALL NOT 新增授权或回退到普通宿主全盘浏览。只有 files.write SHALL 不获得浏览能力。

#### Scenario: 初始目录在范围外
- **WHEN** 插件提供未获授权或受保护的 initialDirectory
- **THEN** 请求以 permission_denied 拒绝，不能先列出该目录或其父目录内容

#### Scenario: 无法使用书签跳出范围
- **WHEN** 宿主书签或面包屑指向未授权目录
- **THEN** 该入口不可用于越界浏览或选择，也不向插件暴露范围外条目元数据

#### Scenario: 只有写权限
- **WHEN** 插件只有 files.write，尝试选择输出目录
- **THEN** 请求以 permission_denied 拒绝，不把写权限解释为读取或列目录权限

#### Scenario: 浏览期间撤权
- **WHEN** 用户在选择器打开后撤销读取权限或所选目录授权
- **THEN** 后续加载停止，已有选择不能确认返回，请求以 permission_denied 结束

#### Scenario: 符号链接越界
- **WHEN** 已授权目录中的条目通过链接指向未授权或受保护位置
- **THEN** 安全网关拒绝访问，该条目不能借选择器取得可用结果

### Requirement: 筛选与选择界面一致
选择器 SHALL 复用现有全尺寸、自适应布局、隐藏文件、排序和约束反馈语义。显示约束先执行，选择约束只作用于仍可见条目；扩展名和大小规则不得阻断正常目录导航，除非显式显示种类约束排除了目录。确认前 SHALL 重新验证条目、单选数量及全部选择约束，空结果不可确认。

#### Scenario: 可见文件不满足选择约束
- **WHEN** 文件仍符合显示约束但超过选择大小上限
- **THEN** 它可见但不可选，界面说明具体大小限制，确认不能绕过该限制

#### Scenario: 单纯浏览当前目录
- **WHEN** 用户没有勾选条目
- **THEN** 仅当现有目录选择语义及选择约束允许当前目录时才可确认当前目录；仅选文件时保持不可确认

### Requirement: 前台调用与实例生命周期
选择 SHALL 由前台用户操作触发；无有效用户交互以 permission_denied 拒绝，无界面宿主或安全端点实现以 unsupported 拒绝。每个实例只允许一个在途选择请求，重复请求以 resource_exhausted 拒绝。实例关闭、停用或重载 SHALL 取消请求并释放界面，不遗留待完成调用；用户正常浏览不因普通短时 I/O 超时被中止。

#### Scenario: 后台定时器调用
- **WHEN** 插件没有当前前台用户交互而从闹钟或定时器请求选择
- **THEN** 请求以 permission_denied 拒绝，不唤起选择器

#### Scenario: 未支持的远端
- **WHEN** 指定端点尚未提供安全的插件目录访问能力
- **THEN** 返回 unsupported，不主动连接或降级为非受限远端浏览

#### Scenario: 重载期间取消
- **WHEN** 插件等待用户选择时被热重载或停用
- **THEN** 旧请求及其界面被释放，旧结果不投递给新实例

### Requirement: 独立容器与多窗口下的文件选择器归属

当应用存在多个窗口或独立插件容器时，安全文件选择器的前台可用性判定与界面挂载 SHALL 关联到发起 `fs.pick` 调用的插件当前所在的独立容器宿主。只要承载该插件的独立容器处于前台可见状态，即使主文件管理窗口已隐藏至系统托盘或位于后台，`runtime.getInfo` 中的 `filePicker` 能力 SHALL 报告为 `available` 且 `fs.pick` SHALL 直接在该独立容器内弹出选择器，不得在多个窗口同时渲染。用户在确认前关闭该独立容器时，在途选择请求 SHALL 立即取消并解析为 `null`。

#### Scenario: 独立桌面插件窗口在前台而主窗口隐藏时选择文件
- **WHEN** 桌面主窗口已隐藏至系统托盘，用户在处于前台的独立插件窗口内点击按钮调用 `fs.pick`
- **THEN** 安全文件选择器直接在该独立插件窗口内打开并可正常返回选中结果，不因主窗口不可见而拒绝请求

#### Scenario: 选择期间关闭独立插件容器
- **WHEN** 独立插件容器中已弹出安全文件选择器，用户直接关闭该插件窗口或任务卡片
- **THEN** 选择器随之销毁，对应 `fs.pick` 调用立即取消，不影响其他已打开窗口
