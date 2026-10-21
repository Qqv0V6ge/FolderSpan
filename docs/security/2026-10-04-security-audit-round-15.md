# FolderSpan 安全审计报告（第十五轮）

- 审计日期：2026-10-04
- 审计范围：全仓（`app/`、`core/`、`proMain/`），非仅当前分支 diff
- 焦点：第十四轮之后新增的 Web UI / Headless Runtime 平台 HTTP 边界（登录与会话、静态资源、本机文件操作、出站 HTTP、设备通道、监听器），以及此前各轮已覆盖面是否回退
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
- 方法论：Claude Marketplaces 插件 `cybersecurity-skills@anthropic-cybersecurity-skills`（v1.3.0）
  覆盖技能：`performing-directory-traversal-testing`、`performing-web-application-penetration-test`、`testing-api-security-with-owasp-top-10`、`testing-cors-misconfiguration`、`testing-websocket-api-security`、`exploiting-websocket-vulnerabilities`、`performing-ssrf-vulnerability-exploitation`、`exploiting-idor-vulnerabilities`、`testing-for-xss-vulnerabilities`、`performing-android-app-static-analysis-with-mobsf`、`conducting-mobile-app-penetration-test`、`exploiting-insecure-data-storage-in-mobile`、`implementing-secret-scanning-with-gitleaks`、`performing-cryptographic-audit-of-application`、`implementing-semgrep-for-custom-sast-rules`、`performing-sca-dependency-scanning-with-snyk`、`testing-jwt-token-security`
  说明：图索引（codebase-memory-mcp）指向 `develop`，与当前 worktree HEAD 不一致，本轮关键路径直接读源文件核对，不以图索引行号为准。
- 约束：本报告不含攻击载荷或 exploit PoC。折叠区内的「验证代码」均为防御性回归测试（断言安全属性）。
- 威胁模型：局域网邻机、同机其它用户或恶意网页、已登录 Web UI 会话被盗用、宿主文件系统上预先放置的符号链接。本机 Web UI 按产品设计对局域网可达，访问密钥属于用户。宿主文件系统上的符号链接不是可信边界，平台文件操作必须拒绝经符号链接到达选定路径之外的读写删。
- 本轮只登记相对 FS-01～FS-48 **新类型**、置信度约 ≥0.8、有可利用路径的问题。已落地项、已排除项与产品明确文档化的行为不重复开洞。

## 审计发现总览

对照第十四轮（FS-48 已修）复核了 Web UI 平台 HTTP 边界。登录口令以哈希保存并用常量时间比较；会话令牌 128 位随机、放在请求头而不是 cookie；静态资源路径拒绝 `..` 与 `.`，磁盘根再做 `startsWith` 校验；文件读写主路径走 `LocalFileEndpointGateway`，有敏感路径与符号链接拒绝；出站 HTTP 拒绝 URL 内嵌凭据并过滤 Host / Content-Length / Transfer-Encoding；设备 TLS 私钥只用于签名、不外发。

两条新路径没有等价闸门，登记 FS-49、FS-50。

| ID | 严重度 | 类别 | 标题 | 状态 |
| --- | --- | --- | --- | --- |
| FS-49 | 高 | path_traversal / symlink | Web UI 平台的追加写入、递归建目录、整树删除只校验路径字符串本身；父目录为符号链接时，`NOFOLLOW` 只作用于叶子，写入和删除落到用户选定路径之外 | 已修复，见文末验证记录 |
| FS-50 | 中 | broken_access_control / csrf | Web UI 在局域网明文 HTTP 上对所有响应返回 `Access-Control-Allow-Origin: *`，并放行跨源预检；同源策略不拦截非简单跨源请求，持有会话令牌的网页可驱动宿主文件、网络与设备操作 | 已修复来源/CORS 边界，见文末验证记录 |

---

## FS-49：平台文件操作跟随父目录符号链接

* 严重度：高
* 类别：path_traversal / symlink
* 修复状态：已修复（2026-10-04），以下描述保留修复前审计上下文，源码核对修正见文末。
* 位置：
  - `core/src/jvmMain/kotlin/com/folderspan/service/webui/WebUiPlatform.jvm.kt`（`checkedPlatformPath` 约 48–64 行：只对路径自身做 `toRealPath` 后的敏感路径与别名校验，不检查中间目录是否为符号链接；`POST /files/append` 约 158–165 行、`POST /files/mkdirs` 约 167–172 行、`DELETE /files/tree` 约 190–196 行调用它之后直接落盘）
  - `core/src/jvmMain/kotlin/com/folderspan/utils/NoFollowFileChannels.kt`（`open` 约 36–39 行：`LinkOption.NOFOLLOW_LINKS` 只作用于打开的叶子，父目录符号链接仍被解析）
  - `core/src/jvmMain/kotlin/com/folderspan/utils/PathUtils.jvm.kt`（`createDirectoryIfNotExists` 约 249–258 行 `File.mkdirs()`；`deleteDirectory` 约 260–276 行 `Files.walkFileTree`，两者都跟随目录符号链接）
  - 对照已落地闸门：同文件 `POST /files/create`、`POST /files/mkdir`、`DELETE /files`、`GET/PUT /files/content` 走 `LocalFileEndpointGateway`，其 `requireOrdinaryPath` 对每一层解析真实路径并拒绝符号链接。浏览器侧 `PathUtils.browser.kt` / `FileUtils.browser.kt` 把 mkdirs、append、整树删除映射到这三条未收口的路由。
* 置信度：0.86

### 描述

Web UI 登录后，浏览器把拖放、剪贴板和下载暂存写到宿主临时目录，结束时调用 `DELETE /files/tree` 回收；追加写入和递归建目录同样经这三条路由直接操作宿主文件系统。`checkedPlatformPath` 把传入路径规范化后只重新检查**整条路径**是否敏感或属于受限别名，不拒绝路径中间的符号链接。

`NOFOLLOW_LINKS` 不能补上这个缺口：打开 `link/child.txt` 时，它只要求 `child.txt` 本身不是符号链接，`link` 指向别处时仍按指向的位置打开。`File.mkdirs()` 与 `Files.walkFileTree` 同样跟随目录符号链接。

因此一个指向宿主其它位置的目录符号链接，只要其字符串路径不落在敏感路径规则内，追加写入会在链接目标下创建并写入文件，整树删除会递归删除链接目标的内容。同会话的 `create` / `mkdir` / `content` 走网关时会被拒绝，这三条直调路径没有等价拒绝。

### 影响

- 已登录会话（或盗用该会话令牌的调用方）可借助预先放置的目录符号链接，在用户选定目录之外写入或删除宿主文件。
- 浏览器拖放与剪贴板的收尾清理走 `DELETE /files/tree`，同一缺口位于正常回收路径上。
- 敏感路径规则仍生效，不能靠它到达被规则点名的路径；缺口在规则未覆盖的其余宿主路径。

<details>
<summary>修复方案</summary>

1. 平台文件操作统一经 `LocalFileEndpointGateway`，删除 `append` / `mkdirs` / `tree` 三条直调。网关已对每一层做真实路径解析并拒绝符号链接。
2. 若必须保留直调，在落盘前逐级检查：从已存在的最深祖先到叶子，每一级 `Files.isSymbolicLink` 为真即拒绝；缺失叶子只允许其父目录已通过该检查。
3. `deleteDirectory` 使用 `FileVisitOption` 不跟随符号链接，并在 `preVisitDirectory` / `visitFile` 拒绝符号链接；`createDirectoryIfNotExists` 改为逐级 `NOFOLLOW` 创建，不调用 `File.mkdirs()`。
4. 整树删除额外要求目标位于本次会话 `hostInfo` 返回的 cache 目录内，拒绝会话缓存之外的任意路径。

</details>

<details>
<summary>防御性验证代码（只断言拒绝，不含攻击载荷）</summary>

断言只检查安全属性：父目录为符号链接时，追加写入不得在链接目标下产生新文件，整树删除不得删除链接目标中的已有文件。不打印访问密钥、会话令牌或文件内容。

```kotlin
@Test
fun platformFileOpsRejectParentSymlink(): Unit = runBlocking {
    val root = Files.createTempDirectory("platform-boundary-").toRealPath()
    val outside = Files.createTempDirectory("platform-outside-").toRealPath()
    val kept = outside.resolve("kept.txt")
    Files.writeString(kept, "kept")
    val link = Files.createSymbolicLink(root.resolve("link"), outside)
    handler.start()
    try {
        val token = login()
        val create = request(
            "POST",
            "$WEB_UI_PLATFORM_PATH/files/append?path=${encodeWebUiQuery(link.resolve("new.txt").toString())}",
            token,
            byteArrayOf(1),
        )
        assertTrue(create.statusCode !in 200..299)
        assertFalse(Files.exists(outside.resolve("new.txt")))

        val delete = request(
            "DELETE",
            "$WEB_UI_PLATFORM_PATH/files/tree?path=${encodeWebUiQuery(link.toString())}",
            token,
        )
        assertTrue(delete.statusCode !in 200..299)
        assertTrue(Files.exists(kept))
    } finally {
        handler.stop()
        root.toFile().deleteRecursively()
        outside.toFile().deleteRecursively()
    }
}
```

</details>

---

## FS-50：Web UI 跨源会话头缺少浏览器侧约束

* 严重度：中
* 类别：broken_access_control / csrf
* 修复状态：已修复来源/CORS 边界（2026-10-04）；产品既有 LAN 明文 HTTP 风险仍保留，以下描述为修复前上下文。
* 位置：
  - `core/src/commonMain/kotlin/com/folderspan/service/webui/WebUiRequestHandler.kt`（`securityHeaders` 约 190 行 `Access-Control-Allow-Origin: *`，附加到**每一条**响应，包含携带会话令牌的平台操作响应；`preflight` 约 143–161 行放行跨源 `GET/POST/PUT/DELETE` 与 `X-FolderSpan-WebUi-Session`）
  - `core/src/commonMain/kotlin/com/folderspan/service/webui/WebUiSecurityPolicy.kt`（`allows` 约 19–21 行：Origin 只要是不含路径的合法源即通过，不要求与 Host 同站点；`core/src/commonTest/kotlin/com/folderspan/service/webui/WebUiAuthStoreTest.kt` 约 82 行把 `https://independent.example` 断言为允许）
  - `core/src/jvmMain/kotlin/com/folderspan/service/webui/WebUiHttpService.jvm.kt`（约 57–62 行 `bindLan = true` 且 `allowPlainHttpOnLan = true`，明文 HTTP 在局域网可达）
  - `core/src/commonMain/kotlin/com/folderspan/service/webui/WebUiRequestHandler.kt`（`handle` 约 64–68 行：管理接口校验 Host/Origin，但 `GET/HEAD` 静态资源不经该校验）
* 置信度：0.84

### 描述

Web UI 不用 cookie，会话令牌放在 `X-FolderSpan-WebUi-Session`。这避开了经典的 cookie CSRF，但服务端同时把该头列为跨源预检的允许头，并对所有响应返回通配 CORS。浏览器对「非简单请求」的同源策略只在**缺少** CORS 允许时才拦截；这里预检被放行，任意网页都可以带上它已经持有的会话令牌调用平台接口并读取响应。

令牌不在 cookie 里，攻击者仍需先拿到它。明文 HTTP 使这一点可行：`docs/networking/web-ui.md` 已记录局域网明文入口，登录请求与后续所有带令牌的请求都走同一明文通道，局域网观察者即可取得令牌。拿到之后，通配 CORS 让攻击者自己的网页成为可用的调用方，而不是只能手工重放单个请求。

Host 校验只限制 Host 头落在本机或已通告地址上，不限制 Origin 与 Host 的关系，因此不能收窄调用方页面的来源。

### 影响

- 局域网观察者取得明文会话令牌后，可用自己的网页驱动宿主的文件读写、网盘连接、设备通道与监听器，并读取响应。
- 通配 CORS 同时作用于静态资源与登录响应，来源页面可脚本化整段交互。
- 仅回环、仅 HTTPS 的部署不受局域网嗅探影响，但 CORS 放行仍然让任何拿到令牌的页面成为调用方。

<details>
<summary>修复方案</summary>

1. 管理接口的 CORS 改为回显与 Host 同站点的 Origin，不再返回 `*`；Origin 缺失时不给 CORS 头。静态资源如无跨源需求，不返回 CORS 头。
2. `WebUiSecurityPolicy.allows` 要求带 Origin 的管理请求与 Host 同主机、同端口，拒绝 `https://independent.example` 这类独立来源，并同步收紧 `WebUiAuthStoreTest`。
3. 预检只对通过上述校验的 Origin 返回允许头，且 `Access-Control-Allow-Headers` 维持现有白名单。
4. 局域网默认只提供 HTTPS 入口，明文 HTTP 仅绑定回环；保留明文时登录页风险提示不变。

</details>

<details>
<summary>防御性验证代码（只断言拒绝，不含攻击载荷）</summary>

断言只检查安全属性：独立来源被拒绝，通过校验的响应不回显通配来源。不构造会话令牌，不对局域网其它主机发请求。

```kotlin
@Test
fun crossOriginPlatformRequestIsRejected() = runBlocking {
    val response = handler.handle(
        LinkShareHttpRequest.from(
            "POST",
            "$WEB_UI_PLATFORM_PATH/files/create",
            headers = mapOf(
                "Host" to listOf("127.0.0.1:12043"),
                "Origin" to listOf("https://independent.example"),
            ),
        ),
    )
    assertEquals(403, response.statusCode)
    assertFalse(response.headers.any { it.name.equals("Access-Control-Allow-Origin", true) && it.value == "*" })
}

@Test
fun staticAssetDoesNotAdvertiseWildcardOrigin() = runBlocking {
    val response = handler.handle(
        LinkShareHttpRequest.from("GET", "/", headers = mapOf("Host" to listOf("127.0.0.1:12043"))),
    )
    assertFalse(response.headers.any { it.name.equals("Access-Control-Allow-Origin", true) && it.value == "*" })
}
```

</details>

---

## 本轮复核但未单开的项

这些项减小以后踩坑，但当前没有独立于 FS-49 / FS-50 的可利用路径，不另分配编号。

1. **登录无限速**：口令是 32 字节随机值，哈希后常量时间比较，在线穷举不成立。仍建议按来源地址做失败计数，防止对同一主机的持续撞击。
2. **会话令牌用普通 Map 查找**：令牌 128 位，时序差异不可实用。若后续缩短令牌，应改为常量时间比较。
3. **`POST /devices/sign` 可签任意字节**：只在已登录会话内，签的是本机设备身份。建议限制为已登记的握手消息格式，避免令牌持有者为任意内容出具设备签名。
4. **出站 HTTP 与未钉扎设备连接无目标白名单**：二者都要求已登录会话，且产品需要连接用户指定的主机。建议对链路本地、云元数据地址做拒绝列表。
5. **静态资源按扩展名给 `Content-Type` 且无 CSP**：资源来自应用自身打包目录，不反射请求内容。建议 HTML 响应加 `Content-Security-Policy`，并确认 `folderspan.webUi.root` 只指向应用目录。
6. **第十轮、第十二轮残留**（`Service-Worker-Allowed`、分享 CORS 允许头白名单、`POST /auth` 同源、SMB signing、拷贝控制绑 token、写入范围溢出安全比较、MCP `abortWrite` 拒绝符号链接、Shizuku uid 校验）仍建议做，不阻塞本轮两项。

## 2026-10-04 修复与验证记录

- FS-49：八个本机文件变更入口（追加、多级建目录、单级建目录、创建、重命名、单项删除、整树删除、范围写入）统一启用 Web UI 专用逐组件 `NOFOLLOW_LINKS` 检查，拒绝父链接、目标链接、悬空链接，以及原始或规范化路径中被 `..` 掩盖的链接；重命名同时检查源路径和目标路径，落盘使用经过检查的绝对规范化路径。会话缓存返回真实路径，避免系统临时目录别名影响正常暂存。
- 源码核对修正：`LocalFileEndpointGateway` 的 canonical 契约允许读取普通链接目标，不能替代上述检查；`Files.walkFileTree` 默认不跟随遍历遇到的链接，真正危险的删除路径是链接下的真实子目录。整树删除仍用于移动和覆盖粘贴的真实目录，不限于会话缓存；内部链接只删除链接本身。
- FS-50：使用请求实际协议与 Host 校验同源，Headless 仅额外接受 `FOLDERSPAN_WEB_UI_ALLOWED_ORIGINS` 明确登记的根来源；登录、预检与平台操作共用策略。API 回显精确来源并返回 `Vary: Origin`，静态资源、无 Origin 请求和被拒绝的外部来源不返回允许来源；静态请求也校验 Host。现有浏览器 fixture 仅授权本次静态站点来源。
- 来源安全校验：IPv6 完整、压缩及嵌入 IPv4 表示按地址值比较；IPv4 仅接受标准四段十进制形式，拒绝前导零、十六进制和缩略地址，避免浏览器与服务端解析产生不同含义。调用方必须明确传入请求实际协议，来源校验不再默认使用 HTTP。
- 交付约束：Web 与 Runtime 按当前平台协议 v4 配套更新，本修复不提供旧协议、旧配置兼容分支或数据迁移。可信来源白名单用于当前独立 Web 站点功能。
- 修复前新增回归首次执行 4 项，3 项失败，分别确认父目录链接下的追加写入被接受、外部来源被接受、响应含通配 CORS；普通文件操作对照通过。后续补充网关变更入口定向回归，修复前创建文件经父目录链接仍返回 200（预期 403），证实需覆盖全部变更入口。最终专项 47 项全部通过，0 失败、0 错误、0 跳过，覆盖八个入口拒绝链接且外部目标未改动，正常创建、重命名、读写和删除可用，同源及显式可信跨源可用，文件范围传输、目录清理和平台桥接保持正常。

最终验证命令（均通过）：

```bash
./gradlew --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=2 \
  :core:jvmTest --tests 'com.folderspan.service.webui.*' \
  --tests 'com.folderspan.utils.PathUtilsJvmTest' \
  --tests 'com.folderspan.service.mcp.file.FileEndpointGatewayTest' \
  :app:shared:compileKotlinJvm :app:headlessRuntime:compileKotlin \
  :core:compileKotlinJs :core:compileKotlinWasmJs
openspec validate achieve-headless-gui-feature-parity --strict
openspec validate headless-management-api --type spec --strict
git diff --check
```

浏览器 fixture 脚本通过 Python AST 语法检查；本轮未重跑完整浏览器或真实局域网验收，未执行 Android/iOS 构建。Gradle 根进程及本次子进程均已确认退出。收紧 CORS 不替代传输加密，明文通道泄露令牌后的直接 HTTP 重放仍属于原有产品风险。
