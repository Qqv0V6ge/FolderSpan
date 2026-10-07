# FolderSpan 安全审计报告（第十六轮）

- 审计日期：2026-10-04
- 审计范围：全仓（`app/`、`core/`、`proMain/`），非仅当前分支 diff
- 焦点：第十五轮修复之后仍开放的 Web UI 平台读路径、静态资源根、设备签名、出站连接、监听器，以及命令执行、反序列化、Android 导出组件和密钥落点
- 前置：
  - 第一轮见 [2026-08-21 全仓安全审计报告](2026-08-21-security-audit-report.md)（FS-01～FS-05 已修复，FS-06 误报）
  - 第二轮见 [2026-08-21 全仓安全审计报告（第二轮）](2026-08-21-security-audit-round-2.md)（FS-07～FS-10 已修复）
  - 第三轮见 [2026-08-21 全仓安全审计报告（第三轮）](2026-08-21-security-audit-round-3.md)（FS-11～FS-16 已修复）
  - 第四轮见 [2026-08-22 全仓安全审计报告（第四轮）](2026-08-22-security-audit-round-4.md)（FS-17～FS-20 已修复）
  - 第五轮见 [2026-08-23 全仓安全审计报告（第五轮）](2026-08-23-security-audit-round-5.md)（FS-21～FS-27 已修复）
  - 第六轮见 [2026-08-23 全仓安全审计报告（第六轮）](2026-08-23-security-audit-round-6.md)（FS-28 已修复）
  - 第七轮见 [2026-08-23 全仓安全审计报告（第七轮）](2026-08-23-security-audit-round-7.md)（FS-29～FS-31 已修复）
  - 第八轮见 [2026-08-23 全仓安全审计报告（第八轮）](2026-08-23-security-audit-round-8.md)（FS-32～FS-37 已修复）
  - 第九轮见 [2026-08-23 全仓安全审计报告（第九轮）](2026-08-23-security-audit-round-9.md)（FS-38～FS-44 已修复）
  - 第十轮见 [2026-08-24 全仓安全审计报告（第十轮）](2026-08-24-security-audit-round-10.md)（技能面 CSRF/XSS 等无新登记）
  - 第十一轮见 [2026-08-24 全仓安全审计报告（第十一轮）](2026-08-24-security-audit-round-11.md)（FS-45 / FS-46 已修复）
  - 第十二轮见 [2026-08-24 全仓安全审计报告（第十二轮）](2026-08-24-security-audit-round-12.md)（整数溢出/拷贝 IDOR 等无新登记）
  - 第十三轮见 [2026-09-02 全仓安全审计报告（第十三轮）](2026-09-02-security-audit-round-13.md)（FS-47 已修复于 `2b3d6874ab`）
  - 第十四轮见 [2026-09-03 全仓安全审计报告（第十四轮）](2026-09-03-security-audit-round-14.md)（FS-48 已修复）
  - 第十五轮见 [2026-10-04 全仓安全审计报告（第十五轮）](2026-10-04-security-audit-round-15.md)（FS-49 / FS-50 已修复）
- 方法论：Claude Marketplaces 插件 `cybersecurity-skills@anthropic-cybersecurity-skills`（v1.3.0）
  覆盖技能：`performing-directory-traversal-testing`、`performing-web-application-penetration-test`、`testing-api-security-with-owasp-top-10`、`testing-cors-misconfiguration`、`testing-websocket-api-security`、`exploiting-websocket-vulnerabilities`、`performing-ssrf-vulnerability-exploitation`、`exploiting-idor-vulnerabilities`、`testing-for-xss-vulnerabilities`、`performing-android-app-static-analysis-with-mobsf`、`conducting-mobile-app-penetration-test`、`exploiting-insecure-data-storage-in-mobile`、`implementing-secret-scanning-with-gitleaks`、`performing-cryptographic-audit-of-application`、`implementing-semgrep-for-custom-sast-rules`、`performing-sca-dependency-scanning-with-snyk`、`testing-jwt-token-security`、`testing-for-broken-access-control`、`testing-for-host-header-injection`、`testing-for-sensitive-data-exposure`、`performing-security-headers-audit`、`testing-android-intents-for-vulnerabilities`
- 约束：本报告不含攻击载荷或 exploit PoC。折叠区内的「验证代码」只断言安全属性。
- 威胁模型：局域网邻机、同机其它用户或恶意网页、已登录 Web UI 会话被盗用、宿主文件系统及远端 SFTP/SMB 共享上预先放置的符号链接。本机 Web UI 按产品设计对局域网可达，访问密钥属于用户。宿主文件系统上的符号链接不是可信边界。
- 报告来源：原 `round-16`、`round-17` 两个文件来自同一轮扫描，统一归入第十六轮报告。本轮登记 FS-51（本地 Web UI 文件读入口）与 FS-52（远端 SFTP/SMB 客户端），属于同类链接路径问题的不同后端。
- 原始审计上下文保留在各发现中；2026-10-04 的修复与验证记录分别列出。此次合并没有重新执行全仓审计。

## 审计发现总览

本轮扫描同时登记本地 `/files` 读入口的 FS-51 与远端 `/networks` 客户端的 FS-52。FS-51 及 FS-52 的 JVM/Android 实现已于 2026-10-04 修复；两个文件的编号不代表先修复 FS-51、再通过另一轮扫描发现 FS-52。下面的缺陷描述保留修复前上下文，当前实现与验证结果见各自记录。

路径都以 `/api/web-ui/platform` 为前缀。修复保证对协议可观测的预置符号链接/重解析点逐组件拒绝，正常文件操作与链接条目元数据列举保留。没有增加“用户选定目录”的根沙箱，也不改变远端账号权限。

| ID | 严重度 | 类别 | 标题 | 状态 |
| --- | --- | --- | --- | --- |
| FS-51 | 高 | path_traversal / symlink | 本地文件内容、信息、详情与目录读入口在规范路径解析前缺少逐组件链接检查 | 已修复 |
| FS-52 | 高 | path_traversal / symlink | SFTP/SMB 远端读写与变更入口跟随预置链接 | JVM/Android 已修复；平台覆盖及 SMB 服务端透明解析限制见验证边界 |

---

## FS-51：平台读路径跟随父目录符号链接

* 严重度：高
* 类别：path_traversal / symlink
* 修复状态：已修复（2026-10-04），以下描述保留修复前审计上下文。
* 位置：
  - `core/src/jvmMain/kotlin/com/folderspan/service/webui/WebUiPlatform.jvm.kt`（`GET /files/info` 约 142–144 行、`GET /files/details` 约 146 行、`POST /files/directories` 约 170–172 行、`GET /files/content` 约 236–242 行：不传 `rejectSymbolicLinks = true`，直接调用 `FileUtils` 或 `LocalFileEndpointGateway`）
  - `core/src/commonMain/kotlin/com/folderspan/service/mcp/file/LocalFileEndpointGateway.kt`（`requireOrdinaryPath` 约 174–184 行：`resolveCanonicalPath` 后只对真实路径做敏感检查，不拒绝中间符号链接）
  - `core/src/jvmMain/kotlin/com/folderspan/utils/PathUtils.jvm.kt`（`resolveCanonicalPath` 约 116–130 行：存在的路径返回 `toRealPath()`）
  - `core/src/jvmMain/kotlin/com/folderspan/service/mcp/file/LocalFileDirectory.jvm.kt`（约 23 行 `Files.newDirectoryStream`：打开的是已解析的真实目录）
  - `core/src/jvmMain/kotlin/com/folderspan/utils/NoFollowFileChannels.kt`（约 36–39 行：`NOFOLLOW_LINKS` 只作用于打开的叶子）
  - 对照：同文件 `append`、`mkdirs`、`mkdir`、`create`、`rename`、`delete`、`tree`、范围写入已经传 `rejectSymbolicLinks = true`。敏感路径规则见 `SensitiveFileAccessPolicy.jvm.kt`，只覆盖应用数据目录、缓存和数据库，不覆盖其余宿主路径。
* 置信度：0.9

### 描述

第十五轮的逐组件检查只挂在写入、建目录和删除上。读取、详情和目录列举仍走网关的 canonical 契约。该契约先把路径解析成真实路径，再判断真实路径是不是敏感路径。一个指向普通目录的符号链接，其真实路径不在敏感规则内，因此通过检查。

`NOFOLLOW_LINKS` 补不上这个缺口。打开 `link/file.txt` 时，它只要求 `file.txt` 本身不是符号链接。JDK 21 上，父目录为符号链接、叶子为普通文件时，带 `NOFOLLOW_LINKS` 的 `FileChannel.open` 仍能打开并读出目标内容；`Files.isSymbolicLink` 对这个叶子返回 false。`Files.newDirectoryStream` 同样列出链接目标里的条目，并把它们标成普通文件。

因此已登录会话只要能引用一个预先放置的目录符号链接，就可以列出并读取该链接指向的普通目录。同会话对同一路径的追加、创建和删除会被拒绝。

### 影响

- 已登录会话（或盗用该会话令牌的调用方）可借助预先放置的目录符号链接，读取用户选定目录之外的普通文件，并列出目标目录。
- 敏感路径和 `/proc/self/root` 这类受限别名仍会被拒绝；缺口在规则未覆盖的其余宿主路径。
- 叶子本身是符号链接时，`NOFOLLOW` 会拒绝直接打开；先解析成真实路径后再打开则不再受这层保护。本缺陷的可利用点是父目录链接，不依赖叶子链接。

### 证据

回归 `WebUiSecurityRegressionTest.mutationsRejectParentLinksIncludingMissingAndDotPaths` 增加了两条只检查拒绝的断言：父目录为符号链接时，目录列举和内容读取都不得返回 2xx。修复前分别执行，目录列举断言失败于 `WebUiSecurityRegressionTest.kt:85`，内容读取断言失败于 `WebUiSecurityRegressionTest.kt:86`，两者实际均返回成功。同一测试里，同一父链接下的追加、建目录和整树删除仍返回 403，目标文件内容不变。

JDK 21 本地行为核对（临时目录，不含业务请求）：父目录链接下的普通文件，`FileChannel.open(..., NOFOLLOW_LINKS)` 读出目标内容；同一文件的叶子链接被 `NOFOLLOW_LINKS` 拒绝；`Files.newDirectoryStream` 列出链接目标中的文件且 `isSymbolicLink` 为 false。`Files.walkFileTree` 对目录链接只访问链接本身，不支持把本项扩大到整树删除。

<details>
<summary>修复方案</summary>

1. `GET /files/info`、`GET /files/details`、`GET /files/content`、`POST /files/directories` 与写路径使用同一逐组件检查：从根到叶子，每一级 `NOFOLLOW_LINKS` 读取属性，符号链接或非常规节点直接拒绝。
2. 不要把 `toRealPath()` 的结果再交给文件读取。真实路径解析会先穿过父目录链接，随后的叶子 `NOFOLLOW` 不再能发现它。
3. `LocalFileEndpointGateway.requireOrdinaryPath` 在 Web UI 读路径上不能单独作为边界。它的现有契约允许读取普通链接目标；平台读接口需要在进入网关前完成逐组件拒绝。
4. 目录列举对传入路径本身拒绝符号链接。列举结果里可以继续返回链接条目的元数据，但不得打开该链接去列举目标目录。
5. 敏感路径规则保持为纵深防御，不把它当作符号链接边界。

</details>

<details>
<summary>防御性验证代码（只断言拒绝，不含攻击载荷）</summary>

断言只检查安全属性：父目录为符号链接时，目录列举和内容读取不得返回成功，响应体不得包含目标文件内容。不打印访问密钥、会话令牌或文件内容。

```kotlin
val listed = fixture.request(
    "POST",
    "$WEB_UI_PLATFORM_PATH/files/directories",
    token,
    fixture.pathBody(link.toString()),
)
assertTrue(listed.statusCode !in 200..299)
val read = fixture.request(
    "GET",
    "$WEB_UI_PLATFORM_PATH/files/content?path=${encodeWebUiQuery(link.resolve("file.txt").toString())}&offset=0&length=16",
    token,
)
assertTrue(read.statusCode !in 200..299)
assertFalse((read.body as? LinkShareHttpResponseBody.Bytes)?.bytes?.decodeToString()?.contains("original") == true)
```

</details>

---

## FS-52：远程协议客户端跟随符号链接

* 严重度：高
* 类别：path_traversal / symlink
* 修复状态：Web UI JVM Runtime 与 Android 客户端已修复（2026-10-04），以下描述保留修复前审计上下文。
* 位置：
  - `core/src/jvmMain/kotlin/com/folderspan/service/webui/WebUiNetworkPlatform.kt`（`POST /networks` 约 36–43 行用调用方配置建连；`POST /networks/directories` 约 45–49 行、`POST /networks/download` 约 67–108 行、`POST /networks/mkdir|create|delete|rename|copy` 约 60–66 行把 `input.path` 原样交给客户端）
  - `core/src/jvmMain/kotlin/com/folderspan/service/network/SftpNetworkClient.kt`（`list` 约 143–168 行 `client.readDir`；`downloadByChunks` 约 190–203 行 `client.read`；`uploadFromSource` 约 224–238 行 `client.write`；`normalizePath` 约 285–290 行只做分隔符替换和词法段检查）
  - `core/src/jvmMain/kotlin/com/folderspan/service/network/SmbNetworkClient.kt`（`downloadByChunks` 约 134–156 行、`list` 约 75–104 行；`connectShare` 约 39 行 `SmbConfig.builder().withSigningRequired(true).build()`，未关闭符号链接解析）
  - `core/src/commonMain/kotlin/com/folderspan/service/network/NetworkPathSafety.kt`（`isUnsafeNetworkPathSegment` 约 6–11 行只拒绝空段、`.`、`..`、分隔符和 NUL）
  - 依赖：`org.apache.sshd:sshd-sftp` 2.19.0（`gradle/libs.versions.toml` 约 59 行）、`com.hierynomus:smbj` 0.15.0（同文件约 60 行）
* 置信度：0.9

### 描述

本轮扫描发现本地与远端文件入口均缺少对应的链接检查，分别登记为 FS-51、FS-52。FS-51 修复在本地读入口接入从根到叶子的 `NOFOLLOW_LINKS` 检查；FS-52 修复前，远程入口没有对应检查。`NetworkPathSafety` 只看路径字符串，一个名为 `link` 的条目既不是 `.` 也不是 `..`，会被当成普通路径放行。

SFTP 侧，客户端的 `read` 与 `readDir` 发送的是 `SSH_FXP_OPEN` 和 `SSH_FXP_OPENDIR`。这两条请求按路径打开，服务端会先解析路径上的符号链接。`lstat` 能看出该节点是链接，但下载和列目录都不用 `lstat`。本机用项目锁定的 Apache SSHD 2.19.0 起了一个只监听本地回环的 SFTP 子系统核对：对指向普通文件的链接，`lstat` 报链接，`read` 返回目标内容；对指向目录的链接，`readDir` 返回目标目录的条目；对「链接目录/文件」这种路径，`read` 同样返回目标内容。

SMB 侧，`downloadByChunks` 用空的 `SMB2CreateOptions` 打开文件，没有带 `FILE_OPEN_REPARSE_POINT`。smbj 0.15.0 在 `Connection.connect` 里无条件安装 `SymlinkPathResolver`：创建请求若返回 `STATUS_STOPPED_ON_SYMLINK`，解析器取出链接目标，换成目标路径再创建一次。因此打开共享内的链接文件或链接目录，实际落到链接目标。列举把重解析点标成 `isSymbolicLink = true`，但下载、上传和删除不看这个标记。

FTP 与 WebDAV 不在本项内。FTP 没有统一的链接语义，WebDAV 的列举来自服务端返回的 href，现有代码已拒绝含 `..` 的条目。

### 影响

- 已登录会话（或盗用该会话令牌的调用方）连接一个含有预先放置符号链接的 SFTP 或 SMB 共享时，可以读取、列出或写入该链接指向的其它位置。
- 链接目标仍受远端账号自身权限约束，不能凭空越过共享的访问控制。缺口是路径经链接转向其它位置，与接口拒绝链接的策略不一致；客户端原本就没有选定目录根沙箱。
- 本地与远端入口是同轮扫描发现的两条独立调用路径；修复需要分别落实链接拒绝策略。

### 证据

SFTP 行为由本机程序核对，不依赖业务请求。程序使用仓库锁定的 `sshd-sftp-2.19.0`，在临时目录建立 `secret.txt`、`outside/hidden.txt`，以及分别指向二者的 `link-file`、`link-dir`，服务端只绑定 `127.0.0.1` 的临时端口，结束后关闭。结果：

| 路径 | lstat | read / readDir |
| --- | --- | --- |
| `link-file` | 符号链接 | `read` 返回目标文件内容 |
| `link-dir` | 符号链接 | `readDir` 返回目标目录条目 |
| `link-dir/hidden.txt` | 普通文件 | `read` 返回目标文件内容 |

SMB 行为核对的是 `smbj-0.15.0-sources.jar`。`Connection` 约 152 行固定构造 `SymlinkPathResolver`；`SymlinkPathResolver.resolve` 在状态码为 `STATUS_STOPPED_ON_SYMLINK` 时用链接目标替换路径并回调重新创建。`SmbNetworkClient` 没有任何调用点传入 `FILE_OPEN_REPARSE_POINT`。初次审计没有 SMB 服务，未做在线往返；此次修复补充了真实 Samba 协议验证，结果见 FS-52 修复记录。

<details>
<summary>修复方案</summary>

1. SFTP 在 `read`、`readDir`、`write`、`mkdir`、`remove`、`rename` 之前，对路径每一级做 `lstat`。任一级 `isSymbolicLink` 为真就拒绝，不再发送 `SSH_FXP_OPEN`。只拒绝最终叶子不够：`link-dir/hidden.txt` 的叶子不是链接。
2. SMB 打开文件和目录时带上 `FILE_OPEN_REPARSE_POINT`，让创建停在重解析点而不是跟随。smbj 的 `SymlinkPathResolver` 是库内固定行为，单靠调用方标记不一定够；若带标记后仍解析到目标，改为在打开前用同一标记读取属性，属性含重解析点则直接拒绝。
3. 列举可以继续返回链接条目的元数据，与本地目录列举一致。下载、上传、删除、重命名和复制不得打开该条目。
4. 不要用「路径字符串不含 `..`」代替上述检查。链接的名字本身是合法路径段。
5. FTP 与 WebDAV 维持现状，不把词法检查扩成协议无关的链接拒绝。

</details>

<details>
<summary>防御性验证代码（只断言拒绝，不含攻击载荷）</summary>

断言只检查安全属性：远端路径经过符号链接时，下载不得返回目标内容，列目录不得返回目标目录的条目。不打印账号、口令或文件内容。SFTP 复用 `SftpNetworkClientTest` 里已有的嵌入式服务器。

```kotlin
val listed = client.list("link-dir")
assertTrue(listed.isFailure)
val read = client.downloadByChunks("link-file", 64) { _, _ -> Result.success(Unit) }
assertTrue(read.isFailure)
val nested = client.downloadByChunks("link-dir/hidden.txt", 64) { _, _ -> Result.success(Unit) }
assertTrue(nested.isFailure)
```

</details>

---

## 本轮复核但未单开的项

这些项减小以后踩坑，但原始审计未确认独立于 FS-51 / FS-52 的可利用路径，不另分配编号。

1. **出站 HTTP 与未钉扎设备连接仍无目标白名单**：`WebUiOutboundHttp` 拒绝 URL 内嵌凭据并过滤 Host、Content-Length、Transfer-Encoding，Ktor CIO 默认不走代理，`followRedirects = false`。`POST /devices/connect` 在 `fingerprint == null` 时仍走未钉扎连接。两者都要求已登录会话，产品需要连接用户指定的主机。链路本地与云元数据地址建议做拒绝列表，第十五轮已记录，本轮不重复开洞。
2. **`POST /devices/sign` 可签任意字节**：仍只在已登录会话内，签的是本机设备身份。建议限制为已登记的握手消息格式，不另编号。
3. **静态资源响应头不完整**：`WebUiRequestHandler.securityHeaders` 只返回 `Cache-Control: no-store` 与 `X-Content-Type-Options: nosniff`，没有 `Content-Security-Policy`、`X-Frame-Options` 或 `Referrer-Policy`。分享服务 `LinkShareHttpHeaderPolicies` 已有这三项。文档根仍由启动方指定，不接受远程改写。`PathWebUiDocumentRoot` 的文档根或中间目录为符号链接时，词法前缀检查仍成立；根由 Gradle 的 Web 构建目录或启动方的 `folderspan.webUi.root` 指定，不接受远程请求改写。建议解析真实路径并拒绝根内符号链接，同时补充这些响应头。
4. **登录无失败限速**：`POST /api/web-ui/login` 失败只返回 401，没有计数、退避或锁定。口令是 256 位随机值，在线穷举不成立；建议仍加上限速，避免把登录口变成局域网内的免费探测点。
5. **明文 HTTP 仍在局域网可达**：`WebUiHttpService` 保持 `allowPlainHttpOnLan = true`。这是第十五轮保留的产品风险，收紧 CORS 不替代传输加密。
6. **Android 明文流量**：`network_security_config.xml` 的 `base-config` 允许明文，注释说明局域网分享、MCP 与 WebDAV/S3 需要 HTTP。只信任系统 CA，用户 CA 仅 `debug-overrides`。与第 5 项同属产品取舍。
7. **Android 导出组件**：`MainActivity` 的 `ACTION_VIEW` 仍要求 `content` URI 且运行时持有读授权；`FileProvider` 未导出，路径表不含 `root-path`；`allowBackup="false"`，数据提取规则排除文件、数据库、偏好和外部存储。Shizuku provider 受 `INTERACT_ACROSS_USERS_FULL` 保护。Boot receiver 与前台服务未导出。
8. **命令执行**：DPI 探测和桌面自启动使用固定程序及固定参数。Android `su` 探测同样是固定命令。
9. **反序列化、XML 与 SQL**：未发现 `ObjectInputStream` 或 `XMLDecoder`。唯一的 `DocumentBuilderFactory` 在 `LinuxDesktopDpiSupport.parseGnomeMonitorsXmlScale`，解析的是本机 GNOME 显示器配置，且异常被吞掉；建议补上外部实体与 DTD 禁用，不构成远程入口。SQLite 探测语句是固定字面量。
10. **加密**：口令与令牌哈希用 SHA-256，比较走 `constantTimeTokenHashEquals`。`AES/ECB/NoPadding` 只实现 AES-GCM 的单块加密，输入固定 16 字节。会话令牌 128 位 `SecureRandom`，设备密钥 RSA 2048。Web UI 口令只存哈希，一次性口令只在首次初始化时进入本地运行日志。仓库内未发现可用的云密钥或私钥材料。
11. **XSS 与开放重定向**：Web 入口的 `innerHTML = ""` 清空的是空字符串。通知 Markdown 链接只接受 `http(s)` 或受控路由前缀，图片只加载 `http(s)`。未发现把请求参数直接写进 HTML 的位置。
12. **既往轮次及本轮的加固建议**（`Service-Worker-Allowed`、分享 CORS 允许头白名单、SMB signing 之外的加固、拷贝控制绑 token、Shizuku uid 校验）仍建议做，不另登记漏洞编号。

## FS-51 修复与验证记录（2026-10-04）

- 修复前回归：`WebUiSecurityRegressionTest.mutationsRejectParentLinksIncludingMissingAndDotPaths` 在补上读路径拒绝断言后失败。目录列举与内容读取两条断言分别失败，确认父目录链接下两者均返回成功。写路径断言未失败。
- 本次修复前再次运行同一回归，目录列举拒绝断言失败；修复后原回归通过，目录列举和内容读取均不能再经预置父目录链接返回成功。
- 修复边界：`GET /files/info` 启用 `checkedPlatformPath(..., rejectSymbolicLinks = true)`，保留 `FileUtils.getFile` 的目录子项数量语义；`GET /files/details`、`GET /files/content` 与 `POST /files/directories` 复用 `checkedFileEndpointPath`。检查发生在网关规范路径解析之前，后续操作使用检查返回的路径，内容读取的元数据与范围读取使用同一路径，EOF 空响应同样先检查。
- 新增 `readsRejectParentLeafAndDanglingLinksBeforeCanonicalization`，覆盖四个入口的父目录链接、多级父目录、叶子链接、悬空链接、链接下缺失文件和空文件链接；另外覆盖网关去除首尾空白后的路径，以及含点组件的拒绝路径。可解析的链接路径返回 403，响应不含链接目标文件内容。
- 新增 `ordinaryReadsKeepMetadataRangesAndLinkEntryListing`，确认普通文件元数据和详情、目录元数据的原有大小语义、合法点路径的 info、范围读取与 EOF、非法范围和缺失 info 的错误语义，以及含链接子项的目录列举保持正常。列举只返回链接条目元数据，不展开目标目录。
- 独立补丁复核未发现预置链接的残留绕过，但发现普通文件作为父节点时可能把原网关的 403 变成 500。新增 `readsKeepPermissionDeniedForNonDirectoryAncestors` 实测确认候选补丁返回 500；随后在逐组件检查中明确拒绝非目录中间节点，最终回归确认原 403 语义恢复，普通文件叶子仍可读取。
- 兼容性：共享 `LocalFileEndpointGateway` 的普通链接目标读取契约，以及 Web UI 的 `/files/symlink`、`/files/canonical` 查询能力保持原有行为；本修复约束传入读路径的链接组件，没有引入选定目录根沙箱。
- 验证结果：JVM 主源码与测试编译通过；安全回归 9 项全部通过；最终 Web UI、路径工具和文件网关专项共 50 项全部通过，0 失败、0 错误、0 跳过。`git diff --check` 通过。
- Gradle 使用 `--no-daemon`，各次命令结束后根进程及本次子进程均已确认退出。

验证命令（含修复前复现、候选补丁兼容回归和最终通过检查）：

```bash
./gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=2 \
  :core:jvmTest --tests 'com.folderspan.service.webui.WebUiSecurityRegressionTest.mutationsRejectParentLinksIncludingMissingAndDotPaths'
./gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=2 \
  :core:compileTestKotlinJvm
./gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=2 \
  :core:jvmTest --tests 'com.folderspan.service.webui.WebUiSecurityRegressionTest'
./gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=2 \
  :core:jvmTest --tests 'com.folderspan.service.webui.WebUiSecurityRegressionTest.readsKeepPermissionDeniedForNonDirectoryAncestors'
./gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=2 \
  :core:jvmTest --tests 'com.folderspan.service.webui.*' \
  --tests 'com.folderspan.utils.PathUtilsJvmTest' \
  --tests 'com.folderspan.service.mcp.file.FileEndpointGatewayTest'
git diff --check
```

FS-51 单独修复阶段验证了预置链接及正常 JVM 路径行为；本次合并阶段的复验与整体边界见下文。

## FS-52 修复与验证记录（2026-10-04）

- 结果：`fixed`。攻击者可控的远端路径从 Web UI `/networks` 进入协议客户端，在 SFTP `read/readDir/write/remove/rename/copy` 或 SMB 创建句柄处访问目标。检查放在 JVM/Android 客户端层，覆盖 Web UI 普通连接、独立传输连接和本机调用方；没有修改公共协议、会话密钥或信任策略。
- SFTP：所有操作在同一连接上逐组件 `lstat`，拒绝链接、未知/非常规节点及非目录中间节点。新增目标只允许最终叶子缺失；缺失父目录和其它属性错误仍失败。相对路径只解析会话工作目录，然后检查并使用绝对路径，不解析请求路径的链接目标。空路径使用协议根 `/`，首尾分隔符和反斜杠表示经检查后使用；目录列举保留原有相对条目路径表示。普通下载先检查远端路径，再打开本地目标，避免拒绝时截断本地文件。
- SMB：新增 `NoFollowSmbDiskShare`，使用 `PathResolver.LOCAL` 拒绝 smbj 的符号链接目标重定向。逐组件以 `FILE_OPEN_REPARSE_POINT` 打开并从句柄读取属性，拒绝任意重解析点和非目录父节点；实际文件/目录打开也带该选项。覆盖 `open`、目录租约分支的 `openDirectory` 及所有列举重载汇合的 `list`，包括缓存命中；库内部递归删除子项也经过检查。重命名显式检查源、目标，目标允许最终叶子缺失。包装共享复用原 `TreeConnect`，仍由原 `SMBClient` 管理关闭。
- 修改文件：JVM/Android 的 `SftpNetworkClient.kt`、`SmbNetworkClient.kt`，以及两份新增 `NoFollowSmbDiskShare.kt`。
- 新增测试：`RemoteSymbolicLinkAssertions.kt`、`SftpSymbolicLinkSecurityTest.kt`、`SmbSymbolicLinkSecurityTest.kt`。共同矩阵覆盖叶子、父目录、悬空与循环链接的流式/普通下载和上传、列举、创建、删除、复制双方、重命名双方，以及新建目标、普通传输和目录操作。SFTP 覆盖 v3/v6、相对路径及分隔符变体；SMB 另覆盖递归目录里的重解析点，以及大小写敏感共享中 `ordinary` / `ORDINARY` 的目录租约缓存别名。
- 修复前复现：SFTP 新回归在 `stream read /file-link: null` 处失败，说明读取成功；SMB 测试夹具最初因容器挂载权限失败，纠正专用夹具权限后在 `stream read /fs52-<随机目录>/file-link: null` 处失败，说明读取成功。两者均先通过普通文件读取与链接元数据对照。SMB 使用独立回环 Samba 4.23.8，通过 `FSCTL_SET_REPARSE_POINT` 创建真实链接，并通过 `FSCTL_GET_REPARSE_POINT` 确认标签。
- 独立候选补丁复核发现目录租约缓存直接返回列表时可绕过打开检查：库缓存把路径转小写，大小写敏感共享的普通目录与链接可能命中同一条目。经源码核对后新增预热缓存的链接拒绝回归，候选补丁实测在“目录缓存不得绕过链接检查”处失败，确认无需并发替换即可复现；随后将检查收口到共享的通用列举入口，连库内部递归列举一起覆盖。
- 有序验证：先检查补丁及 `git diff --check`，JVM 主源码/测试与 Android 主源码编译通过；随后两项安全矩阵测试通过，原读取不再成功且无下载/上传回调，本地下载目标和远端普通目标保持不变；最后运行正常操作、现有会话复用、并发传输、主机密钥、服务端复制、取消、Web UI、路径与网关专项，共 **82 项全部通过，0 失败、0 错误、0 跳过**。
- Gradle 全部使用 `--no-daemon`，每次命令的根进程及本次子进程均确认退出。SMB 使用本次独立容器，验证结束后已停止并删除；现有用户服务没有改动。

编译与安全矩阵命令：

```bash
./gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=2 \
  :core:compileTestKotlinJvm :core:compileAndroidMain
./gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=2 \
  :core:compileTestKotlinJvm :core:compileAndroidMain :core:jvmTest \
  --tests 'com.folderspan.service.network.SftpSymbolicLinkSecurityTest' \
  --tests 'com.folderspan.service.network.SmbSymbolicLinkSecurityTest'
```

修复前同样执行两项矩阵（仅 `:core:jvmTest`）；SFTP/SMB 因链接读取成功而失败。SMB 在线测试需要支持目录租约、`case sensitive = yes` 的专用 Samba 4.23+ 服务器及共享本地挂载点，并设置 `FOLDERSPAN_TEST_SMB_ENDPOINT`、`FOLDERSPAN_TEST_USER`、`FOLDERSPAN_TEST_PASSWORD`、`FOLDERSPAN_TEST_SMB_SHARE`、`FOLDERSPAN_TEST_SMB_SHARE_DIRECTORY`；未配置时测试会跳过。本次已配置并实际运行，凭据只用于临时测试服务。

最终复验命令：

```bash
./gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=2 \
  :core:jvmTest \
  --tests 'com.folderspan.service.network.Sftp*' \
  --tests 'com.folderspan.service.network.SmbSymbolicLinkSecurityTest' \
  --tests 'com.folderspan.service.network.NetworkSessionReuseIntegrationTest.smbReusesAuthenticationAcrossListingsAndNestedTransfers' \
  --tests 'com.folderspan.service.network.NetworkSessionCacheTest' \
  --tests 'com.folderspan.service.network.NetworkClientTest' \
  --tests 'com.folderspan.service.network.NetworkStreamCancellationTest' \
  --tests 'com.folderspan.service.network.JvmServerSideCopySupportTest' \
  --tests 'com.folderspan.service.network.LocalUploadSourceJvmTest' \
  --tests 'com.folderspan.service.webui.*' \
  --tests 'com.folderspan.utils.PathUtilsJvmTest' \
  --tests 'com.folderspan.service.mcp.file.FileEndpointGatewayTest'
git diff --check
```

## 验证边界

- 对预置、协议可观测的链接/重解析点完成了验证；没有证明“检查到打开之间并发替换目录”具有原子性。SFTP 的 `lstat` 与后续操作仍是分开的协议请求。
- SMB 服务器属于信任边界。若服务器透明解析 POSIX 链接、忽略 `FILE_OPEN_REPARSE_POINT`，并把目标报告为普通文件，客户端无法从相同协议响应识别隐藏链接，需由服务器禁用链接跟随或导出受限共享。本次实际确认 Samba 4.23.8 默认可把原生 POSIX 链接列为普通条目；回归使用显式 SMB 重解析点，不能据此声称所有 Samba 配置都提供相同的可观测性。[SMB2 创建选项规范](https://learn.microsoft.com/en-us/openspecs/windows_protocols/ms-smb2/8c61e928-9242-44ed-96a0-98d1032d0d39)、[Samba 重解析点测试](https://github.com/samba-team/samba/blob/master/python/samba/tests/smb2symlink.py)。
- 平台覆盖：Desktop/Headless 与 Web UI Runtime 使用已修复的 JVM 客户端，JS/Wasm 浏览器经 HTTP 调用该 Runtime；Android 独立实现已同步修复并编译验证。后续静态核对发现 iOS 的 libssh2/libsmb2 独立实现也缺少对应的逐组件检查，尚未修复，不能将本次结果表述为全平台完成。
- 未执行完整浏览器端到端、Windows SMB 在线测试、Android 设备测试、iOS 构建或 iOS 协议运行验证。
