# Spec Delta

## MODIFIED Requirements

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
