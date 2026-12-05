# plugin-device-task-execution Specification

## Purpose

让运行端复用现有设备设置记录接受 Web 和本机商城的插件安装意愿，在目标设备下次打开、登录或恢复前台时补装，并以逐插件保存、明确卸载和已有安全安装边界保护本机数据，不建立独立任务或在线状态体系。

## Requirements

### Requirement: 共用本设备插件安装记录

系统 SHALL 使用现有设备目标的 `plugin.install.<pluginId>` 设置记录保存 schemaVersion、pluginId、versionId、version 和 desiredInstalled。Web 与运行端商城 SHALL 共用该结构，逐插件更新，不整体重写安装清单，不广播到同账号其他设备。

#### Scenario: 关闭设备收到安装记录
- **WHEN** Web 为本人关闭的设备写入 desiredInstalled=true
- **THEN** 运行端下次打开并登录后读取目标记录，不要求 Web 保持打开或查询在线情况

### Requirement: Web 仅选择运行端登录登记的设备

Web 安装目标 SHALL 属于当前账号的登录设备记录，且 `device_type` 原值精确为 `Android`、`IOS`、`JVM`、`JS` 之一。Studio 的 `web`、空值和其他未知类型 MUST NOT 用于 Web 安排安装。运行端 JS 与 Wasm 的 `JS` 类型 SHALL 允许选择；该来源筛选 MUST NOT 替代实际插件兼容性和本机权限检查。

#### Scenario: Studio 或未知设备不作为安装目标
- **WHEN** 登录设备类型为 `web`、空值或上述四值以外的值
- **THEN** Web 不提供可提交的安装目标，服务端拒绝为该目标添加安装意愿，不因名称或类型别名猜测运行端身份

#### Scenario: 浏览器运行端可以作为安装目标
- **WHEN** 当前账号通过本运行端 JS 或 Wasm 登录，设备登记类型为 `JS`
- **THEN** Web 可以选择该设备保存安装记录，后续由该运行端检查实际可安装性

### Requirement: 复用正式安装和购买权益

运行端 SHALL 在补装前通过当前批准包描述、下载授权和正式安装器复核发布、账号权益、实际平台、宿主版本、大小、摘要、签名及本机权限。账号已有购买权益 SHALL 继续复用，Web 添加记录不代替本机授权。

#### Scenario: 下载或授权失效
- **WHEN** 版本下架、权益不可用、包损坏或本机未同意
- **THEN** 保留安装意愿与本机有效数据，显示未完成，不标记安装成功或重复收费

### Requirement: 重复检查不重复安装

系统 SHALL 串行协调同一应用的检查；有效同版本保持不变，已有更高版本 MUST NOT 被降级。云端补装 MUST NOT 再写 true 或生成执行结果回报，拒绝同一安装意愿后不重复自动弹出授权。

#### Scenario: 设备再次打开
- **WHEN** 安装记录对应的有效插件已经存在
- **THEN** 核验本机包后保留安装，不重复下载或反复写回安装意愿

### Requirement: 主动变更与离线待写隔离

本机商城安装成功 SHALL 保存对应 true 记录；明确卸载 SHALL 保存 false。失败待写 SHALL 按账号、目标和插件隔离，启动空目录 MUST NOT 被当作删除全部记录。逐键待写不得覆盖 Web 新增的其他插件。

#### Scenario: 卸载时设备断网
- **WHEN** 用户主动卸载插件且记录暂时无法保存
- **THEN** 本机保留该插件 false 待写，联网后的已有同步入口重试，不因云端旧 true 自动装回

### Requirement: 生命周期与账号隔离

启动、登录及恢复前台 SHALL 检查记录，后台和账号切换 SHALL 取消应用同步。下载结束及提交前 SHALL 确认原会话和目标仍匹配；单插件失败不阻断其他有效插件，失败提示使用现有中英文资源。

#### Scenario: 下载期间切换账号
- **WHEN** A 的下载在设备切换到 B 后完成
- **THEN** 不在 B 的上下文安装 A 的插件或提交 A 的安装记录
