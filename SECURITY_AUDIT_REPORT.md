# FolderSpan 全仓安全审计报告

**目标**：本仓库（Kotlin Multiplatform 文件管理器，工作目录 `/home/webb/IdeaProjects/FileManager`）  
**方法**：`anthropic-cybersecurity-skills` 1.3.0（WSTG、目录穿越、MCP、OWASP API Top 10、MASTG、密码学审计）  
**日期**：2026-08-20  
**范围**：MCP HTTP、链接分享、设备 Raw TLS API、WebRTC CORS、路径边界、token/密码、Android 导出组件、密钥与 TLS。未对运行中的生产系统做破坏性测试。  
**PoC 用途**：授权本地复现；请只打你自己启动的实例。

| OWASP API / WSTG | 状态 | 最高严重级 | 摘要 |
|---|---|---|---|
| 密码学 | 已修复 | — | 去掉硬编码 AES 密钥；本地凭据改 AES-GCM；包装密钥随 Pro 配置目标同步 |
| API4 资源消耗 | 存在漏洞 | 中 | 设备 connect 最长等待 600s |
| API8 安全配置错误 | 已修复 | — | MCP 默认绑 loopback；设备 API CORS 已收紧 |
| A01 访问控制 / 路径穿越 | 已修复 | — | MCP 本地文件按真实路径再分类，并拒绝 `/proc` `/sys` `/dev` |
| 移动网络安全 / 备份 | 已修复 | — | 生产不信任用户 CA；`allowBackup=false`；桌面敏感设置进 AES-GCM 金库，iOS 进 Keychain |
| 密钥材料入库 | 已修复 | — | `server/keystore.p12` 已移出索引；设备 PKCS12 口令每安装随机 |
| MCP Origin | 设计选择 | 低 | 无 Origin 在 Host 校验后放行（原生 MCP 客户端）；`127.evil.com` 前缀已修 |
| API1 BOLA / SQLi / 命令注入 | 未确认 | — | 路径规范化较严；SQLDelight 参数化 |

---

## 漏洞 10：Pro API 请求签名密钥硬编码

**ID**：PRO-001  
**严重级**：中（若服务端把 HMAC 当“官方客户端”门禁则为高）  
**位置**：`proMain/kotlin/com/folderspan/pro/core/network/RequestSigningPlugin.kt:13-14`

```kotlin
internal const val PRO_API_APP_KEY = "desktop-app"
internal const val PRO_API_SIGNING_SECRET = "desktop-secret"
```

任何人都能按 `RequestSigner.sign()` 伪造 `X-Signature`。用户接口仍可能要 Bearer，但“仅官方包”类校验无效。

**修复**：不要在客户端放共享 HMAC；用用户 token / 每构建密钥 / 直接依赖 TLS+登录态。

---

## 已验证为相对安全 / 不作为漏洞

| 项 | 说明 |
|---|---|
| MCP token | SHA-256 存储 + 恒定时间比较 + `SecureRandom` |
| MCP 监听 | 默认只绑 loopback（`127.0.0.1` / `::1`）；局域网需管理页显式开关；广告 Host 与绑定一致 |
| MCP Origin | 无 Origin 仍放行原生客户端；有 Origin 时仅 loopback；`isLoopbackHost` 只认 `localhost` / `::1` / `127.0.0.0/8` 字面 IP |
| MCP `files` 路径 | `normalizeEndpointPath` 拒绝 `..`、`\0`、verbatim 前缀；解析真实路径后再次分类；拒绝 `/proc` `/sys` `/dev` |
| 敏感路径策略 | 词法分类仍不碰盘；MCP 网关在 I/O 前对规范路径再跑一遍 |
| 链接分享 CORS | 仅同 host+port（但**不比 scheme**，见下） |
| 分享口令 | POST body；PBKDF2 恒定时间比较；按 IP 连续 5 次失败锁定 15 分钟并返回 429；客户端不再把口令放进 `pwd=` query |
| 设备发现 TLS | JVM/Android/iOS 仍走 CIO/Darwin，从握手叶子证书算 SHA-256；并发 ping 每槽独立客户端捕获，忽略 `/ping` 自报指纹；已批准设备仍对 `TrustedDeviceCertificateStore` 校验。首次连接为 TOFU |
| 链接分享 `/static/` | 拒绝 `.` / `..` / 空段；URL 解码后的 `%2e%2e`、`%2f` 同样 404；开发回退限制在 `composeResources/files/share-file/` |
| 分享 cookie | HttpOnly + SameSite=Lax；HTTPS 才 Secure |
| 分享 ticket | 一次性 `remove`，过期丢弃 |
| `sanitizeLinkShareRedirect` | 拒绝 `//`、`\`、控制字符 |
| 设备文件 API | `handleFile` 有 `requireAuth` |
| SQLDelight | 参数绑定，未见拼接查询 |
| ShizukuProvider exported | 系统权限 `INTERACT_ACROSS_USERS_FULL` |
| MainActivity SEND/VIEW | 文件管理器常规入口 |
| WebRTC CORS | 仅回显私网/loopback Origin |
| 设备 API CORS | 与信令相同：只回显私网/loopback Origin；PNA 仅在预检要求且 Origin 已放行时返回；公网 Origin 403 且无 ACAO。Access Key 仍为可选 |
| Access Key 比较 | 启用后走恒定时间 |
| Android 网络安全 | 生产只信任系统 CA；用户 CA 仅 `debug-overrides`。局域网 HTTP 仍允许（分享/MCP/WebDAV） |
| Android 备份 | `allowBackup=false`，并排除 file/database/sharedpref/external |
| 本地凭据加密 | 无硬编码 `DEFAULT_KEY`；网盘口令、extras、WebRTC 口令为 AES-256-GCM；DEK 在本机金库，并随 Pro 配置目标以 `app.secrets.dataEncryptionKey` 同步。`/ping` 为普通 protobuf，走设备 HTTPS |
| 桌面/iOS 会话存储 | 桌面敏感键进应用数据目录下 AES-GCM 金库（`secure-settings/`）；iOS 进 Keychain；Android 仍走 Tink DataStore |
| `server/keystore.p12` | 已从 git 索引移除；`config.json` 不再含默认口令。历史提交里的证书仍应视为已泄露 |
| 设备 PKCS12 口令 | 每安装随机并写入上述安全存储。外层文件加密另有高熵 `storage.salt` |

**残留硬化点（低）**：`LinkShareHttpHeaderPolicies.isSameOrigin` 只比 host+port，不比 scheme，HTTP 页面可对同端口 HTTPS 带凭证发 CORS（需混合内容/用户接受证书）。分享 CSP 对 `mitm.html` 放了 `unsafe-inline`。`style-src 'unsafe-inline'` 全局存在。

---

## 优先修复顺序

1. Pro API 请求签名不要使用客户端共享 HMAC。

硬编码 AES 密钥（CRYPTO-001）、Android 网络安全/备份、桌面/iOS 会话进密钥库、移出 `server/keystore.p12`、设备 PKCS12 口令随机化已修复。链接分享口令限速、`/static/` 路径穿越、设备发现握手钉扎、设备 API CORS、MCP loopback 绑定与本地文件真实路径校验此前已修复。
