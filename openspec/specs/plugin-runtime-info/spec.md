# plugin-runtime-info Specification

## Purpose

为插件提供当前执行宿主的可信环境快照，使作者能够区分构建依赖、实际宿主版本、平台、模拟模式、实现支持与即时可用性，并读取自身权限而不接触账号资料或触发宿主副作用。

## Requirements

### Requirement: 当前宿主环境快照
公开 SDK SHALL 从根入口导出异步 `runtime.getInfo(): Promise<RuntimeInfo>`。结果 SHALL 包含 buildSdkVersion、hostSdkVersion、hostType、hostVersion、platform、mode、apiVersion、supportedModules、declaredPermissions、grantedPermissions 和 capabilities。版本 SHALL 分别来自当前插件清单与实际宿主元数据；模块映射 SHALL 表示宿主支持的模块 ABI，而非仅列出插件导入需求。

#### Scenario: 构建与宿主 SDK 版本不同
- **WHEN** 插件清单记录构建 SDK 版本 A，当前宿主实际提供版本 B
- **THEN** 查询分别返回 A 和 B，不以构建包版本替代宿主版本，且 supportedModules 返回该宿主的模块 ABI

#### Scenario: 真实环境与模拟环境
- **WHEN** 同一插件分别在 FolderSpan 正式实例、配对开发实例和 Studio 模拟实例查询
- **THEN** hostType 与 mode 分别反映实际执行容器，模拟器不伪装为已连接的真实 FolderSpan

### Requirement: 能力支持与即时可用性

capabilities SHALL 包含 filePicker、files、storage、network、notifications、alarms、account、videoPreview。每项 SHALL 返回 status 与 reason；status 为 available、unavailable、unsupported 或 unknown。unknown SHALL 表示宿主有该能力实现但无法可靠判断即时条件。available 的 reason SHALL 为 null，其他状态 SHALL 给出具体原因。状态 SHALL 与插件授权分别表达，不保证任意端点、路径或 URL 调用成功。videoPreview SHALL 在没有安全预览实现时报告 unsupported，在有实现但前台界面或已知必要组件不可用时报告 unavailable。

#### Scenario: 选择器存在但当前无界面
- **WHEN** 宿主实现了文件选择器，但没有可用的界面宿主
- **THEN** filePicker 为 unavailable 并说明界面不可用，不误报为 available 或未实现

#### Scenario: 无法可靠判定通知条件
- **WHEN** 通知桥接存在，但宿主不能可靠读取当前系统通知可用性
- **THEN** notifications 为 unknown，不通过发送通知进行探测

#### Scenario: 账号能力不泄露登录状态
- **WHEN** 未获 account.read 的插件查询环境
- **THEN** account 只表达资料提供器的支持与就绪状态，不返回是否登录、UUID、昵称、头像或邮箱

#### Scenario: 预览可用不代表文件已授权
- **WHEN** 当前预览宿主已就绪，但调用插件未获 files.read 或其目录授权已撤销
- **THEN** videoPreview 仍可为 available，打开该文件仍以 permission_denied 拒绝，查询不会触发权限或播放操作

#### Scenario: 预览实现和就绪状态分开
- **WHEN** 插件分别在无安全预览实现的宿主，以及有实现但没有可用前台容器的宿主查询环境
- **THEN** videoPreview 分别为 unsupported 和 unavailable，并各自给出原因

### Requirement: 无副作用且限当前插件
环境查询 SHALL 校验当前插件身份和启用状态，但不要求额外权限；权限数组 SHALL 只描述调用插件，grantedPermissions SHALL 为当前声明与当前授予的交集。每次查询 SHALL 读取新快照，不展示令牌、密钥、其他插件信息或原始会话，不发起权限弹窗、网络探测或文件操作。

#### Scenario: 文件权限已撤销
- **WHEN** 用户撤销调用插件的 files.read 后再次查询
- **THEN** grantedPermissions 不再包含 files.read，宿主功能实现状态不会被误解释为重新授予权限

#### Scenario: 无权限的有效插件查询
- **WHEN** 一个启用但未获得任何额外权限的插件查询环境
- **THEN** 它仍取得环境及自身空授权快照，不获得用户资料或触发外部操作
