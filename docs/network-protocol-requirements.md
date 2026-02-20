# 网络协议新增/维护需求清单

本文档汇总当前项目对网络协议（FTP / SFTP / SMB / WebDav / S3）的实现约束与 UI/数据/平台要求，供后续新增协议时对齐。

## 1. 支持的协议与平台

- **协议**：FTP、SFTP、SMB、WebDav（LinkShare 已实现）、S3（使用 Ktor + SigV4）。
- **平台支持**：
  - JS / WASM：**不支持** FTP / SFTP / SMB（协议列表里可显示但禁用，并提示不支持）；**支持 WebDav / S3**。
  - Android / JVM：**支持** FTP / SFTP / SMB / WebDav / S3。
  - iOS：**支持** FTP / SFTP / SMB / WebDav / S3。
- **iOS 实现方式**：
  - FTP：`libcurl`（CInterop）
  - SFTP：`libssh2`（CInterop）
  - SMB：`libsmb2`（CInterop）
  - WebDav：Ktor HTTP 客户端
  - S3：Ktor + SigV4（跨平台实现）

## 2. 功能能力（协议最低要求）

每个网络协议需支持：
- 列表（list）
- 读取（download / read）
- 写入（upload / write）
- 重命名（rename）
- 删除（delete）
- 复制/移动/粘贴（copy/move/paste，要求与本地/网络互通）

## 3. 公共字段与扩展字段

### 3.1 公共字段（NetworkDrive 表 + Network 模型）
- `name`
- `protocol`
- `host`（**包含端口**，例如 `192.168.0.10:445`；WebDav 使用完整 base URL）
- `username`
- `password`
- `pathSeparator`
- `pinned`
- `extras`（BLOB，保存协议扩展字段）

**说明**：
- **端口不单独存储**，必须写进 `host`。
- **pathSeparator**：SMB 默认 `\\`，其他默认 `/`。

### 3.2 扩展字段（必须使用 ProtoBuf）
任何协议的“额外字段”必须进入 `extras`，禁止新增表字段。

当前拆分结构（示例）：
- `FtpDriveExtras(passiveMode, ftpsEnabled, pathEncoding)`
- `SftpDriveExtras(privateKey, knownHosts)`
- `SmbDriveExtras(share, domain)`
- `WebDavDriveExtras(authType, token, tokenHeaderName, tokenPrefix, headers)`
- `S3DriveExtras(bucket, region, endpoint, sessionToken, forcePathStyle)`

S3 账号字段约定：
- `username` = AccessKeyId
- `password` = SecretAccessKey（加密保存）
- `extras.s3.sessionToken` = 临时凭证 Token（可选）

新增协议时：
- 在 `NetworkDriveExtras` 中追加分组数据类
- 用 `@ProtoNumber` 标记字段号
- `extras` 字段始终是 ProtoBuf 编码

## 4. 地址与端口规则

- **端口输入**：不提供独立端口输入框，统一写在地址框里。
- **解析方式**：使用 `parseNetworkAddress`，支持：
  - `host:port`
  - `scheme://host:port`
  - `\\host\share`（SMB）
- **WebDav 例外**：使用完整 URL（含 scheme + 可选 path），不使用 `parseNetworkAddress`。
- **S3 例外**：地址框表示可选自定义 endpoint，允许 `https://host[:port]`；`bucket/region` 由 `extras.s3` 提供。
- **保存**：使用解析后的 `normalizedHost` 作为 `Network.host`（WebDav 保存规范化后的 base URL）。
- **显示**：地址框提示使用 `displayAddress`。
- **提示**：地址不合法时显示“链接地址格式错误”。

## 5. UI 规范

### 5.1 地址输入
地址输入框样式与 LinkShare 一致：
```
OutlinedTextField(
    value = address,
    onValueChange = onAddressChange,
    label = { Text("链接地址") },
    isError = addressError,
    singleLine = true,
    supportingText = {
        if (addressError) {
            Text(addressErrorMessage, color = MaterialTheme.colorScheme.error)
        } else {
            Text("将使用 $resolvedBaseUrl")
        }
    },
    modifier = Modifier.fillMaxWidth()
)
```

### 5.2 新增 / 编辑页
- **测试连接按钮**：使用 `ExtendedFloatingActionButton`（左侧为 Add 图标，右侧为“测试连接”EFAB）。
- **Web 不支持提示**：协议列表中显示但禁用，并显示提示文案（如“Web 平台暂不支持 FTP / SFTP / SMB”）。

## 6. 连接日志

所有网络连接（FTP / SFTP / SMB / S3）需要打印 `LogKit` 日志：
- 连接开始
- 连接成功
- 失败原因（exception message）
- 列表数量

## 7. 数据库 & 加密约束

### 7.1 NetworkDrive 表
当前表结构：
- `id, name, protocol, host, username, password, pathSeparator, pinned, extras`

### 7.2 加密要求（强制）
- `password` 和 `extras` **必须加密存储**。
- **解密失败必须直接报错**（不允许明文回退）。
- 加解密使用 `SymmetricCrypto`。

### 7.3 迁移策略
- 当前项目处于开发阶段：**不做数据库升级/迁移代码**。

## 8. 新增协议流程建议（Checklist）

1. **协议定义**：在 `NetworkProtocol` 中新增协议类型（若需要）。
2. **扩展字段**：在 `NetworkDriveExtras` 中新增分组数据类，并分配 `@ProtoNumber`。
3. **地址解析**：新增协议默认端口 + 使用 `parseNetworkAddress`（WebDav/S3 可按完整 URL 处理，不走该方法）。
4. **UI 表单**：新增协议表单（使用通用地址输入样式 + 支持提示）。
5. **NetworkClient**：实现 `list / download / upload / rename / delete / createFolder / createFile`。
6. **平台实现**：
   - JVM/Android：纯 Kotlin/Java 库实现；S3 使用 Ktor + SigV4
   - iOS：FTP/SFTP/SMB 使用 CInterop（必要时增加 `.def`），WebDav/S3 使用 Ktor
7. **日志**：所有核心操作输出 `LogKit`。
8. **持久化**：`password`/`extras` 必须加密保存。
9. **Web 平台**：FTP/SFTP/SMB 列表显示但禁用，WebDav/S3 可用。

## 9. S3 协议补充（Ktor + SigV4）

- 依赖：使用 Ktor HTTP 客户端与 SigV4 签名实现
- 客户端：
  - Android/JVM/iOS/JS/WASM：统一使用 `KtorS3NetworkClient`（Ktor + SigV4，自签名请求）
- 存储范围：单个 Network 条目绑定一个 bucket（`extras.s3.bucket`）。
- endpoint：`extras.s3.endpoint` 为空时走 AWS 默认 endpoint；不为空时走自定义 endpoint。
- 重命名：S3 无原生 rename，统一采用 copy + delete 语义实现。
- 目录：S3 目录为对象前缀语义，UI 仍按目录树呈现。
- 大文件断点续传（Ktor S3 客户端）：
  - 下载：支持 `Range` 续传，检测本地已下载偏移后只请求剩余字节。
  - 上传：支持 Multipart Upload 续传，使用本地状态文件保存 `uploadId` 与已完成分片，重试时仅上传缺失分片。
  - 说明：JS/WASM 端是否可实际上传/下载仍取决于 Web 平台 `FileUtils` 能力（当前本地文件读写能力受限）。

---

如需补充协议参数（例如 OAuth、证书、Token），一律放入 `extras`（ProtoBuf），并遵循加密要求。
