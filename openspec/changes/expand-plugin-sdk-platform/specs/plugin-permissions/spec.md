# Spec Delta

## MODIFIED Requirements

### Requirement: 权限声明

插件 SHALL 在清单 `permissions` 数组中声明所需权限，可用值为：
- `storage`：插件私有键值存储
- `files.read`：列目录、读取文件和元数据
- `files.write`：写入、创建目录、改名、删除、复制、移动
- `network`：HTTPS 请求及已单独批准的实时连接
- `notifications`：本地通知
- `alarms`：持久化闹钟
- `account.read`：读取当前登录账号的 UUID、昵称和头像
- 下文“扩展操作权限组合”列出的权限，按声明的操作与范围分别确认。

清单中出现未知权限名时，系统 SHALL 拒绝安装。`files.write` 不隐含 `files.read`。插件调用未声明或未授予的权限对应的 API 时，调用 SHALL 以 `permission_denied` 失败。

#### Scenario: 调用未授予的权限
- **WHEN** 只声明了 `storage` 的插件调用 `net.fetch`
- **THEN** 调用以 `permission_denied` 失败，不产生任何网络请求

#### Scenario: 未知权限名
- **WHEN** 清单声明了 `permissions: ["unknown.permission"]`
- **THEN** 系统拒绝安装，并提示存在不支持的权限

#### Scenario: 账号权限可单独撤销
- **WHEN** 用户批准插件声明的 account.read，随后在插件详情撤销该权限
- **THEN** 后续账号查询返回 permission_denied，其他仍获准的权限不受影响

### Requirement: 网络域名白名单

授予 `network` 后，插件 SHALL 只能请求清单 `network.hosts` 中声明的主机。每一项必须是精确域名，或以 `*.` 开头的子域名通配。

系统 SHALL 在安装时拒绝以下域名声明：IP 地址字面量、`localhost`、以 `.local` 或 `.localhost` 结尾的主机名、不含点的主机名。

请求约束：
- HTTP 请求与事件流 URL MUST 使用 `https`，实时 WebSocket MUST 使用 `wss`，均不得包含用户名或密码；
- 主机 MUST 匹配白名单；
- 每次重定向的目标 MUST 同样满足以上条件，否则请求以 `permission_denied` 失败。

新实时连接 SHALL 仅允许 HTTPS 事件流和已声明的 WSS，握手、重连与重定向应用同样的域名和地址限制，禁止明文 WebSocket。既有 net.fetch 保持仅 HTTPS。

#### Scenario: 请求白名单主机
- **WHEN** 声明了 `network.hosts: ["api.example.com"]` 的插件请求 `https://api.example.com/v1`
- **THEN** 请求被发出

#### Scenario: 重定向到白名单外
- **WHEN** 白名单主机返回重定向到 `https://evil.example.org`
- **THEN** 请求以 `permission_denied` 失败，不向重定向目标发出请求

#### Scenario: 明文 HTTP
- **WHEN** 插件请求 `http://api.example.com`
- **THEN** 请求以 `permission_denied` 失败

## ADDED Requirements

### Requirement: 扩展操作权限组合

- `files.selection`、`files.watch`、`files.provider` 分别允许申请一次性选择、目录监听和提供虚拟来源
- `storage.local`、`storage.secure`、`database` 分别允许设备持久值、安全凭据和独立数据库
- `network.realtime`、`oauth` 分别允许实时网络与第三方授权
- `clipboard.read`、`clipboard.write`、`share`、`camera`、`photos`、`devices`、`system.info` 分别限制系统敏感交互与查询
- `events`、`background`、`services.call`、`services.provide` 分别限制业务事件、持久执行、跨插件调用和服务发布

每个新操作 SHALL 在公开契约中给出精确权限组合。会话和可清理缓存限本插件本地，文件处理仍逐源逐目标检查读写，实时网络和第三方授权还要求 network 及接收方范围，任务和服务声明不授予底层资源权限。

#### Scenario: 只授予实时连接
- **WHEN** 插件声明 network.realtime 但没有获准 network 和目标域名
- **THEN** 不能建立连接，返回 permission_denied 并说明缺少的授权

### Requirement: 一次选择的临时授权

仅当用户主动在可信界面确认且插件具备 files.selection 及相应文件读写权限时，宿主 SHALL 签发仅本次调用使用的对象许可。精确绑定身份、对象版本、操作、输出和时限，禁止越界、持久化、转让及授权目录枚举。fs.pick 仍仅浏览已授予目录。

#### Scenario: 批准三张照片
- **WHEN** 用户仅同意读取三个对象并写入指定输出
- **THEN** 能压缩三张照片，不能读同目录第四张、覆盖原文件或恢复已撤销读权。

#### Scenario: 请求过期
- **WHEN** 调用结束、用户撤权或同路径对象被替换
- **THEN** 旧许可立即失效，重放参数无法恢复。

#### Scenario: 整批预览与输出冲突
- **WHEN** 用户通过可信文件菜单选择多项输入，命令声明新建输出
- **THEN** 宿主在同一次确认中展示所有输入和每个输出的完整名称与位置，批准后只交付临时引用。即使同名对象在确认后出现，实际新建操作也必须拒绝覆盖，保留已成功写入的文件。

### Requirement: 独立授权与撤销

宿主 MUST 分项展示新增范围、接收者、数据类别、执行位置和后台期限。允许单独撤销授权，传递给活动任务、订阅、服务和缓存。无有效交互不得默认同意。

#### Scenario: 取消外发
- **WHEN** 用户允许本地读取但拒绝第三方上传
- **THEN** 保留本地操作，接收方未获得内容，后台无法绕过。

#### Scenario: 升级保留已撤销的权限状态
- **WHEN** 新版本申请额外权限，旧版本的联网权限已经撤销
- **THEN** 审阅时联网权限仍保持关闭。取消或窗口离开前台后，保留之前的安装版本和授权。
