## Purpose

定义插件权限的声明方式、安装和升级时征得用户同意的流程、事后撤销，以及文件路径访问边界、敏感路径排除和网络域名白名单。插件只能使用用户明确同意过的能力。

## Requirements

### Requirement: 权限声明

插件 SHALL 在清单 `permissions` 数组中声明所需权限，可用值为：
- `storage`：插件私有键值存储
- `files.read`：列目录、读取文件和元数据
- `files.write`：写入、创建目录、改名、删除、复制、移动
- `network`：HTTPS 请求
- `notifications`：本地通知
- `alarms`：持久化闹钟
- `account.read`：读取当前登录账号的 UUID、昵称和头像

清单中出现未知权限名时，系统 SHALL 拒绝安装。`files.write` 不隐含 `files.read`。插件调用未声明或未授予的权限对应的 API 时，调用 SHALL 以 `permission_denied` 失败。

#### Scenario: 调用未授予的权限
- **WHEN** 只声明了 `storage` 的插件调用 `net.fetch`
- **THEN** 调用以 `permission_denied` 失败，不产生任何网络请求

#### Scenario: 未知权限名
- **WHEN** 清单声明了 `permissions: ["camera"]`
- **THEN** 系统拒绝安装，并提示存在不支持的权限

#### Scenario: 账号权限可单独撤销
- **WHEN** 用户批准插件声明的 account.read，随后在插件详情撤销该权限
- **THEN** 后续账号查询返回 permission_denied，其他仍获准的权限不受影响

### Requirement: 同意与撤销

系统 SHALL 在安装时，以及升级新增权限时，用插件名、每项权限的可读说明、文件端点范围和网络域名列表征得用户同意。用户拒绝时，安装或升级 SHALL 取消。

用户 SHALL 能在插件详情中逐项撤销已授予的权限。撤销立即生效，之后相关调用以 `permission_denied` 失败。用户也 SHALL 能重新授予已撤销但清单中仍然声明的权限。

同意对话框不可用时（例如应用尚未进入主界面），系统 SHALL 视为拒绝。

#### Scenario: 撤销网络权限
- **WHEN** 用户在插件详情中撤销 `network`
- **THEN** 插件随后发起的 `net.fetch` 调用以 `permission_denied` 失败，其他权限不受影响

#### Scenario: 没有对话框宿主时拒绝
- **WHEN** 安装请求在同意对话框无法显示的阶段发起
- **THEN** 安装被视为拒绝，不授予任何权限

### Requirement: 按路径访问文件的边界

授予 `files.read` 或 `files.write` 后，插件 SHALL 能按路径访问文件。路径以文件引用 `{ endpoint, path }` 表示：
- `endpoint` 取值为 `local`、`device:<设备 id>`、`share:<分享 id>` 或 `network:<网络盘 id>`；
- `path` MUST 是该端点内的绝对路径。

访问范围：
- 清单可以用 `files.endpoints` 把可访问的端点类型限定为 `local`、`device`、`share`、`network` 的子集。未声明时默认只允许 `local`。
- 访问的端点必须当前可连接，且仍受该端点自身权限的约束（例如只读分享不可写）。

系统 SHALL 拒绝以下情况，并返回 `permission_denied`：
- 访问应用私有数据目录、缓存目录、数据库、安全存储、插件存储目录等受保护路径，以及平台敏感路径；
- 路径含 `.`/`..` 段、NUL 或相对路径；
- 路径通过符号链接解析到受保护位置。

#### Scenario: 读取用户文件
- **WHEN** 已授予 `files.read` 的插件读取 `{ endpoint: "local", path: "<用户文档目录>/a.txt" }`
- **THEN** 插件得到文件内容

#### Scenario: 访问应用私有目录
- **WHEN** 插件读取应用数据目录下的数据库文件或其他插件的存储目录
- **THEN** 调用以 `permission_denied` 失败

#### Scenario: 未声明的端点类型
- **WHEN** 未声明 `files.endpoints` 的插件访问 `device:<id>` 上的文件
- **THEN** 调用以 `permission_denied` 失败

### Requirement: 网络域名白名单

授予 `network` 后，插件 SHALL 只能请求清单 `network.hosts` 中声明的主机。每一项必须是精确域名，或以 `*.` 开头的子域名通配。

系统 SHALL 在安装时拒绝以下域名声明：IP 地址字面量、`localhost`、以 `.local` 或 `.localhost` 结尾的主机名、不含点的主机名。

请求约束：
- 请求 URL MUST 使用 `https`，不得包含用户名或密码；
- 主机 MUST 匹配白名单；
- 每次重定向的目标 MUST 同样满足以上条件，否则请求以 `permission_denied` 失败。

#### Scenario: 请求白名单主机
- **WHEN** 声明了 `network.hosts: ["api.example.com"]` 的插件请求 `https://api.example.com/v1`
- **THEN** 请求被发出

#### Scenario: 重定向到白名单外
- **WHEN** 白名单主机返回重定向到 `https://evil.example.org`
- **THEN** 请求以 `permission_denied` 失败，不向重定向目标发出请求

#### Scenario: 明文 HTTP
- **WHEN** 插件请求 `http://api.example.com`
- **THEN** 请求以 `permission_denied` 失败

### Requirement: 账号资料授权说明
account.read SHALL 接入已有安装确认、权限管理和撤权入口，提供中英文可读说明，明确允许读取当前登录账号的 UUID、昵称和头像，不包括邮箱或认证凭据。此权限 SHALL 按现有插件权限记录管理；目录授权、文件选择、账号登录或包上传 SHALL NOT 自动授予 account.read。

#### Scenario: 明确确认读取范围
- **WHEN** 用户审查申请 account.read 的插件权限
- **THEN** 授权界面展示插件身份及三个资料字段，用户可拒绝或之后单独撤销

#### Scenario: 其他操作不能授予资料权限
- **WHEN** 用户仅批准目录访问或使用文件选择器
- **THEN** account.read 保持原有未授予状态
