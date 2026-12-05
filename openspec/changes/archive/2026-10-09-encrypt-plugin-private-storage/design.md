## Context
PluginBlobStore 是仓库、KV 和开发配对共用的边界。逻辑路径接口在认证桶内解析，原始平台存储仅接收独立桶对象和认证索引。包与存储使用唯一格式 v1。

## Decisions
- 正式包使用三种模式：`none` 输出 ZIP；`embedded-key`（默认）和 `external-key` 用 AES-256-GCM 加密完整 ZIP。
- 密钥文件为 `folderspan-plugin-key-v1` JSON，32 字节随机 AES 密钥 Base64 和 SHA-256 `id`；`keygen` 使用独占创建和 0600 权限。配置及 CLI 密钥路径不进入包，密钥文件排除捕获与资源收集。
- 封套 `FSPKG001 || mode(1 byte) || keyId(32 bytes) || nonce(12 bytes) || embeddedKey?(32 bytes) || ciphertext || tag(16 bytes)`；mode 为 1/2。整个 header 作为 AAD。认证完成后解析 ZIP，并检查清单 `encryption.mode` 一致。
- 开发配置固定 `none`，不读取或验证正式密钥；热更新 ZIP 及源码保持明文。开发持久配对、注册表、版本快照和 KV 均写入明文桶。
- 随机存储 UUID 对应独立平台 HMAC 密钥，与包密钥使用不同的密钥库命名空间，不能通过替换身份标记把已知包密钥当作认证根。全局索引记录随机桶 UUID、模式、随机密钥引用、随机状态对象路径及摘要，绝不包含插件 id、清单、逻辑路径和授权。HMAC AAD 绑定格式和存储 UUID。
- 每个正式插件有独立桶，桶内保存完整版本包、独立安装记录（含授权、启用状态、闹钟）及 KV。桶状态记录 owner、逻辑路径及不可变对象的 SHA-256。密文桶的状态和对象沿用原包密钥，明文桶的状态和对象不加密。
- 全局 HMAC 绑定各桶状态摘要，桶状态绑定对象摘要；掌握包密钥的人仍无法伪造本地授权。密文每次写入随机 nonce，AAD 绑定存储 UUID、桶 UUID、逻辑路径、模式和格式。自带密钥原始封套不保存到私有存储。
- 包密钥在确认权限后导入平台后端，AES 仅有导入和重开入口，不能自动生成或替换。Android 使用 KeyProtection 导入 AES、另生成 HMAC；Apple Keychain 保存独立项；Windows DPAPI 用 entropy 绑定用途和随机密钥引用；Linux Secret Service；Web 非导出 AES/HMAC CryptoKey 存 IndexedDB，数据库版本 1 一次创建 blobs 和 keys。
- 升级及切换模式时先停止实例、等待 KV 刷入，然后生成完整新桶及新密钥引用，最后原子替换 HMAC 索引。导入前将随机临时密钥引用写入认证索引，崩溃后可发现并清理无引用密钥。失败删除本次未提交对象，旧桶保持可用；提交成功后仅清理不可达对象及密钥。
- Android/Desktop 文件锁、iOS 进程互斥与 Web Locks 覆盖索引完整读改写。全局根失败阻断所有插件；单桶或对象失败隔离相关插件。启动、资源、KV、页面、文件动作、通知、闹钟复用认证链。未知数据不初始化新根、不覆盖。

## Protection boundary
自带密钥可被持包者提取，只提供自动解密。所有包模式均不等同作者签名，仍需来源和权限确认。不承诺抵御系统管理员、进程调试、同用户密钥库访问、Web 同源脚本或整套历史备份回滚；进程内授权摘要检测拒绝宿主之外的授权变化。日志及源码诊断仅驻内存。

## Platform acceptance
以当前实际运行结果为准。无法执行 Apple/Windows 的环境须明确登记。
