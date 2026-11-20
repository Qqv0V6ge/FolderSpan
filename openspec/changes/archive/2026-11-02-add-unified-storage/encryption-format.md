# 内容加密 v1、认证分类清单与恢复封装 v2

## 范围与状态

JVM、Android 与 iOS 执行端复用 hostFileMain 的文件格式、恢复封装、认证清单及有界传输编排，各平台分别提供密码原语、安全密钥保存和私有文件保护；同一流程接入任务/前台上传、认证后下载、增量逻辑元数据及 Web/Runtime 接口。启用入口同时检查执行端保护和后端原子条件写能力，目前只有 Dropbox 提供已通过真实并发验收的认证清单写入；Google Drive、Nextcloud、Seafile 明确拒绝启用。实现、格式互通、模拟器及真实设备的实际检查范围分别记录于 verification.md，编译成功不代表完整平台验收。

文件名、目录结构、密文长度和时间可见。位置身份由调用端使用执行端、稳定连接和目录/资料库身份构造，不包含 OAuth 令牌。更改身份需要显式恢复流程，不以显示路径匹配不同账号。

## 二进制文件

所有整数使用大端序。有界分段固定 1 MiB。

头部 124 字节：

| 字节范围 | 内容 |
| --- | --- |
| 0–7 | ASCII FSPANENC |
| 8–11 | 格式版本 1，32 位 |
| 12–15 | 分段大小 1048576，32 位 |
| 16–31 | 每次输出新生成的随机文件身份 |
| 32–63 | UTF-8 位置身份的 SHA-256 |
| 64–75 | 随机 12 字节包装 nonce |
| 76–123 | 位置密钥对随机 32 字节文件密钥的 AES-256-GCM 封装，含 16 字节 tag |

包装认证数据为头部前 64 字节。每个文件生成独立随机文件密钥；分段 nonce 为 4 个零字节加 64 位分段序号，序号从零开始。每个数据段存储 32 位明文长度，再保存对应密文与 16 字节 tag。认证数据为完整头部加序号（64 位）、长度（32 位）和此前明文总长度（64 位）。除最后一个数据段外，每段必须恰为 1 MiB。

终结记录的长度为零，随后存储明文总长度（64 位）、分段数（64 位）和空明文的 GCM tag。其 nonce 序号为分段数，认证数据也包含完整头部、序号、零长度与总长度。空文件直接写终结记录。终结记录后必须为 EOF。长度、顺序、位置身份、封装或认证错误均失败；未知版本与未知段长拒绝。

不得重新用同一文件密钥和序号加密变化的明文。续传只允许复用同一源身份对应的原密文输出；源变化必须重新生成文件身份和文件密钥。格式原语每次加密均生成全新状态，不提供可误用的 nonce/密钥覆盖参数。

下载写入同目录的私有临时文件，全部段、终结长度和 EOF 验证通过后才原子替换目标。取消和异常删除临时文件，保留已有目标；不以不完整明文回退。

## 独立恢复原语 v1

恢复材料固定 140 字节：ASCII FSPANKEY（8）、版本 1（4）、PBKDF2 迭代次数 600000（4）、随机 salt（32）、位置身份 SHA-256（32）、随机 nonce（12）、加密位置密钥及 tag（48）。

口令以 PBKDF2-HMAC-SHA256 导出 256 位包装密钥；JVM/Android 使用 JCE PBEKeySpec，iOS 使用 CoreCrypto CCKeyDerivationPBKDF，按 UTF-8 口令字节互通，输入长度限定 12–1024 个 UTF-16 代码单元。前 80 字节作为 AES-GCM 认证数据。导入只接受既定迭代次数、版本和准确长度，避免恶意输入造成无界派生工作。JVM 与 Android API 35 已读取独立 Node.js 参考包核验；本轮 iOS 也读取 Node 参考向量，独立 Node 再反向解封 iOS 导出的 v1/v2 恢复材料并解密 v1 文件，覆盖 ASCII、中文及非 BMP 口令，同时核对分类清单 HMAC。各次运行的证据见 verification.md。

位置密钥保存在现有敏感设置金库的 auth.storage.content 命名空间，独立于 auth.storage.account，不随 OAuth 移除删除。新建后默认关闭；必须导出并重新解封验证对应备份后才能启用。重启或锁定后需显式解锁；导入不覆盖已有不同密钥，也不自动启用新位置。

## 参考向量与检查

- core/src/jvmTest/resources/storage-content-v1-vector.json：公开测试密钥、明文、密文及恢复封装。
- tools/storage-test-services/content-format-vector.cjs：使用 Node.js 标准 crypto 独立生成并核对参考向量；运行 node tools/storage-test-services/content-format-vector.cjs。
- StorageContentEncryptionV1Test：独立向量读取、空文件、多段、损坏、截断、重排、错误密钥、未知版本、取消及已有目标保护。
- StorageContentKeyStoreTest：首次备份校验、解锁、跨执行端恢复、错误口令、账号隔离及 OAuth 移除。

- StorageContentEncryptionIosTest、StorageContentHostContextTest 和 StorageContentFileProtectionIosTest：普通 Native runner 验证格式、恢复编排、失败保护及平台文件属性。
- StorageContentKeyStoreIosTest：真实 Keychain 专项位于 storageContentIosAppTest，显式以 -PstorageContentIosAppTest=true 编入模拟器测试可执行文件，并在安装的测试 App 容器中运行；普通 Native runner 不具备此容器权限。验收不以跳过或内存降级替代真实 SecItem 操作，执行命令和完整计数见 verification.md。


AES-GCM 在 JVM/Android 使用平台 JCE，在 iOS 使用项目已有 OpenSSL 的 EVP AES-256-GCM；iOS 的 SHA-256、HMAC 和 PBKDF2 使用 CoreCrypto，随机数来自 SecRandomCopyBytes，没有复用仓库自实现 GHASH 的 AesGcm。Android 位置密钥复用现有 Tink/DataStore 金库，但内容功能强制核验 Android Keystore 包装；旧明文 keyset 先迁移并读回核验，保护失败时拒绝内容密钥操作。

iOS 内容密钥使用严格 Keychain 金库，保护级别为 kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly，不回退到进程内存或明文设置。仅成功及对应操作明确允许的 errSecItemNotFound 分支被接受，写入最终必须成功，Keychain 不可用或其他系统错误明确失败；持久化是否可用必须在实际应用容器内核验，不能因独立 Native 测试进程无法访问 Keychain 而放宽保护。

iOS 私有临时文件使用 mkstemp 创建，目录以 mkdir 的 0700 模式创建；随后通过 lstat 检查普通文件/目录类型，设置并读回 0600/0700 权限。私有缓存和中间文件还必须应用 NSFileProtectionCompleteUntilFirstUserAuthentication 并排除系统备份，严格检查 API 成功状态和错误对象，并读回核实备份排除。真机 iosArm64 二进制还必须读回准确的文件保护等级；模拟器 iosSimulatorArm64 的 Foundation 实测设置成功但不返回该属性，因此仅该编译目标允许属性缺失，若返回任何其他等级仍拒绝。此差异由编译目标固定，不能通过环境变量或运行时设备名称放宽真机检查。解密内容只有在全部段、终结长度与 EOF 认证后，才通过同目录私有临时文件原子 rename 发布，失败保留已有目标。模拟器中的属性和权限核验不等于真实设备锁屏期间的保护验收；各平台实际结果见 verification.md。

## 认证分类清单 v1

每个 Provider 配置根目录只允许一个固定文件 `.folderspan-content.json`。文件名不使用本地连接 ID、scope 哈希或随机 anchor；同一目录中的第二设备不能创建第二张空表。新建密钥前先检查该文件；文件已存在时要求导入已有恢复包。实际初始化仍使用后端 create-only 条件写，防止两台设备同时检查为空后各自启用。anchor 为随机规范 UUID，保存于认证载荷与恢复包；它只认证清单归属，不决定远端文件名。

清单是 UTF-8 JSON 信封，字段 `version=1`、`payload`、`authentication`。payload 为内层 JSON 的标准 Base64；authentication 为 HMAC-SHA256 结果的标准 Base64。HMAC 输入为 UTF-8 `FolderSpan content classification v1`、单个 NUL 字节、原始 payload 字节，密钥为 32 字节位置密钥。解码先检查信封版本与大小，再恒定时间比较认证码，最后解码并验证内层 scope、anchor 和记录约束。信封整体最多 4 MiB，未知字段/版本或非规范身份拒绝。

内层清单字段为 `version=1`、`scope`、`anchor`、单调递增 `generation`、`records`。generation 是有符号 64 位非负整数，到达上限拒绝继续写入。records 最多 10000 条，operationId 必须唯一；达到上限明确失败，不能删除旧记录腾空间后继续覆盖。每条记录包含规范 UUID operationId、绝对目标 path、稳定后端 objectId、完整密文 SHA-256 小写十六进制摘要 ciphertextDigest、可选 previousPlaintextDigest、committed。committed 默认 false；true 时 objectId 必须非空。路径最多 16384 字符、ID 最多 4096 字符，拒绝控制字符和不安全路径分段。

每次受管写入在发送任何密文前先将 intent CAS 提交到清单。已有普通文件第一次被覆盖前，额外有界读取并记录其 SHA-256，以保留失败覆盖前内容及该已知普通历史版本的可读性。写入完成后重新读取远端当前内容核对完整密文摘要，获取稳定对象 ID，再以 CAS 标记 committed；当前内容被其他 writer 替换时，保留未决 intent 与本地密文 spool，不能报成功。清单更新每次重新读取、认证并按 revision 合并，最多重试 8 次；不能用本地旧表盲覆盖。初始化重试也保留已有认证记录，不重建空表。

Dropbox 使用原生 rev，创建 mode=add、更新 mode.update=rev，始终 `autorename=false`、`strict_conflict=true`，只有原生 path/conflict 才视为 CAS 冲突。每个位置启用前实际探测 create-only 重写与 stale-revision 重写均被服务拒绝，不能仅因协议接受这些参数就启用。

Nextcloud 34.0.5 的原生 GET/强 ETag 可用于识别已有清单，但实际并发资格探针发现同一旧 ETag 的两次 PUT 均返回204，造成最后写覆盖；exclusive LOCK 也出现两个并发请求均200且各获得不同 token，不能提供原子互斥。因此 Nextcloud 的 contentManifestConditionalWrites=false，公开 CAS 入口直接拒绝且不发网络写入；移除此前仅退避423的无效写入实现。contentManifestReadable=true 保留固定清单读取，未恢复设备仍会要求恢复而不是跳过分类检测。Google Drive 与 Seafile 也没有已验证的原子条件写实现；三者 metadataProtectionAvailable=false，明确拒绝启用加密，原有普通读写、版本和分享能力不因此关闭。Dropbox 已使用本阶段真实授权账号验证 create-only、stale rev 及同一 rev 并发提交，只有一个旧版本提交成功；另已完成真实云端加密上传、v2 备份跨 Host 恢复、解密内容比对及魔数全部损坏时拒绝发布。完整任务和证据见 verification.md。

读取时从认证表按稳定对象 ID 分类，不用本地逻辑元数据缓存代替。受管对象必须匹配表中某次已知密文或首次转换前的普通摘要；全部魔数字节损坏、同 scope 内密文替换或缺失/损坏清单都不能作为普通内容发布。未恢复设备发现已有固定清单时，必须先导入恢复包；已恢复且完整清单无该对象记录时，普通文件可正常读取，不因某个前缀相似就当作密文。密文仍必须通过 v1 全部分段、终结长度与 EOF 认证后才能原子发布。

尚未绑定稳定 ID 的未决 intent 可能对应已经上传后被外部重命名的对象；在核实/重试该写入前，明确拒绝未知普通对象的读取与新普通写入，不能假定未知对象都是安全普通文件。已绑定 ID 的未决写入允许读取其已认证前态，仍拒绝修改相关对象。任务清理先核实未决状态，再删除本任务文件；不能先删 spool 再发现 intent 未完成。原生或产品内 rename/delete 后保留稳定 ID 的认证历史，不按旧显示路径分类同名新对象；产品内修改入口拒绝重命名/删除固定清单及未决对象。

该表不自动扫描所有远端文件，不转换历史文件。首次转换之前更早且未登记摘要的普通历史版本，无法与任意损坏受管内容可靠区分；恢复后仍受摘要规则保护，未知受管历史内容不会自动按普通内容发布。完整回滚整个远端清单与文件到先前一致版本需要独立可信世代锚点才能检测，当前不声称抵抗恶意服务端的整体回滚。删除远端清单后，已持 v2 恢复包或已初始化密钥的客户端必须失败，不能重建空表。

条件写依据：[Nextcloud WebDAV](https://docs.nextcloud.com/server/stable/developer_manual/client_apis/WebDAV/basic.html)、[HTTP 条件请求](https://datatracker.ietf.org/doc/html/rfc9110)、[Dropbox upload 原生模式](https://docs.dropboxapi.com/dropbox-api/api-reference/user-endpoints/files/upload)。Seafile 官方文件更新接口使用 update-link/target_file，没有本实现可验证的 revision 前置条件，因此没有假定其支持安全 CAS。

## 含分类锚点的恢复封装 v2

v1 密文与 140 字节 FSPANKEY 恢复原语保持独立语义与参考向量。产品启用流程导出 204 字节的新封装，不将 v1 包默认为具有分类锚点。

| 字节范围 | 内容 |
| --- | --- |
| 0–7 | ASCII FSPANCAT |
| 8–11 | 版本 2，32 位大端 |
| 12–15 | 内层长度 140，32 位大端 |
| 16–155 | 既定 v1 口令保护恢复包，包含位置密钥与 scope 绑定 |
| 156–171 | anchor UUID 的 128 位大端二进制 |
| 172–203 | 位置密钥计算的 HMAC-SHA256 |

外层 HMAC 输入为 UTF-8 `FolderSpan classification recovery v2`、单个 NUL 字节、前 172 字节。导入只接受准确 204 字节、版本 2 与固定内层长度；先用既定有界 v1 派生解封位置密钥，再认证 anchor。错误口令、位置、anchor 或外层字节均失败，不替换已有已初始化的密钥或分类身份。未完成初始化且从未授权写入的本地创建记录可由经过远端清单验证的恢复包替换，以恢复并发创建失败，不自动替换已启用位置。

密钥金库记录版本为 2，包含位置密钥、anchor、manifestInitialized、verified、enabled。新建后必须先完成远端清单初始化和条件写探针，才允许导出恢复包；备份解封验证并确认同一 key+anchor 后才允许启用。导入/解锁/重新启用必须认证已有远端清单；恢复包指向缺失或损坏的表时要求恢复其原生历史版本，不创建空清单。开关不转换任何历史字节；关闭后普通新文件仍可写，但已受管对象必须重新启用加密才能覆盖，避免未登记的明文替换破坏分类。

本轮增加 StorageContentManifestTest、StorageContentManifestProviderTest、NextcloudContentManifestIntegrationTest、StorageContentRecoveryV2Test 与跨设备 HostContext 测试。真实后端探针与各平台结果以 verification.md 为准，不能由接口实现或 mock 测试代替真实验收。

独立 Node.js 交叉向量见 `core/src/jvmTest/resources/storage-content-classification-v2-vector.json` 与 `tools/storage-test-services/content-classification-vector.cjs`，使用公开测试密钥核对 HMAC 信封及 204 字节 v2 包；保留原 v1 向量。执行 `node tools/storage-test-services/content-classification-vector.cjs` 可重核生成结果。相同 scope 的本进程首次创建使用跨 HostContext 的共享锁，防止两个 Runtime session 生成不同密钥互相覆盖金库。

对尚无稳定 ID 的中断输出，可在打开/下载该对象时完成核实：完整密文摘要必须精确匹配唯一已认证 intent，当前对象须有稳定 ID，原路径不得还指向另一对象；即使摘要匹配，也必须先完成全部 v1 分段、终结记录与 EOF 认证。明文只进入目标同目录的私有临时文件，随后重查当前与原路径 ID、CAS 绑定该 intent 到现 ID/路径并提交，最后原子替换用户目标。损坏、歧义、scope/ID 变化或 CAS 失败均删除私有明文、保留 pending 和原目标，不把核实失败显示为普通下载成功。该流程不扫描目录，允许恢复后单独核实已被外部重命名的完整输出。

Nextcloud 原子性资格探针独立于普通回归：`tools/storage-test-services/nextcloud-metadata-qualification.py --run-disposable-qualification`，只接受显式 opt-in、loopback 临时实例和 0600 凭据文件。每次创建随机独占目录，验证 create-only、同 revision 并发 PUT、随后 stale PUT；输出逐次 HTTP 状态及 qualified 布尔值，不输出凭据、revision、响应体或锁 token，finally 只删除本次目录。2026-11-01 远端运行8轮结果 qualified=false，其中一轮并发 `[204,204]`；普通回归测试则验证能力明确关闭、写入口不发请求，仍可读已有清单，不把资格不合格隐藏成成功支持。
