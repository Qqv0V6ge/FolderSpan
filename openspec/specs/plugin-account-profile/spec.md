# plugin-account-profile Specification

## Purpose

允许插件在用户明确批准后读取宿主当前登录账号的最小基本资料，用于账号识别和资料展示；资料入口独立于环境查询，并随当前会话和插件权限变化，避免泄露邮箱、认证凭据或其他账号的历史资料。

## Requirements

### Requirement: 授权后的当前用户查询
公开 SDK SHALL 提供 `account.getCurrentUser(): Promise<CurrentUser | null>`。调用 SHALL 先检查插件身份、启用状态及已声明且已授予的 account.read；未满足时以 permission_denied 拒绝。授权有效但宿主未登录时 SHALL 返回 null。接口 SHALL 只读取宿主认可的当前会话，不自动登录、刷新网络资料或发起新的授权弹窗。

#### Scenario: 未获授权且未登录
- **WHEN** 未获得 account.read 的插件调用接口，宿主也未登录
- **THEN** 请求仍以 permission_denied 拒绝，不能借 null 返回绕过授权检查

#### Scenario: 已授权但未登录
- **WHEN** 已声明并获准 account.read 的插件查询，而宿主没有当前账号
- **THEN** 返回 null，不返回匿名占位账号或记住的上次账号

#### Scenario: 读取当前用户
- **WHEN** 插件已获授权且宿主有可识别的当前登录账号
- **THEN** 返回该账号的 UUID、昵称和头像快照

### Requirement: 最小字段与缺失值
CurrentUser SHALL 仅包含 uuid: string、name: string | null、avatarUrl: string | null，uuid MUST 为当前账号非空 UUID。缺失昵称或头像 SHALL 为 null；昵称 SHALL NOT 回退为邮箱、账号占位文案或其他身份字段。结果 SHALL 不含邮箱、会员信息、令牌、设备密钥、签名材料及原始登录响应。头像的后续加载 SHALL 继续遵守既有图片与网络访问规则。

#### Scenario: 昵称缺失但会话有邮箱
- **WHEN** 当前账号缺少昵称但会话保存邮箱
- **THEN** name 为 null，返回对象及诊断都不以邮箱补齐昵称

#### Scenario: 资料白名单
- **WHEN** 宿主原始登录数据包含访问令牌、刷新令牌、邮箱与其他嵌套字段
- **THEN** SDK 只取得 uuid、name、avatarUrl 三个键，内部凭据不跨桥接输出

### Requirement: 当前会话及撤权即时生效
每次查询 SHALL 读取当前会话与权限，不使用跨账号的固定缓存。退出、切号、账号失效或撤权后的新调用 SHALL 不返回旧账号；资料更新后的新调用 SHALL 使用宿主最新资料快照。该接口只提供调用时快照，不新增账号变化事件或资料持久化副本。

#### Scenario: 从账号 A 切换到 B
- **WHEN** 插件先读取 A，宿主随后切换到 B，再次发起查询
- **THEN** 新查询返回 B，不返回 A 的 UUID、昵称或头像

#### Scenario: 退出或撤销权限
- **WHEN** 用户退出登录或撤销 account.read 后再次查询
- **THEN** 已授权的退出状态返回 null，撤权状态以 permission_denied 拒绝

### Requirement: 环境隔离与明确不可用
正式、配对开发与模拟环境 SHALL 采用相同字段和授权语义。没有账号资料提供器的宿主 SHALL 返回 unsupported。模拟环境默认用户为 null，仅允许显式配置的模拟用户，SHALL NOT 读取开发者的 Studio 或 CLI 真实登录凭据。真实配对插件 SHALL 读取执行该插件的 FolderSpan 账号，而不是 Studio 账号。

#### Scenario: Studio 真实账号不能自动进入模拟器
- **WHEN** 开发者已登录 Studio，但未配置模拟用户
- **THEN** 获准 account.read 的模拟插件返回 null，未授权插件仍被拒绝

#### Scenario: 提供器不存在
- **WHEN** 在未接入账号能力的宿主调用接口
- **THEN** 返回 unsupported，并说明当前宿主不提供账号资料
