# Spec Delta

## MODIFIED Requirements

### Requirement: WebRTC device tools
支持原生 P2P 的 Pro 构建 SHALL 公布 `folderspan_p2p_devices_list`、`folderspan_p2p_device_connect`，并接受原有 `folderspan_webrtc_devices_list`、`folderspan_webrtc_device_connect` 作为同权限别名。仅列出已登录官方房间中当前已发现的在线设备，沿用 HTTP 设备的状态分组和响应结构。MCP MUST NOT 启动网段扫描、管理信令房间或创建独立 WebRTC 连接。

#### Scenario: List discovered WebRTC peers
- **WHEN** 持有 `devices.read` 的令牌通过新名称或旧别名查询设备
- **THEN** 仅返回授权范围内已发现的在线 P2P 设备
- **AND** 不返回离线房间成员，普通版不公布 Pro 工具

#### Scenario: 工具请求连接
- **WHEN** 具备连接权限的调用方选中跨网设备
- **THEN** 复用现有审批，只有设备会话认证通过后才报告连接成功，新旧名称的授权与结果相同

## ADDED Requirements

### Requirement: 发现当前可用的操作
`tools/list` SHALL 保持现有工具名称、入参和权限兼容，仅公布当前构建能提供且令牌可用的工具。新增 `folderspan_capabilities_list` SHALL 按模块列出可见工具、有效动作、运行限制、可能需要的确认和可恢复条件，不能列出其他委托的资源。受环境暂时限制的操作 SHALL 说明原因及下一步。名称有歧义时不得猜测对象。

#### Scenario: 两个设备都叫手机
- **WHEN** AI 查到两个同名授权设备，尝试只按名称指定同步来源
- **THEN** 返回需要明确稳定标识的错误，提供可见候选项，不连接、不写入、不创建任务

#### Scenario: 当前版本没有插件模块
- **WHEN** 用户用不含插件的构建连接
- **THEN** 能力查询及工具发现均不公布插件动作，已知工具名也不能触发私有模块

### Requirement: 同步任务的创建和维护
系统 SHALL 提供 `folderspan_sync_get`、`folderspan_sync_create`、`folderspan_sync_update` 和 `folderspan_sync_control`，支持按现有能力配置来源、一个或多个目标、同步模式、冲突与删除策略、排除项、触发方式、时区、网络和电源条件、通知，以及启用、停用、取消运行、复制定义和删除任务。创建和修改须复核完整定义、执行设备、反向任务和实际读写影响。管理定义不自动授予执行权或接管权。

#### Scenario: 每晚把手机照片备份到 NAS 并保留原件
- **WHEN** 已明确允许读取手机照片、向指定 NAS 目录新增、创建并定时执行同步，AI 指定每天本地 22:00、仅 Wi-Fi、保留源文件和仅失败或需确认时通知
- **THEN** 创建一项不清理源文件的更新任务，返回任务 ID、执行设备、实际模式、时区、条件及下次计划，未获覆盖授权时不得覆盖已有文件
- **AND** 条件不满足时等待，同一计划条件恢复后只执行一次，用户无需打开同步页面

#### Scenario: 编辑改变实际影响
- **WHEN** AI 将仅新增的规则改为会删除目标文件的镜像
- **THEN** 重新评估删除、目录和持续执行授权，未批准前原定义保持不变，批准修改也不跳过首次预览

### Requirement: 同步预览和结果跟踪
`folderspan_sync_preview`、`folderspan_sync_runs_list`、`folderspan_sync_runs_get` 与 `folderspan_sync_retry` SHALL 支持只读预览、分页影响明细、按运行标识核实结果及重试可恢复项。`folderspan_sync_run` SHALL 保留原有 `invalid_state`、`conflict`、等待条件及排队语义，允许附带待办标识。不得通过参数跳过预览、待删除确认、执行设备或运行条件。

#### Scenario: 首次镜像
- **WHEN** AI 请求运行本机尚未确认的镜像
- **THEN** 返回 `invalid_state` 和 `preview_required`，通知用户审阅原预览，确认前不复制或删除
- **AND** 用户确认后只接续该次冻结方案，变化项按原规则跳过或重新审阅，不再次调用整次运行

#### Scenario: 运行已完成但有删除待处理
- **WHEN** AI 查询达到删除确认阈值的运行
- **THEN** 区分已完成项和 `pending_deletions`，未获业务确认的删除不执行，重试也不能绕过

### Requirement: 文件任务诊断与批量恢复
`folderspan_tasks_failures` 和 `folderspan_tasks_retry` SHALL 允许按时间范围和状态查看获准的失败项、分阶段原因及可用动作，按显式任务及条目标识批量重试。只重试未完成且可重试的阶段，复用原任务调度与清理规则。不得把文件任务的控制权限扩展为对所有下载、同步或其他令牌工作的控制权。

#### Scenario: 检查近三天失败任务
- **WHEN** AI 列出指定三天内的失败项，提交可恢复项和一个已失效项
- **THEN** 可恢复项独立受理，失效项返回原因，完成项不重复执行，移动中仅源删除失败的条目不再复制

### Requirement: 管理设备连接与受委托的设备操作
`folderspan_devices_get`、`folderspan_devices_disconnect`、`folderspan_device_roles_list`、`folderspan_device_permissions_manage` 和 `folderspan_device_message_send` SHALL 支持设备详情、断开、角色查询、角色和路径权限的查看及增删改、向明确的已连接设备发送消息。各类动作分别授权，展示并核实受影响设备。连接、证书、对方许可及设备角色仍由既有业务判定。

#### Scenario: 修改设备目录权限
- **WHEN** AI 申请把已授权设备的只读目录改为可写，超出自动执行范围但允许申请
- **THEN** 用户可见具体设备、目录和前后差异，确认前不更新权限，不允许为当前调用者变相提权

#### Scenario: 消息目标断开
- **WHEN** 指定设备已经离线
- **THEN** 返回 `not_connected`，不广播或转给其他设备

### Requirement: 网络位置的完整管理
系统 SHALL 提供 `folderspan_networks_get`、`folderspan_networks_create`、`folderspan_networks_update`、`folderspan_networks_test`、`folderspan_networks_disconnect` 和 `folderspan_networks_delete`。保留已有列举和连接方式，支持当前构建已有的协议、会话位置及持久位置。凭据由用户在可信入口提供或引用已授权连接，不得将已保存凭据用于另一主机或通过结果返回。

#### Scenario: 修改服务器地址
- **WHEN** AI 修改已保存位置的主机，旧位置被同步任务引用
- **THEN** 返回依赖影响并要求为新主机建立可信连接，旧凭据不发给新主机，任务不自动改投

#### Scenario: 测试连接
- **WHEN** 用户已提供凭据，AI 请求测试候选网络位置
- **THEN** 返回脱敏连通性与可用能力，测试本身不持久保存、更改现有挂载或创建同步任务

### Requirement: 分享会话管理
`folderspan_shares_list`、`folderspan_shares_get`、`folderspan_shares_update`、`folderspan_shares_stop` 和 `folderspan_shares_history` SHALL 衔接原有链接和设备分享。按分享类型和权限返回范围、有效期、接收方、活动状态及历史，支持限制有效期、管理访问与上传、停止分享及撤销指定接收方。扩大范围须重新评估，开放上传仍要求文件写权限。

#### Scenario: 只停止一个链接
- **WHEN** AI 按标识停止某个有效链接分享
- **THEN** 核实该链接不再接收新访问，其他分享和设备服务保持原状态，历史不回显可复用凭据或完整链接
