# 插件签名、许可与分发身份

开发工具 0.1.0 的全部正式构建必须签名，SDK 仍为 0.1.0，业务 API 仍为 1。插件 `id` 标识插件，签名公钥标识发布者；首次有效安装绑定两者。同 ID 升级必须使用原签名私钥并提高 SemVer。签名不能证明首次下载来源可信。

正式安装要求有效的签名许可声明。独立包入口拒绝在线作者送审材料；在线包须验证平台分发身份，并由购买账号、本机设备和当前运行会话取得授权。缺少 Pro 在线授权能力时明确拒绝。使用凭证期限不代表离线许可，退出切号、退款或网络失联均会撤销执行资格；显著提示保留具体原因和可用动作。

## 作者操作

首次发布前执行一次：

```bash
npx --no-install folderspan sign-keygen author.fsplugin-signing-key
npm run build
```

项目模板配置 `"signing": {"keyFile": "author.fsplugin-signing-key"}` 和 `"licensing": {"mode": "standalone"}`。仅构建配置允许省略 licensing 并明确生成 standalone；最终清单中 licensing 及其 mode 都是必填，删除、未知值或改写会被解析/验签拒绝。`folderspan build --signing-key /abs/author.fsplugin-signing-key` 覆盖配置，对应 `buildProject(directory, {signingKey})`。相对路径以项目目录为基准。缺少文件或配置时正式构建失败，不自动创建身份；开发配对不读取签名私钥。

`sign-keygen` 独占创建权限为 `0600` 的文件，拒绝覆盖及非 `.fsplugin-signing-key` 后缀。JSON 的固定字段为 `format`（`folderspan-plugin-signing-key-v1`）、`algorithm`（`ECDSA-P256-SHA256`）、`publicKey`（SPKI DER）和 `privateKey`（PKCS#8 DER），二进制字段使用规范 Base64。读取时校验曲线、公私钥匹配和签名证明。私钥只交给作者构建环境，安全备份，升级继续使用同一文件；本版本不支持密钥轮换。

配置路径、CLI 路径、专用后缀和已知私钥格式均排除出输入捕获、代码导入、源码映射及资源。分发的源码项目模板不包含私钥，`.gitignore` 排除专用后缀。改用其他文件名时作者仍须将该路径加入自己的忽略规则。

## 包协议

独立分发的三种作者容器（`none`、`embedded-key`、`external-key`）先签名完整文件集合，再 ZIP 打包及可选 AES-GCM 加密。`licensing.mode=account-online` 的作者构建仅支持 none/embedded-key，属于私有送审材料；CLI 会明确提示“送审材料，不能作为买家正式包安装”。普通自带密钥加密不提供购买资格验证。解密后的 ZIP 根目录有保留文件 `signature.json`，最多 4096 字节，固定字段如下：

| 字段 | 值 |
| --- | --- |
| `format` | `folderspan-plugin-signature-v1` |
| `algorithm` | `ECDSA-P256-SHA256` |
| `publicKey` | 规范 Base64 的 91 字节 P-256 SPKI DER |
| `signature` | 规范 Base64 的 64 字节 `r || s`，每个整数固定 32 字节 |

公钥采用命名曲线 `prime256v1`，未压缩点；SPKI 固定前缀为 `3059301306072a8648ce3d020106082a8648ce3d030107034200`，随后为 65 字节 `04 || x || y`。拒绝其他编码、算法、未知字段及无效公钥，点有效性由平台密码提供方校验。

签名输入直接串联下列字节，不加文本分隔符：

1. UTF-8 协议域 `FolderSpan/plugin-signature/v1`，随后一个 NUL 字节。
2. 91 字节公钥 DER。
3. 4 字节无符号大端文件数量。
4. 按路径 UTF-8 **无符号字节**排序的每个文件记录：4 字节大端路径字节长度、路径字节、8 字节大端文件长度、32 字节文件内容 SHA-256。

只排除根目录的 `signature.json` 自身；清单、代码和全部资源均参与签名。新增、删除或修改任意文件均使验签失败。空文件也参与记录。ZIP 目录条目不是文件记录，仍接受现有安全检查。签名文件计入 512 条目和 32 MiB 解压总量限制；标准包最多包含 509 个资源文件。

Node 使用原生 Crypto 的 IEEE-P1363 编码；Android/Desktop 使用 JCA，iOS 使用 Security，JS/Wasm 使用 WebCrypto。JCA/iOS 的 DER 与固定 `r || s` 转换只处理编码，不实现 ECDSA 算法。

## 平台在线封套

买家的在线受控包由平台生成，不由作者工具持有平台私钥或生成买家内容密钥。外层 `distributionMode=platform-online` 与作者清单 `encryption.mode` 分开：解密外层后必须得到原始、完整且未经改写的 none/embedded-key 作者容器。

字节顺序如下，所有整数使用大端，完整产物最多 20 MiB：

| 顺序 | 长度 | 内容 |
| --- | --- | --- |
| 1 | 8 | ASCII `FSPKG001` |
| 2 | 1 | 模式编号 `3` |
| 3 | 4 | metadata JSON 字节数 N，1–4096 |
| 4 | N | UTF-8 规范 JSON，无空白，固定字段顺序 |
| 5 | 32 | 完整密文（含 GCM tag）的 SHA-256 |
| 6 | 64 | 平台 P-256/SHA-256 签名，P1363 r || s |
| 7 | sourceSize + 16 | AES-256-GCM 密文，最后 16 字节为 tag |

metadata 字段顺序固定为 `format`、`keyId`、`pluginId`、`version`、`artifactId`、`authorPublicKey`、`sourceSha256`、`sourceSize`、`licensingMode`、`nonce`。格式为 `folderspan-platform-online-v1`，许可为 `account-online`；未知、重复、大小写别名、重排或非规范 JSON 均拒绝。`keyId` 只索引宿主外部配置中的可信公钥，包头不能提供自己的信任根。作者公钥采用前述规范 P-256 SPKI Base64；产物 ID 是规范小写非空 UUID；摘要为 64 位小写十六进制，sourceSize 为原始作者容器的正整数字节数，nonce 为规范 Base64 的 12 字节。

官方构建通过环境变量 `FOLDERSPAN_PLUGIN_PLATFORM_PUBLIC_KEYS` 注入 JSON 对象 `keyId → 规范 Base64 SPKI P-256 公钥`，生成 `AppBuildConfig.PLUGIN_PLATFORM_PUBLIC_KEYS`。最多16个键，标识为1–64个英数字、下划线或连字符；不接受私钥或非规范编码。缺省 `{}` 使在线包验证失败，独立包路径保持可用。Studio 使用同一公开 JSON 的 `VITE_PLUGIN_PLATFORM_PUBLIC_KEYS`；两端必须匹配服务器平台签名 `keyId`，测试公钥只用于隔离构建，不能作为生产信任配置。

AES AAD 为顺序 1–4 的原始字节。平台签名输入是 ASCII `FolderSpan/platform-online/v1`、NUL、AAD、密文摘要，避免把尚未生成的密文摘要放进 AAD。验证顺序为有界结构、外部可信平台签名和密文摘要；之后才能由可信宿主授权链提供会话解密材料。解密后继续核对原始作者容器大小和摘要、实际容器模式、完整文件集合作者签名、作者公钥、插件 ID、版本和 account-online 许可；任一不一致均不能进入内容回调。

平台验证结果私有构造，不接受调用方传入 `verified=true`。它不是可送入旧独立仓库的 `PluginPackage`，也不表示已经购买或可运行。内部内容回调结束、失败或取消后，临时密钥、解密容器和文件字节清零；后续在线授权与持久化流程必须继续保持只保存受控密文的边界。测试向量中的公开合成密钥材料仅用于协议互通，生产调用方不得把测试密钥配置为信任或运行密钥。

## 宿主行为

当前独立正式安装依次执行：解密与 ZIP 安全检查、实际文件集合验签、清单校验、已安装身份比较、必要的用户确认、原子写入。普通包读取入口明确拒绝 account-online 作者候选及 mode 3 封套，不能因作者签名有效而把在线材料当作独立包。内部传入的 `PluginPackage` 也重新验签，不接收“已验证”标记。签名缺失、无效或算法不支持时拒绝正式安装。

同 ID、同公钥且更高版本允许升级，保留数据、已授予及已撤销权限、闹钟、崩溃记录和启停状态。新增声明权限或扩大访问范围时再次确认。不同 ID 独立确认、隔离数据，即使使用同一签名者。

付费平台包先核验受信平台签名与固定产物，随后以当前购买账号、设备证明申请在线会话，解密并复核作者完整签名。权限确认前释放首次会话，清除可执行文件与解密材料，仅保留清单和界面文案；确认后另建会话、再次复核权益及作者文件，在写入现场检查账号代次和租约截止。确认期间退款、换号（包括 A→B→A）或写入前租约过期均拒绝提交。已安装内容只保存平台密文及受认证的产物身份，不保存作者原包或运行密钥；本地私有数据使用独立设备密钥。私有数据同步只验证存储完整性，不取得可执行明文或运行许可。

同 ID、不同签名者立即拒绝，提示“签名者与已安装插件不一致，不能升级”，显示双方公钥 DER 的 SHA-256 十六进制指纹。正常安装、升级与详情不显示指纹，冲突对话框只有关闭操作。拒绝发生在停止旧实例和写入之前，旧版本、授权、数据、闹钟与启停状态保持不变。

安装记录保存算法与规范公钥，纳入现有 HMAC 认证链。重启读取真实包文件重新验签，与记录签名者和清单比较；缓存同时绑定包摘要与签名者。缺少签名者的旧正式记录直接拒绝，不做迁移或补绑。卸载删除身份绑定；重装按全新插件重新确认权限。

已配对的开发入口只在独立开发仓库接受明文 ZIP，不要求正式签名，不修改正式安装身份。正式入口拒绝未签名开发包，开发仓库拒绝正式安装接口。

## 示例和互通验收

正式示例使用 `./gradlew --no-daemon :plugin:packageShowcasePlugin -Pfolderspan.pluginSigningKey=/abs/author.fsplugin-signing-key`。测试进程临时生成密钥，仓库不保存测试私钥；Node 生成的同一公开签名样本用于 Android、Desktop、iOS、JS/Wasm 验签和路径排序测试。支持平台及开发要求见[插件开发指南](plugin-development.md)。

平台包固定互通向量与服务端 `services/plugin/rpc/platform/testdata/online-package-vector.json` 一致，客户端仅在 commonTest 保留带明确 test-only 标识的测试内容密钥。`PluginPlatformPackageTest` 验证固定向量、信任来源、有界解析及清零；`PluginPlatformPackageBindingTest` 使用测试进程生成的签名身份验证双层模式和作者身份错配。协议测试不代替购买、退款、运行租约或真实设备停用验收。


在线安装的定向验证包括 `PluginOnlineInstallationTest`、`PluginOnlineStorageTest`：使用公开的合成服务端向量和受控账号/时钟替身，覆盖确认期间退款、换号与 A→B→A、取消、长时间确认、写入前过期、只存密文、独立设备存储密钥、重启及卸载。`MarketplaceRepositoryTest` 还验证正常令牌刷新不打断同账号安装，而退出后返回同账号不能提交旧下载。这些结果和 Android/JS/Wasm 编译不代替真实宿主执行、退款渠道及五秒停用验收。

运行守卫当前以约 2000ms 续租、独立监控检查服务器授予的单调截止；每次等待取 50ms 与剩余期限的较小值，最后一段不会再等待完整轮询间隔。失效后拒绝页面事件、定时器、Promise 结果及宿主调用的后续执行。正式引擎接受的是当前会话能力，单持 `PluginPackage` 的在线明文快照不能启动。原生引擎复用跨线程中断；付费网页实例使用独立的正式 Worker，未开启开发调试权限。

卸载先撤销在线会话、清除会话文件并中断执行，再等待引擎及存储清理；关闭较慢不能成为继续使用的许可。重启只恢复认证过的密文与安装身份，不恢复运行材料；无账号模块或未购买账号不能读取可执行包，有效买家也必须另建在线会话。用户已有业务数据的读取、同步与恢复复用独立设备密钥，只验证存储完整性，不解密作者代码或申请运行租约；原有归属与提交校验继续生效。

网页宿主把已接受租约的剩余预算转换为跨窗口/Worker 的单调截止，并主动推送续租；传输和排队消耗原预算，不能在 Worker 收到时重新起算。Worker 在作者入口、Promise/job、图形回调及 QuickJS 中断点检查同一截止，过期后拒绝迟到续租。此守卫不依赖宿主页面的定时器按时运行。

已有运行预算的网页实例在收到文档 `freeze`、窗口 `pagehide` 或 `offline` 时同步撤销宿主能力并终止对应付费 Worker。模块装载时建立固定五个生命周期监听，首次授予前也记录代次，实例数量和关闭不会增加监听；`resume` 及历史页面恢复的 `pageshow` 继续推进代次，不能放行冻结期间开始的请求。冻结/离页显示本次在线授权失效，明确断网显示连接失败；重新联网本身不授予购买资格。普通可见性变化不撤销尚有效的运行预算，免费共享实例与开发实例不依赖付费运行守卫。

安装、运行意愿、首次凭证/租约、解密、提交及 Pro 授权响应均记录并复核 `PluginOnlineLifecycle` 的原代次；跨过边界的成功响应被拒绝，运行材料清零。该代次与登录代次独立。挂起期间显式拒绝新凭证和租约请求；恢复推进新代次，只允许重新验证，不能恢复旧执行材料。

Desktop 在账号模块初始化之前注册系统通知。Linux 使用独立线程的 systemd/logind `PrepareForSleep` 信号及 delay inhibitor：先同步撤销能力、清零材料和跨线程中断，再最多等待一秒取得实际引擎关闭确认，最后释放 delay 锁；恢复后重建监听保护并重新核对 `PreparingForSleep`。已验证真实系统总线注册及关闭后文件描述符不增加，没有让电脑实际休眠。信号监听和 delay 锁的关系依据 [systemd inhibitor 说明](https://systemd.io/INHIBITOR_LOCKS/)，单独监听信号不能代替持有 delay 锁。

Windows 使用 `PowerRegisterSuspendResumeNotification` 的原生回调，避免排进可能被作者代码阻塞的 AWT 队列；挂起时采用相同的一秒关闭确认，自动恢复只建立新代次，后续“用户回来”通知不重复撤销新实例。注册期间已收到挂起、注册失败、物理关闭失败和注销失败都不能放行；注册句柄与回调保持同寿命，注销失败继续保留原生回调并可再次清理。接口及通知类型依据 [Microsoft 注册接口](https://learn.microsoft.com/en-us/windows/win32/api/powerbase/nf-powerbase-powerregistersuspendresumenotification)。当前 Windows 证据是在 Linux 上调用实际 Kotlin 回调处理代码、替换 PowrProf 注册接口，并运行真实 QuickJS 原生死循环；不是 Windows DLL 注册或真实睡眠验收。

macOS 使用独立线程上的 IOKit `IORegisterForSystemPower`，把通知源加入该线程的 CoreFoundation 运行循环；准备考虑睡眠时立即回应，确定睡眠时先等待实际引擎关闭再回应。开始唤醒时继续阻断，唤醒完成才允许新代次的在线验证；注册、运行循环、服务或关闭确认失败均停止在线授权。关闭时依次移除通知源、注销通知、关闭服务连接及销毁通知端口，任何一步失败仍尝试后续清理；借用的通知源不单独释放。该时序依据 [Apple 的电源通知说明](https://developer.apple.com/library/archive/qa/qa1340/_index.html)及 [IOPMLib 头文件](https://raw.githubusercontent.com/apple-oss-distributions/IOKitUser/main/pwr_mgt.subproj/IOPMLib.h)。

当前 macOS 回调与清理测试使用 Linux 上的 IOKit/CoreFoundation 替身，真实 QuickJS 死循环在确认睡眠之前已关闭；macOS 原生注册测试在 Linux 明确跳过，目标机器的框架加载、调用约定及真实休眠恢复尚未验证。实现已接入 Desktop，不能因此将该平台标为已验收。所有桌面平台在监听不可用时拒绝在线付费，独立免费插件不受该入口影响。Android 深度睡眠、各桌面系统真实整机休眠与真实浏览器历史缓存事件未实测，不能从现有进程暂停或合成生命周期测试推出这些结论。

移动端的挑战和租约预算通过统一的授权计时入口取值。Android 使用计入深度睡眠的 `SystemClock.elapsedRealtimeNanos`，依据 [Android SystemClock](https://developer.android.com/reference/android/os/SystemClock)；iOS 实现使用 `mach_continuous_time`，按系统 timebase 以整数换算纳秒，依据 [Apple mach_time 头文件](https://raw.githubusercontent.com/apple-oss-distributions/xnu/main/osfmk/mach/mach_time.h)。换算检查无效比例和溢出，不使用浮点大计数或用户可调整的墙钟作预算。授权计时与运行生命周期分别由 `AndroidPluginAuthorizationTimeTest`、`IosPluginAuthorizationTimeTest` 及各平台在线运行测试覆盖。

账号截止监控独立于页面运行；退出、切号及截止清理只删除离开账号的使用凭证，不删除插件安装密文、独立存储密钥或本地成果。清理与会话持久化串行，并同时比较账号和登录代次，旧截止不能清掉替换登录。正常令牌刷新保持代次和使用凭证；再次登录后的执行仍需新的在线验证。原账号插件数据保留在原归属下，不自动交给下一账号。

同账号、同设备及同代次下，若旧令牌请求未通过认证且新令牌已经保存，授权链最多重试一次；本地请求拦截器拒绝旧令牌也走同一规则。运行证明会重新签名并生成新 nonce，但运行会话、序号、原请求预算和超时不会重置。退出、切号、设备变化、账号截止以及明确的退款/撤销等业务拒绝不能利用重试恢复授权。

运行意愿在等待仓库或运行锁之前绑定购买账号、登录代次、授权实现与已知产物；等待期间切号、A→B→A 或替换授权实现均取消旧意愿，不能把它转成替换身份的新执行。文件动作的预检查与实际入队也检查同一会话。初始化失败时关闭尚未交给实例的引擎，并释放会话明文。

`PluginRuntimeManager.states` 在首次拒绝和运行中撤销时均保留 `blocked` 状态、明确消息、`authorizationFailure`、稳定的 `reasonCode` 和不含账号资料的 `authorizationGeneration`；调用方不应解析显示文字来判断原因。错误不计作作者崩溃，停用实例不抹除阻断原因，重新在线验证成功后才回到正常运行。界面仍需按当前登录代次选择提示，显著阻断页、弹窗和 CLI 输出接入属于后续验收范围。

插件市场的新付款使用 Paddle。在 Pro 构建中通过公开环境变量 `FOLDERSPAN_PLUGIN_CHECKOUT_URL` 注入后端 `Paddle.CommerceCheckoutURL` 对应的精确 HTTPS 地址。地址不带查询参数，沙盒与正式构建分别配置。缺少此配置时暂停新购，已购插件仍可下载。
