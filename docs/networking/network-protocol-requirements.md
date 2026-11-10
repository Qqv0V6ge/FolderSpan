# 网络协议新增/维护需求清单

本文档用于统一网络协议（FTP / SFTP / SMB / WebDav / S3 / LinkShare）的平台行为、字段规范、UI 约束与实现要求。

## 1. 支持的协议与平台

### 1.1 协议清单
- FTP
- SFTP
- SMB
- WebDav
- S3（Ktor + SigV4）
- LinkShare

### 1.2 平台支持规则（不支持的协议可新增/保存；连接时抛不支持异常）
| 协议 | JVM | Android | iOS | JS / WASM |
| --- | --- | --- | --- | --- |
| FTP | 支持 | 支持 | 支持 | 不支持 |
| SFTP | 支持 | 支持 | 支持 | 不支持 |
| SMB | 支持 | 支持 | 支持 | 不支持 |
| WebDav | 支持 | 支持 | 支持 | 支持 |
| S3 | 支持 | 支持 | 支持 | 支持 |
| LinkShare | 支持 | 支持 | 支持 | 支持 |

## 2. 协议能力（最低要求）

每个网络协议都应支持以下能力：
- 列表（`list`）
- 读取（`download` / `read`）
- 写入（`upload` / `write`）
- 重命名（`rename`）
- 删除（`delete`）
- 复制/移动/粘贴（`copy` / `move` / `paste`，要求本地与网络互通）

## 3. 数据模型

### 3.1 公共字段（`NetworkDrive` 表 + `Network` 模型）
- `name`
- `protocol`
- `host`（包含端口，如 `192.168.0.10:445`；WebDav 使用完整 base URL）
- `username`
- `password`
- `pathSeparator`
- `pinned`
- `extras`（BLOB，保存协议扩展字段）

约束：
- 端口不单独存储，统一写入 `host`。
- `pathSeparator`：SMB 默认 `\\`，其他默认 `/`。

### 3.2 扩展字段（必须使用 ProtoBuf）

任何协议的额外字段必须进入 `extras`，禁止新增表字段。推荐结构如下：
- `FtpDriveExtras(passiveMode, ftpsEnabled, pathEncoding)`
- `SftpDriveExtras(privateKey, knownHosts)`
- `SmbDriveExtras(share, domain)`
- `WebDavDriveExtras(authType, token, tokenHeaderName, tokenPrefix, headers)`
- `S3DriveExtras(bucket, region, endpoint, sessionToken, forcePathStyle)`

新增协议时：
- 在 `NetworkDriveExtras` 中追加分组数据类。
- 使用 `@ProtoNumber` 标记字段号。
- `extras` 始终使用 ProtoBuf 编码。

## 4. 地址与端口规则

- 不提供独立端口输入框，统一写在地址输入框中。
- 通用解析使用 `parseNetworkAddress`，支持：
  - `host:port`
  - `scheme://host:port`
  - `\\host\share`（SMB）
- WebDav 例外：使用完整 URL（含 scheme + 可选 path），不走 `parseNetworkAddress`。
- S3 例外：地址框表示可选 endpoint（`https://host[:port]`），`bucket/region` 由 `extras.s3` 提供。
- 保存时：
  - FTP/SFTP/SMB：保存 `normalizedHost`
  - WebDav：保存规范化后的 base URL
  - S3：保存规范化 endpoint（若提供）
- 地址不合法时提示“链接地址格式错误”。

## 5. UI 规范

### 5.1 地址输入
地址输入框与 LinkShare 保持一致，要求：
- 单行输入
- 错误态显示错误文案
- 非错误态显示规范化地址预览（如“将使用 xxx”）

### 5.2 新增 / 编辑页
- 测试连接按钮使用 `ExtendedFloatingActionButton`。
- 对于平台不支持的协议（如 Web 上 FTP/SFTP/SMB）：
  - 新增/编辑页不提前禁用协议选择与保存。
  - 在测试连接或实际连接阶段由客户端抛出不支持异常。
  - UI 负责将异常转换为可读的错误提示。

## 6. 连接日志

FTP / SFTP / SMB / WebDav / S3 连接流程需要输出 `LogKit` 日志：
- 连接开始
- 连接成功
- 失败原因（异常信息）
- 列表数量

## 7. 数据库与加密约束

### 7.1 `NetworkDrive` 表字段
- `id, name, protocol, host, username, password, pathSeparator, pinned, extras`

### 7.2 加密要求（强制）
- `password` 与 `extras` 必须加密存储。
- 解密失败必须直接报错，不允许明文回退。
- 加解密统一使用 `SymmetricCrypto`。

### 7.3 迁移策略
- 当前项目处于开发阶段，不编写数据库升级/迁移代码。

## 8. 新增协议流程建议（Checklist）

1. 在 `NetworkProtocol` 中新增协议类型（如需要）。
2. 在 `NetworkDriveExtras` 中新增分组数据类并分配 `@ProtoNumber`。
3. 定义地址解析规则与默认端口（WebDav/S3 可按完整 URL 处理）。
4. 新增协议表单并接入统一地址输入样式。
5. 实现 `NetworkClient` 能力：`list / download / upload / rename / delete / createFolder / createFile`。
6. 连接与关键操作输出 `LogKit`。
7. `password` / `extras` 严格按加密约束持久化。
8. 校验新增/编辑/测试连接与实际浏览流程中的错误提示一致性。

## 9. 开发态密码位置与认证提交

本节定义当前开发态的新格式；不提供旧加密格式读取/兼容、数据迁移、应用版本升级或恢复文件备份流程。普通连接的协议登录密码和内容密码是两类输入，后者不进入数据库 extras、配置快照、日志或服务商授权流程。配置只保存 `formatVersion/enabled/root/vaultId`，原生执行端独立保护内容主密钥和会话解锁权限。

### 9.1 远端材料及位置身份

每个配置根下使用保留目录 `.folderspan-vault/`，其材料为：

| 名称 | 内容与约束 |
| --- | --- |
| `<vaultId>.location` | 124 字节 FSPANVLT v1 描述：格式、位置 UUID、600,000 次 PBKDF2-HMAC-SHA256、32 字节盐、12 字节 nonce、AES-GCM 包装的随机 32 字节主密钥。完整头部使用独立认证域绑定，先检查版本/长度/派生参数，再执行密码计算。 |
| `<vaultId>.root` | FSPANCMT v1 认证根记录，绑定描述摘要与位置身份；缺失或损坏不能按空位置初始化。 |
| `<objectId>.object` | 独立分块密文对象，沿用 FSPANENC 分块认证原语，密文认证范围绑定 vaultId 与 objectId，提交记录另行认证稳定 entryId 与对象的关联。 |
| `<operationId>.commit` | 认证追加记录，绑定条目、父目录、逻辑名称、父修订、对象身份、长度及摘要。记录正文最多 64 KiB，单项父修订最多 64 个；未知版本、无效引用或认证失败均报错。 |

本机账号、连接编号、显示名及会话不参与文件密钥作用域。不同本机引用访问同一位置时，用该位置密码验证远端材料后可取得相同主密钥；不同账号、根目录或会话不继承另一上下文的解锁权限。记录和逻辑名称是认证元数据，不承诺文件名、目录结构、长度或时间保密。

### 9.2 初始化、可靠发布与并发

初始化先保留本机待确认的受密码包装描述，写唯一根记录和候选描述，发布前后重新完整列举并读回核对。已有旧清单、未知保留材料、缺少描述的孤立对象、已知位置丢失材料时都拒绝重建。若并发或延迟可见导致发现多个候选/根记录，停止后续受管写入并保留全部材料；不承诺没有全局事务时能保证唯一初始化成功，不任意选取或删除一个候选。

每项内容写入依次验证已有位置及历史、上传独立对象、流式核对完整长度/摘要、发布独立认证记录、读回确认。没有后端 CAS、原子重命名、原生加密、历史版本或分享能力，并不自动排除该协议；执行端仍必须具备相应基础 IO、完整列举、安全随机数、密钥保护和有界流式验证能力。失败不得改成明文上传。

重试复用原操作及对象 ID，先核对已存在的认证记录；不重复覆盖普通路径或删除源。未提交对象不属于逻辑用户文件，截断/损坏记录必须报错，不能返回成功空目录。未知材料只拒绝处理，不提供旧格式导入、导出或转换。

历史以父修订 DAG 重放，不使用时钟、列表返回顺序或最后写入决定胜者。不同条目合并；同条目并发修改、删除与修改竞争保留冲突头。删除仅覆盖它观察到的修订，目录删除不得隐藏未删除或并发创建的子条目。逻辑条目以 entryId 稳定定位，重命名/同位置移动无需改文件密钥身份。

### 9.3 完整视图、检查点与缓存

分页失败、重复/越界游标、缺失父修订、循环修订、认证失败或已知历史回退均使视图失败；不得据此执行同步删除。重放最多接受 100,000 条记录，达到边界明确失败，不静默截断。该边界需要实际规模证据再扩展，不进行远端垃圾回收或记录压缩。

本机通过受保护设置保存已观察的认证记录摘要。接受新检查点前再次核对最新本机状态，防止并发的旧视图覆盖较新的观察；记录缺失或同 ID 内容改变都不能回退检查点。内存解码缓存可以直接丢弃，必须仍取得完整远端记录并核对当前字节摘要，不用缓存填补远端缺项。新设备没有已知检查点时，仅凭密码无法证明服务端从未隐藏一整段已认证历史。

### 9.4 自动化证据与交付状态

| 场景 | 执行层测试 |
| --- | --- |
| 密码、派生参数、空格/Unicode 固定向量及描述篡改 | `StorageContentPasswordLocationTest` |
| 两端初始化、候选延迟可见、材料缺失、旧清单与孤立对象拒绝 | `StorageContentVaultAccessTest` |
| 对象/记录取消、截断、响应丢失、原操作核对重试 | `StorageContentVaultCommitTest` |
| 修订合并、分支、删除竞争、缺失父修订及目录身份 | `StorageContentHistoryTest` |
| 循环游标、后续页失败及 S3 不完整响应 | `StorageContentPaginationTest`、`KtorS3NetworkClientTest`、`CloudStorageNetworkClientTest` |

上表是格式、提交和故障注入证据，不表示十种协议已完成真实服务验收。当前共用列表、传输、任务、Web 与表单已接入下述路径；新增回归和真实协议仍按实施记录验收，不能仅据原语测试宣称全部完成。当前进度及实际命令见 [实施记录](../../openspec/changes/extend-network-content-encryption/implementation.md)，真实环境缺失的协议不得勾选验收通过。


### 9.5 共用访问与当前操作边界

新密码位置从共用 Network / StorageContentPlatform 入口分类，不能根据文件头猜测是否为普通文件。认证记录决定受管身份；托管对象头部完全损坏、摘要不符、块/尾部认证失败时，读取失败且不替换已有本地目标。普通历史文件即使以 FSPANENC 字节开头，也按其普通身份原样读取。

| 操作 | 密码位置的当前处理 | 对应回归 |
| --- | --- | --- |
| list / stat / 打开 / 下载 | 合并认证逻辑树与历史普通文件，返回稳定内容引用；先解析实际对象与密文长度，完整认证后原子发布 | StorageContentLogicalAccessTest、StorageContentPasswordTransfersTest、StorageContentIoRoutingTest |
| 新建文件 / 上传 / 覆盖受管文件 | 独立对象、操作 ID 与父修订绑定；普通同名目标明确冲突，不能把它静默遮蔽 | StorageContentPasswordTransfersTest、StorageContentIoRoutingTest |
| 同位置重命名 / 移动 | 保留 entryId，追加目录/名称修订；对象和文件密钥不随名称变化 | StorageContentLogicalAccessTest |
| 历史普通目录含受管子项 | 认证目录绑定保存相对物理路径及可用原生 ID；逻辑改名不重写普通文件 | StorageContentLogicalAccessTest |
| 删除目录 | 先完整枚举及核对观察，逐普通文件删除、只删空普通目录，再为认证后代和目录追加删除记录；不递归删除密码命名空间或回收密文对象 | StorageContentLogicalAccessTest |
| 同端/跨端复制与移动 | 原生快速路径不能绕过分类；使用公共验证传输，跨密钥重新加密，目标提交确认后才能删源 | StorageContentIoRoutingTest、逐协议及跨位置真实验收 |
| 原生版本 / 分享 / 恢复 / 修改时间 | 当前密码作用域及其祖先无法安全映射时明确不可用；作用域外和无引用的普通连接保留原行为 | StorageContentIoRoutingTest、NetworkContentEncryptionCapabilitiesTest |
| HTTP/HTTPS 目录 / LinkShare | 保持只读源，通过公共协调器复制到可写目标；不计为内容加密上传协议 | NetworkContentEncryptionReadOnlySourceAcceptanceTest |

任何普通 Network 入口均隐藏或拒绝保留命名空间。不能将逻辑 fsp 引用直接传给原生提供器；缺失内容引用、错位置或已变化的来源明确失败。无密码引用的普通连接沿原协议路径；关闭开关只改变后续新写入，不能把已经准备的任务降为明文。

在途任务保存原操作、目标与源摘要。对象已完整上传时跳过再次原始写入；提交响应丢失时先查询原操作，确认完成后才清理恢复资料。重新授权/撤销账号会使旧解锁失效，显式再次解锁后仍可核对原任务；正常访问令牌刷新不改变解锁归属。

本机连接身份复用现有公开 connectionId；它只隔离本机授权，不参与位置主密钥或密文 AAD。任务端点身份区分位置根、vaultId 和本机引用，排除 enabled 和所有凭据；因此关闭开关不改在途端点，编辑为另一个位置不能使旧任务悄悄转向新目标。前台重试 nonce 只含公开任务身份，沿用现有敏感字符串 vault 原子持久化，不使用异步 Preferences Long；它不包含内容密码、明文密钥或 Runtime 访问令牌。进程异常退出后先核对原操作，不能因恢复索引未落盘而改变加密策略。

上传需要私有明文暂存及密文暂存；下载在完整密文验证及明文临时文件发布前不能替换目标。至少预留约两个文件大小的本机临时空间，跨位置中转或保留已有目标时还会增加；不足或取消必须失败并保留远端原文件。具体峰值和耗时以第 7.3 项实测为准。认证逻辑路径最多 256 段，超限明确失败。
