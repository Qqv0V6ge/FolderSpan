# FolderSpan 全仓安全审计报告

**目标**：本仓库（Kotlin Multiplatform 文件管理器，工作目录 `/home/webb/IdeaProjects/FileManager`）  
**方法**：`anthropic-cybersecurity-skills` 1.3.0（WSTG、目录穿越、MCP、OWASP API Top 10、MASTG、密码学审计）  
**日期**：2026-08-20  
**范围**：MCP HTTP、链接分享、设备 Raw TLS API、WebRTC CORS、路径边界、token/密码、Android 导出组件、密钥与 TLS。未对运行中的生产系统做破坏性测试。  
**PoC 用途**：授权本地复现；请只打你自己启动的实例。

| OWASP API / WSTG | 状态 | 最高严重级 | 摘要 |
|---|---|---|---|
| 密码学 | 存在漏洞 | 高 | 硬编码 AES 密钥；CBC 无 MAC |
| API4 资源消耗 | 存在漏洞 | 中 | 设备 connect 最长等待 600s |
| API8 安全配置错误 | 已修复 | — | MCP 默认绑 loopback；设备 API CORS 已收紧 |
| A01 访问控制 / 路径穿越 | 已修复 | — | MCP 本地文件按真实路径再分类，并拒绝 `/proc` `/sys` `/dev` |
| MCP Origin | 设计选择 | 低 | 无 Origin 在 Host 校验后放行（原生 MCP 客户端）；`127.evil.com` 前缀已修 |
| API1 BOLA / SQLi / 命令注入 | 未确认 | — | 路径规范化较严；SQLDelight 参数化 |

---

## 漏洞 1：硬编码 AES 密钥，发现载荷与网盘口令可离线解密

**ID**：CRYPTO-001  
**严重级**：高  
**OWASP**：A02 Cryptographic Failures  
**位置**：
- `core/src/commonMain/kotlin/com/folderspan/utils/SettingsUtils.kt:471,487-488`
- `core/src/jvmMain/kotlin/com/folderspan/utils/SymmetricCrypto.kt:22-43`
- `core/src/commonMain/kotlin/com/folderspan/utils/serializer/SocketDeviceSerializer.kt:45-64`
- `core/src/commonMain/kotlin/com/folderspan/ui/state/main/NetworkState.kt:227-245`

默认密钥写死为 `J83YldwkAf924SMxRbqhqBq3jaqwsO9x`。注释写 AES-256，实际是 SHA-256 后截成 16 字节（AES-128），CBC 无 MAC。JVM IV 用 `kotlin.random.Random`，不是 `SecureRandom`。同一套算法加密：

1. `/ping` 的 `SocketDevice` protobuf  
2. SQLite 里的网盘口令 / extras  
3. WebRTC 房间口令  

密钥随 APK/桌面二进制发布，加密只是混淆。

### 利用代码（离线解密网盘口令 / ping 载荷）

```python
#!/usr/bin/env python3
"""授权本地复现：用仓库默认密钥解开 SymmetricCrypto 密文。"""
import hashlib, base64
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from cryptography.hazmat.primitives.padding import PKCS7

DEFAULT_KEY = "J83YldwkAf924SMxRbqhqBq3jaqwsO9x"

def key_bytes(key=DEFAULT_KEY) -> bytes:
    return hashlib.sha256(key.encode("utf-8")).digest()[:16]

def decrypt(blob: bytes, key=DEFAULT_KEY) -> bytes:
    iv, ct = blob[:16], blob[16:]
    cipher = Cipher(algorithms.AES(key_bytes(key)), modes.CBC(iv))
    decryptor = cipher.decryptor()
    padded = decryptor.update(ct) + decryptor.finalize()
    unpad = PKCS7(128).unpadder()
    return unpad.update(padded) + unpad.finalize()

def decrypt_b64(s: str) -> bytes:
    return decrypt(base64.b64decode(s))

if __name__ == "__main__":
    import sys
    raw = sys.argv[1]
    data = base64.b64decode(raw) if not raw.startswith("\\x") else bytes.fromhex(raw)
    print(decrypt(data))
```

```sql
-- 桌面库路径因平台而异；Android 备份/root 后：
SELECT password, extras FROM NetworkDrive;
```

把 `password` 列交给上面的脚本即可得到 SMB/WebDAV/S3 明文口令。

**修复**：删除 `DEFAULT_KEY`；每安装生成随机密钥并放入平台密钥库；网盘口令用 SQLCipher 或 Keystore wrap；改 AES-GCM；IV 用 `SecureRandom`。

---

## 漏洞 8：Android 信任用户 CA、允许明文，且允许备份

**ID**：MOBILE-001  
**严重级**：中  
**MASTG**  
**位置**：
- `app/androidApp/src/main/res/xml/network_security_config.xml:1-8`
- `app/androidApp/src/main/AndroidManifest.xml:39` `allowBackup=true`

全局 `cleartextTrafficPermitted=true`，并信任 `user` CA。`createNoProxyHttpClient` 走系统信任（WebDAV/S3/Pro），用户 CA 可 MITM。备份可导出未做 SQLCipher 的 `folderspan.db`，再用漏洞 1 解密口令。

```xml
<!-- 当前 -->
<base-config cleartextTrafficPermitted="true">
  <trust-anchors>
    <certificates src="system" />
    <certificates src="user" />
  </trust-anchors>
</base-config>
```

**修复**：生产去掉 user CA；默认禁明文（或仅 debug）；`allowBackup=false` 或排除 db/token。

---

## 漏洞 9：桌面 Preferences 明文存会话；Jasypt 口令写死

**ID**：STORE-001  
**严重级**：中  
**位置**：`core/src/jvmMain/kotlin/com/folderspan/Platform.jvm.kt:31-43`

```kotlin
encryptor.setPasswordCharArray("your password".toCharArray())
return PreferencesSettings(preferences)
```

Jasypt 只用于生成 `deviceId`。`PreferencesSettings` 把 Pro `auth.accessToken` / `auth.refreshToken`、Access Key 等明文写入 Java Preferences（Linux 多为 `~/.java/.userPrefs`）。iOS 侧同类问题是 NSUserDefaults 而非 Keychain。

```bash
# Linux 桌面
find ~/.java/.userPrefs -type f | xargs grep -l 'auth.accessToken\|fileShare.accessKey'
```

**修复**：桌面改凭据保管库/Keyring；iOS 改 Keychain；Android 已有 Tink 路径应保持。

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

## 漏洞 11：Git 跟踪 `server/keystore.p12`，口令 `changeit`

**ID**：SECRET-001  
**严重级**：中  
**位置**：`server/keystore.p12`（已被 git 跟踪）、`server/config.json:4-8`

```json
"tls": {
  "enabled": false,
  "keystorePath": "keystore.p12",
  "keystorePassword": "changeit",
  "privateKeyPassword": "changeit"
}
```

当前默认 TLS 关闭，但仓库里是可导入私钥。`.gitignore` 写了 `*.p12`，对已跟踪文件无效。

```bash
git show HEAD:server/keystore.p12 > /tmp/ks.p12
keytool -list -v -keystore /tmp/ks.p12 -storepass changeit
```

**修复**：`git rm --cached server/keystore.p12`，轮换证书，口令改密钥管理，不要提交私钥。

---

## 漏洞 12：设备 TLS 身份 PKCS12 口令硬编码

**ID**：TLS-002  
**严重级**：中  
**位置**：`DeviceTlsIdentity.android.kt:23` / `DeviceTlsIdentity.jvm.kt:23`

```kotlin
private const val PASSWORD = "folderspan-device-tls"
```

外层文件密钥可由 `deviceId + 路径` 派生。拿到身份文件 + deviceId（桌面 Preferences 明文）即可解开设备 TLS 私钥，伪造相同指纹，绕过已保存的 TOFU。

**修复**：PKCS12 口令每设备随机并进密钥库；KDF 加高熵盐，不要只用 deviceId。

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

**残留硬化点（低）**：`LinkShareHttpHeaderPolicies.isSameOrigin` 只比 host+port，不比 scheme，HTTP 页面可对同端口 HTTPS 带凭证发 CORS（需混合内容/用户接受证书）。分享 CSP 对 `mitm.html` 放了 `unsafe-inline`。`style-src 'unsafe-inline'` 全局存在。

---

## 优先修复顺序

1. 删除硬编码 `DEFAULT_KEY`，发现/存储改独立密钥与 AEAD。
2. Android 网络安全配置与备份；桌面/iOS 会话进密钥库。
3. 轮换并移出 `server/keystore.p12`；设备 PKCS12 口令随机化。

链接分享口令限速、`/static/` 路径穿越、设备发现握手钉扎、设备 API CORS、MCP loopback 绑定与本地文件真实路径校验已修复。需要的话可按上述顺序继续提修复 PR。
