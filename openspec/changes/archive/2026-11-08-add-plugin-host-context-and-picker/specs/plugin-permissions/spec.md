## MODIFIED Requirements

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

## ADDED Requirements

### Requirement: 账号资料授权说明
account.read SHALL 接入已有安装确认、权限管理和撤权入口，提供中英文可读说明，明确允许读取当前登录账号的 UUID、昵称和头像，不包括邮箱或认证凭据。此权限 SHALL 按现有插件权限记录管理；目录授权、文件选择、账号登录或包上传 SHALL NOT 自动授予 account.read。

#### Scenario: 明确确认读取范围
- **WHEN** 用户审查申请 account.read 的插件权限
- **THEN** 授权界面展示插件身份及三个资料字段，用户可拒绝或之后单独撤销

#### Scenario: 其他操作不能授予资料权限
- **WHEN** 用户仅批准目录访问或使用文件选择器
- **THEN** account.read 保持原有未授予状态
