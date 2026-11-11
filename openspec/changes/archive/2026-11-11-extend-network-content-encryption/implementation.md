# 网络内容加密扩展实施记录

## 执行环境（最初基线）

- 执行端：主开发机 `fedora`，Linux x86_64；SSH `webb@frp-leg.com:65464`。
- 工作树：`/home/webb/FolderSpanProjects/worktrees/extend-network-content-encryption`。
- 分支：`feat/extend-network-content-encryption`，实现基线 `a0e2199da886dbd930fbca06563e2bc81de9f615`。
- Pro 基线：`74e68d320011a40197f6d4dd284357fc582c8c77`。
- 2026-11-09 资源复核：20 逻辑 CPU，31 GiB 内存、18 GiB 可用，工作卷 387 GiB 可用。
- 两端不是同一文件系统；规划及三项前置提交通过 Git bundle 导入，远端原 develop 未移动。

## 发布边界（任务 1.1）

发布工作流 `.github/workflows/build-release.yml` 使用 `v*` 标签。本地完整仓库的标签为：

| 发布依据 | 提交 | 普通网络配置 | 当前内容加密契约 |
| --- | --- | --- | --- |
| v1.0.0 | a913fd455340e24e9067b155d003d913551ecf54 | 已有 FTP/SFTP/SMB/WebDAV/S3，序号 1–5 | 没有 StorageContent 格式 |
| v1.0.1 | acbdb206b638141544d224bca7287d64cbf15c80 | 相同字段与序号 | 没有 StorageContent 格式 |

读取两个标签的 `core/src/commonMain/kotlin/com/folderspan/data/main/network/NetworkDriveExtras.kt`，并逐字段比较当前文件；已发布配置定义均保留。NFS/cloud 是当前追加字段 6/7，通用加密引用只能使用后续空闲序号，不复用现有字段。

远端主开发机仓库非浅克隆，但无本地发布标签；其上游为 `origin`（FileManager）。执行 `timeout 25s git ls-remote --tags origin` 返回 `Connection closed by 198.18.0.28 port 22`，退出码 128。本地另有 FolderSpan 上游，远端未配置，不能据此宣称已穷尽发布历史。因此普通配置有正向发布证据；当前加密格式是否另有发布为**未知**。

| 对象 | 兼容判断 | 迁移判断 | 版本判断 |
| --- | --- | --- | --- |
| 普通连接及数据库 extras 容器 | 保留所有已发布字段、类型、默认值、序号和数据库读取行为，采用可选追加引用 | 沿用现有 extras 序列化容器，不重建数据库；须以旧固定夹具验证 | Android/桌面仍由 releaseVersion 注入，默认 1.0.0；不在本变更擅自选择发布版本 |
| 旧内容加密/恢复材料 | 版本发布状态未知，保留识别与现有维护能力，禁止新位置覆盖 | 不新增自动迁移或删除旧数据 | 新位置使用独立格式版本，不联动修改应用版本 |

真实格式复核：文件头 `FSPANENC` v1，恢复包 `FSPANKEY` v1（140 字节），分类恢复 `FSPANCAT` v2，密钥记录 v2；现有身份包含本地账号、连接、根及资料库，不能直接用作可移植位置身份。

## 验证状态

当前任务 42/42；Google Drive 与 Dropbox 已在指定测试账号、桌面 JVM 及 Web→Runtime 测试环境完成公共验收。公网 EdgeOne、Google 应用正式审核、iOS 真机和 iOS 真实网络服务仍不在本轮范围。最新结果与失败实验边界见末尾“2026-11-11 Google Drive／Dropbox 最终测试环境验收”；历史阶段记录保留原始基线，不覆盖最终结果。

## 基础实现与自动化验证（任务 1.2、1.3、2.1）

- NetworkDriveExtras 以 ProtoNumber(8) 追加可选 StorageContentLocationReference，字段仅为 formatVersion、enabled、root（现有 StoragePath）和 vaultId。NetworkState 和 Pro 快照均直接保留原有加密 extras 字节，不增加第二套存储。
- 密码位置使用独立 FSPANVLT v1（124 字节）：版本、UUID、600,000 次 PBKDF2 参数、32 字节盐、12 字节 nonce 和 AES-GCM 包装的随机 32 字节位置主密钥。域分离的 AAD 绑定完整头部；严格长度和派生参数检查先于密码计算。创建采用 12–1024 字符策略，读取不复用创建时的最小长度策略。
- 固定密码向量使用 Node 内置 crypto 独立生成，覆盖空格、中文、重音字符和代理对；现有 iOS 密码原语将最小长度策略留给具体格式调用方，仍保留固定盐长度/派生次数约束。iOS 实机尚未验证。
- 独立 FSPANCMT v1 提交使用位置密钥派生的独立 HMAC 认证用途密钥，绑定位置、操作、条目、父目录、父修订、逻辑名称、对象 ID、长度和摘要。现有 FSPANENC 分块格式的 scope 绑定 vaultId/objectId，稳定 entryId→objectId 关系由 FSPANCMT 认证；替换提交中的条目/对象身份或损坏整个密文头部均不能发布明文。对象可在目标条目确定前准备，逻辑重命名也不重写密文。
- 首轮构建期间新增文件与编译交叠，出现缺失新类；重新完整编译后修正提交记录 Long 零值类型。最终下列命令成功，未以失败的首轮结果充当通过：

```bash
JAVA_HOME=/home/webb/.jdks/corretto-17.0.20.1
ANDROID_HOME=/home/webb/Android/Sdk
./gradlew --no-daemon --max-workers=4 -Pkotlin.compiler.execution.strategy=in-process \
  :core:jvmTest --tests '*UnifiedStorageCompatibilityTest' --tests '*NetworkStateTest' \
  --tests '*StorageContentPasswordLocationTest' --tests '*StorageContentCommitTest' \
  :proMain:jvmTest --tests '*ConfigurationSnapshotsTest'
```

结果：BUILD SUCCESSFUL，2m 10s。日志 /tmp/extend-encryption-foundation-tests.log。协议接入、位置初始化、会话解锁、表单和端到端验收仍按任务清单推进，不能据这些密码/格式测试宣称已支持加密上传。

## 位置初始化验证（任务 2.2）

- 以远端唯一 UUID 候选描述和认证根记录初始化，不使用 CAS 或重命名；发布前后重新完整列举并读回逐字节验证，根记录绑定描述摘要。
- 本机只记录受密码包装的待确认描述，取消后重试复用原 UUID 和根记录，不覆盖已有材料。已有位置必须同时通过密码描述及根记录认证。
- 旧清单、未知保留目录材料、孤立对象、多个候选/根、已知位置缺失材料均拒绝新建。延迟可见后发现冲突的两个执行端都停止受管访问，不删除任何候选。
- 无 CAS 的内存协议后端执行跨本机账号/连接引用恢复、错误密码/篡改、缺失材料、旧格式、取消后重试、候选延迟可见和并发初始化六项测试，全部通过。
- 主开发机命令：与基础验证相同的 JDK/Android 环境，执行 `./gradlew --no-daemon --max-workers=4 -Pkotlin.compiler.execution.strategy=in-process :core:jvmTest --tests '*StorageContentVaultAccessTest'`；BUILD SUCCESSFUL，2m 8s；日志 /tmp/extend-encryption-initialization-tests.log。
- 该结果是协议原语与故障注入验证，不能替代十种真实服务验收；会话平台及传输接入仍未完成。

## 2026-11-09 用户范围修订

用户明确确认当前处于开发阶段，不需要迁移、升级、备份或兼容。后续直接实施新密码位置，不新增恢复文件流程或旧加密格式兼容层。上文发布核对是已执行的历史记录，不再引申兼容/迁移/升级工作。普通读写、防误覆盖、当前格式认证和同密码跨设备解锁仍保留。

## 密钥与会话归属、敏感记录边界（任务 1.4、1.5）

- 新密码操作 setupPassword / unlockPassword 在原生执行端读取并认证远端材料，再使用现有安全 Settings 保护本机主密钥副本；不接入恢复文件备份流程。位置密钥作用域只依赖格式和 vaultId，授权所有权单独绑定账号、连接、目标根与 sessionOwner。
- 本机已经保存主密钥也不能通过旧的无密码 unlock 自动解锁新模式。锁定/关闭清除会话内存；重新打开、目标/账号/会话改变都需要独立密码验证。关闭期间到达的初始化响应不能重新解锁，远端材料保留可供另一个执行端用密码读取。
- 普通配置仅保留 formatVersion/enabled/root/vaultId；更新设置同步白名单及索引。损坏的敏感持久记录解析错误不携带原输入/原异常，日志回归验证无内容密码标记或明文密钥。
- 在主开发机执行 `./gradlew --no-daemon --max-workers=4 -Pkotlin.compiler.execution.strategy=in-process :core:jvmTest --tests '*StorageContentPasswordHostContextTest' --tests '*StorageContentHostContextTest' --tests '*StorageContentVaultAccessTest'`，BUILD SUCCESSFUL，2m 14s；日志 /tmp/extend-encryption-unlock-tests.log。真实移动端密钥存储仍待第 7 组验证。

## 独立发布与并发历史（任务 2.3、2.4）

- 每次写入先上传独立密文对象并流式核对长度/SHA-256，再发布认证追加记录并读回确认；重试沿用原操作/对象 ID，已确认的记录不得换内容。父修订结构在任何远端对象写入前验证。
- 无 CAS 测试覆盖对象/记录阶段取消、响应丢失、截断、已有普通文件保留、不同条目并发合并、同条目分支与删除/修改竞争；未提交对象不进入逻辑视图，损坏记录明确失败。
- 按父修订 DAG 重放，使用稳定条目/父目录身份，名称和时钟不决定胜者；显式保留冲突头，目录重命名保持子条目身份，删除父目录不能隐藏并发子条目。
- 主开发机执行 `./gradlew --no-daemon --max-workers=4 -Pkotlin.compiler.execution.strategy=in-process :core:jvmTest --tests '*StorageContentHistoryTest' --tests '*StorageContentVaultCommitTest' --tests '*StorageContentVaultAccessTest' --tests '*StorageContentPaginationTest' --tests '*KtorS3NetworkClientTest' --tests '*CloudStorageNetworkClientTest'`；BUILD SUCCESSFUL，2m 20s；日志 /tmp/extend-encryption-history-tests.log。
- 此验证为执行层原语与受控协议测试；共用应用传输接入和真实服务仍在后续任务内，尚未宣称端到端可用。

## 完整视图、缓存与检查点（任务 2.5、2.6）

- 认证历史重放显式拒绝缺失/循环父修订、重复操作及已观察记录消失或变更；同进程检查点读取与更新串行，接受前再次校验最新观察，旧并发视图不能覆盖新记录。
- 解码缓存仅在当前远端字节摘要、位置和密钥标识一致时复用；仍完整读取远端材料，缓存不填补缺项。丢弃缓存后可完全从远端重建，同长度篡改仍触发认证失败。
- 复用 Google Drive/Dropbox 的有界完整分页；修复 S3 缺少/矛盾延续状态、截断响应和重复游标误判，目录及递归列举均有上界。新增分页失败回归，并通过已有 S3/Cloud 协议测试。
- 主开发机完整过滤组同上命令通过（2m 10s，日志 /tmp/extend-encryption-history-tests.log）；随后加固检查点初次读取锁，再运行 `./gradlew --no-daemon --max-workers=4 -Pkotlin.compiler.execution.strategy=in-process :core:jvmTest --tests '*StorageContentVaultCommitTest' --tests '*StorageContentHistoryTest' --tests '*StorageContentPaginationTest'`，BUILD SUCCESSFUL，1m 50s；日志 /tmp/extend-encryption-checkpoint-tests.log。
- 已同步 docs/networking/network-protocol-requirements.md 及索引：当前格式、安全提交、初始化冲突、未知材料拒绝、完整视图及新设备未知历史限制；文档明确应用接入和真实服务验收尚在后续组，不把基础测试视为十协议完成。

## Web 密码 API 与真实 Runtime（任务 4.1、4.2）

- 浏览器只发送内容密码到已选 Runtime 的认证 HTTPS/WSS 或严格 loopback 通道。Runtime 执行探测、创建、解锁及文件操作；返回的密码位置引用只含四个公开字段。密码不进入 URL 或浏览器持久配置；敏感请求字节发送后清零，未宣称能够物理清除 JavaScript/Kotlin String。
- 独立内容上下文按连接资源归属；切换、退出及重连使迟到登录与密码响应失效。新增公开 sessionGeneration 供表单清理草稿，失败不能断开已换入的新连接。浏览器回归代码尚待 JS/Karma 运行，任务 4.3 未勾选。
- 主开发机 JDK17 执行 core:jvmTest 六类过滤与 app:headlessRuntime:createDistributable，使用 --no-daemon --max-workers=4 -Pkotlin.compiler.execution.strategy=in-process -PruntimeWebUi=none；主代码和 Runtime 发行目录成功生成。测试首次有两处测试辅助导入/作用域编译错误，修复后再验证，未将首轮失败算通过。
- 随后的 UI/Core 联合命令中 --tests 实际作用于最后的 Shared 任务，Core 因而完整运行：410 suites / 2333 tests / 0 failures / 37 skipped。其中 Web 平台 5、HTTP 8、内容安全 1、密码上下文 6 项均成功。日志 /tmp/extend-encryption-ui-regression.log；Shared 截图调用失败后单独修复重跑，不影响 Core 通过结论。
- 真实 Runtime 使用任务独立 user.home/XDG 目录、512MiB 堆，产物 app/headlessRuntime/build/compose/binaries/main/app/FolderSpan-Runtime/bin/FolderSpan-Runtime；HEAD 5945ee49 加本阶段未提交源码。在 Nextcloud 34.0.5 的自有 UUID 根目录执行 loopback HTTP/WS 和 HTTPS/WSS 两轮：bootstrap、inspect 不创建、setup、不同会话默认锁定、错误密码 UnlockFailed、正确解锁、独立锁定与重连锁定均通过，最终退出会话并删除自有远端测试根。
- 命令：node /tmp/folderspan-encryption-runtime-web-smoke.cjs http://127.0.0.1:12043 /tmp/folderspan-encryption-runtime-web-usz6qged/runtime.log /tmp/folderspan-encryption-acceptance-mlhq9j10/config.json；HTTPS 轮 origin 改为 https://127.0.0.1:12043 并追加 --self-signed-loopback，只信任本任务回环自签名证书，不改系统信任。真实密码与协议凭据仅从 0600 文件读取，不在记录中打印。
- 本次真实交互尚未执行加密文件上传/下载；对应公共 IO 和第六组真实验收仍未完成。已更新 web-ui.md 的公开引用、受保护通道、上下文隔离与生命周期边界，待浏览器完整回归后核对任务 4.4。


## 共用文件访问接入与阶段回归

- Native Host 接入逻辑文件树、普通目录认证绑定、不可变对象路由、独立提交确认及保护的恢复 spool；普通明文按认证分类处理，不从 magic 猜测。Stable StorageReference 追加内容定位信息，普通原生引用仍保留。
- Core 首轮合并回归使用 --no-daemon、JDK17、max-workers=4、in-process，148 tests / 0 failures / 19 skipped（真实 opt-in 等未执行），BUILD SUCCESSFUL 2m52s；日志 /tmp/extend-encryption-core-io-tests.log。其中 VFS9、密码传输4、密码上下文8、公共IO7、账号存储6均通过。
- 之后保护授权变化不丢原 spool、已验证远端对象不依赖本机 cipher cache；Core针对32项全部通过。Shared32项有1个新增断言失败：旧会话临时负ID首次入库本就应转为正DB ID，后续测试修正为区分临时/持久初态，不改生产NetworkState。日志 /tmp/extend-encryption-integrated-ui-io-tests.log。新的VFS/owner/真实Preferences回归仍待后续统一运行。
- 真实 Native17例首轮162s：15失败，Google Drive/Dropbox缺正式grant跳过2例。生产缺陷为前台nonce键超过Java Preferences 80字符且错误使用敏感前缀的Long路径；已安排短非敏感键及实际Preferences/SensitiveSettings二实例恢复回归。FTP/SFTP完整URI装配、SMB和只读源Koin装配属于验收夹具问题，修复后重跑；无协议完整通过，未勾选第六组。
- 已更新 network-protocol-requirements.md 操作矩阵、混用、空间和原生能力限制。跨位置公共Move及目标commit拒绝保源使用真实服务追加验收，不以Native辅助函数或同vault不同owner替代跨密钥证据。

## Android验证准备

- 主开发机Fedora，Android15 x86_64 Resizable_Experimental模拟器。原swiftshader_indirect RenderThread出现SIGSEGV，系统coredump证明不是业务断言；切换swangle并关闭guest Vulkan后启动成功，sys.boot_completed=1，未修改AVD持久配置。
- 任务临时systemd用户单元 folderspan-encryption-android-swangle（1小时自动停止），port5584，只读AVD、不保存快照。收尾仍需主动停止本次单元和ADB。
- 首次误用不存在的androidHostTest任务在任务选择阶段退出，未测试；正确任务为testAndroidHostTest / connectedAndroidDeviceTest。
- 随后的正确命令用JDK17、独立test applicationId、仅选择新密码Android测试：Android Main编译通过，deviceTest dex合并因Java heap space失败。仓库driver默认2GiB；尚未执行设备密码用例，不能宣称Android验收通过。后续临时增加driver堆并减并发，不修改全局配置。

## 真实 Native 第三轮与共用读取验收（任务 3.1、3.2）

- 2026-11-09主开发机，f314c7f5加本任务工作树：第三轮78项，71通过、5失败、2缺正式grant跳过；总546.92s。独立Test fork的user.home/XDG/FTPS信任库与真实服务均隔离，driver仍使用原Gradle缓存。日志和10套XML见任务私有evidence/native-round3，不包含凭据。
- 完整Native流程并清理成功的8方法覆盖6类协议：SFTP密码/私钥、SMB、NFSv3/v4、WebDAV、S3、Seafile；HTTP和LinkShare只读源到加密目标的公共复制2项通过。尚不代替Headless/Web/移动端矩阵，未勾第六组全部协议。
- 路径协议第一引用不带cloud账号/connectionId，已实际完成密码设置、上传、跨本机引用解锁、下载比对、混用、改名、删除、错误密码不改数据及中断后核对。无加密引用及作用域外的普通路径保留原分派；新的任务端点ID只对内容位置追加公开确定性后缀，开关和凭据不参与ID。
- IO11、密码传输8、密码上下文9、VFS17、LocalUpload6、ShareRoute6、FTP配置1、真实完整列表3项全部通过。包括完全损坏受管头部不降级、不替换原目标，普通FSPANENC前缀原样读取，已注册stage任务/身份隔离、原生写入重建inode后的明确收尾、cipher只读及退出后不删恢复密文。
- FTP/FTPS四种模式失败已定位到取消后的数据socket：commons-net storeFile只捕获IOException，进度回调的CancellationException越过数据流close；已改为显式stream/use关闭，待下一轮真实回归。隐藏列表问题和SMB缓存问题已修，真实complete-list FTP/FTPS/SMB三例均通过。
- Nextcloud在最后删除阶段超过原240s。一次性实例使用管理员登录密码作每个DAV请求Basic认证约309–333ms；官方occ创建专用app password后相同207请求为20.8–41.6ms（三样本）。只更换私有夹具为正式app password，未提高超时或改变生产；下一轮同时补同位置双端交错写。
- 前台恢复nonce持久性使用真实进程测试：私有Java Preferences Long和现有FileAesGcmSecretVault String各写fixture42后Runtime.halt(0)，新JVM读得preferencesPersisted=false、protectedStringPersisted=true。证据目录/tmp/folderspan-foreground-crash-probe-phyrzk06，仅任务自有数据。已沿现有auth String vault保存nonce，严格坏值失败不新建；真实FileVault重开回归通过。
- 主开发机新增另一个用户virt-manager虚拟机后可用内存降低，已核实不属于本任务且未操作。后续重型验证保持排队；本任务原Android模拟器已按临时单元1小时限制自动停止。

### 2026-11-10 第四轮原生与表单验收

- 执行端为远程主开发机 Fedora，工作树 `/home/webb/FolderSpanProjects/worktrees/extend-network-content-encryption`，基于 `f314c7f5` 加本轮未提交实现；未同步到其他平台冒充验证。
- 统一单 Gradle 窗口使用 JDK 17、`--no-daemon --no-parallel --max-workers=2`、in-process 编译、driver 4 GiB；Core/Shared 测试分别使用私有数据目录和隔离偏好设置。
- `/tmp/extend-encryption-targeted-round4.log`：4m18s 成功，Core 63 项与 Shared 34 项，共 97 项通过，无失败或跳过。XML 与日志快照保存在本任务私有证据目录 `evidence/targeted-round4`。
- Core 包含 FTP/FTPS 主动/被动四方法、Nextcloud 双端交错写入方法（共 5），私有 IO 路由 11、LocalUploadSource 6、逻辑访问 17、密码 Host 9、密码传输 8、WebUi 平台 7。FTP 流式取消后的连接收尾修复已获真实服务验证；Nextcloud 使用隔离夹具的官方 app password，未提高测试超时。
- Shared 六类测试共 34 项，覆盖新增/编辑、密码状态和生命周期、临时编号首次持久保存、已有编号保留、不同表单的连接归属、默认保存与十协议真实组件截图。Google Drive/Dropbox 示例根目录截图已重新生成；这两张截图不代表正式服务验收。
- 第三轮已通过的 SFTP 两认证、SMB、NFS 两版本、WebDAV、S3、Seafile 证据保持有效；现有授权覆盖的八类协议原生主流程全部通过。Headless/Web 入口、跨位置任务、空间不足、性能与移动端仍需后续验证；Google Drive/Dropbox 缺少正式测试授权仍保留未验收。

### 2026-11-10 跨位置与真实磁盘不足验收

- `NetworkContentEncryptionCrossLocationAcceptanceTest` 两个真实 SFTP/Nextcloud 用例均通过（1m30s，2/0/0）：独立密码位置经公共复制与生产 Move 执行；在本次唯一目标命名空间中于密文对象写完后撤销写权限，真实认证提交失败，源可重新下载且目标逻辑目录不暴露半成品；恢复权限后清理本次根。
- 首轮 Cross 因 Test 私有 HOME 隔离导致 Podman 查找错误存储而失败；夹具显式传入该任务容器原有 storage identity，已在同一私有 HOME/XDG 下实测可见。未改变应用隔离，未修改生产文件访问限制。
- `NetworkContentEncryptionDiskSpaceAcceptanceTest` 在独立 user/mount namespace 的 12 MiB tmpfs 中通过（13s，1/0/0）：真实 ENOSPC 分别发生于加密暂存和解密发布，原始源、原目标与远端记录保持不变，未认证/部分明文清理，释放填充空间后同任务重试成功。
- 首轮磁盘测试的英文错误断言遇到中文系统消息；使用同一 JDK 实际 tmpfs 探针复现后，仅测试 runner 固定 C locale，并保留严格 ENOSPC 与原异常链诊断。生产代码未为此调整。
- 两组成功 XML/log 见本任务私有 `evidence/cross-vault-round2` 与 `evidence/disk-space-round2`；README 提供不依赖临时脚本的可复现命令。两组仅操作本次创建的随机根，临时挂载已随进程卸载。

### 2026-11-10 Android 主开发机设备验证

- 主开发机 SDK API35/x86_64 镜像，独立随机 AVD 目录、480×800 单屏、1536 MiB、swangle，未修改已有 AVD；JDK17、driver6 GiB、单 worker/in-process，避免前次 D8 默认2 GiB堆耗尽。本次命令为 `:core:testAndroidHostTest` 两目标类及 `:core:connectedAndroidDeviceTest` 精确类过滤，测试包 `com.folderspan.encryption.device.test`。
- 首轮实际 Host9项通过、设备2项中1项失败。设备真实错误为 Android `Files.getFileStore` 的 `SecurityException`；不是算法向量不一致。共享文件保护仅改一行，复用同文件已有的 `FileSystems.supportedFileAttributeViews` 判断，原有0600原子创建与 owner-only复核保持完整。
- 第二轮2m45s成功：Host9项和设备2项全部通过，固定密码向量、受保护密钥关闭锁定与真实文件加解密已实测；XML/log保存于私有 `evidence/android-small-round2`。模拟器由脚本退出trap停止。
- iOS未在本轮指定的Linux主开发机实测，任务7.2中该组合保留未验证；不将Android结果冒充iOS。

## 2026-11-10 恢复后的完整 JVM 回归

- 主开发机 Fedora、原工作树、HEAD `96ce33de` 加本任务未提交改动。命令 `python3 /tmp/run-encryption-full-xvfb.py`：JDK17、独立认证 Xvfb、`./gradlew --no-configuration-cache --no-daemon --no-parallel --max-workers=2 --continue -Pkotlin.compiler.execution.strategy=in-process -I /tmp/extend-encryption-full-xvfb.init.gradle :core:jvmTest --rerun :app:shared:jvmTest --rerun`，driver 4GiB。禁用配置缓存并显式转发 DISPLAY/XAUTHORITY，避免旧图形认证。
- BUILD SUCCESSFUL，5m17s。XML及日志快照保存于私有 `evidence/resume-full-jvm`；Gradle、测试JVM和Xvfb均已退出。跳过项包含opt-in真实服务，不冒充协议已验收。
- 网络协议文档第9.5节覆盖操作、普通文件混用、临时空间、任务恢复及受管条目原生能力限制，与逻辑访问、传输、IO回归一致。HTTP/LinkShare真实复制各1项，HTTPS目录provider mock禁止写入及Shared只读/无执行能力提示均已通过，HTTPS只读源未单独进行真实服务实测。
- 用户再次明确Google Drive/Dropbox保留未验证，6.7/6.8不勾选。原开发阶段边界继续有效：不做迁移、升级、备份或旧加密格式兼容。

实际计数：{"core": {"tests": 2387, "failures": 0, "errors": 0, "skipped": 47}, "app/shared": {"tests": 548, "failures": 0, "errors": 0, "skipped": 0}}

## 2026-11-10 发行 Runtime 与 Chrome JS 协议复验

- HEAD `96ce33de` 加本工作树实现。Headless Runtime 新发行包含 `java.security.jgss`、`java.rmi` 和 `java.management`；前者修复SMB缺少JGSS类，后两者补足SSH库动态依赖。发行包与Core/Shared JS/Wasm编译成功，日志 `/tmp/extend-encryption-resume-runtime-web-build.log`，2m38s。
- 真实Chrome JS通过公开Network→所选Runtime接口运行13项文件工作流，协议XML为13 tests / 0 failures / 0 skipped：FTP/FTPS主动被动4、SFTP密码/私钥2、SMB1、NFSv3/v4 2、WebDAV1、S3/Nextcloud/Seafile各1。Google Drive/Dropbox没有正式授权夹具，在独立fixture清单明确skipped，不冒充XML已验。
- 每项覆盖首次设置、受管上传、不同本机引用同密码解锁下载并比对、普通文件共存、改名/删除、错误密码不写以及中断后核对；与 `native-round3` 成功的SFTP/SMB/NFS/WebDAV/S3/Seafile、`targeted-round4` 修复后FTP4/Nextcloud与双端交错写证据合并核对。Native先前失败不计为通过。
- 私有快照 `evidence/resume-browser` 包含协议XML、脱敏分协议结果、原始完整命令与日志；命令使用 `-PstorageContentBrowserTest=true :core:jsBrowserTest --rerun` 与精确方法过滤。13项通过不代表整轮Gradle全绿：同轮另一个生命周期测试断言失败，4.3/4.4/7.1继续保留至修复复验。Wasm当前仅编译，后续真实运行另记。
- 服务版本：vsftpd3.0.5、OpenSSH10.0p1、Samba4.22.11、nfs-ganesha6.5、Apache2.4.69、Garage2.5.0、Nextcloud34.0.5、Seafile13.0.28。原生服务版本及历史XML逐项保存在私有 `native-evidence-resume-summary.json`。
- Runtime与两个fixture已按进程所有权停止。完成任务6.1–6.6、6.9–6.10；6.7/6.8按用户要求保留未验。

## 原生版本与分享边界专项（任务3.5）

- 新增 `NetworkContentEncryptionCapabilitiesTest` 三项，stub provider断言受管根/文件不调用原生版本、恢复和分享；关闭开关仍保护已有位置，大小写私有命名空间无配置时也不可分享；范围外普通文件保留完整StorageReference与原生能力。
- 主开发机在性能runner首轮同一JVM命令运行，三项全通过；XML在私有 `performance-dgljdb6y/SFTP-write-test-results/TEST-com.folderspan.service.network.NetworkContentEncryptionCapabilitiesTest.xml`。同轮性能因隔离目录前置检查失败未开始远端写入，不能表述整体构建成功。
- 结合完整JVM、当前协议配置夹具和普通文件共存真实验收，完成3.5，未增加生产接口或分享能力。

## 2026-11-10 前轮 iOS 裸 runner 部分实测（历史失败记录）

- Mac.lan / Darwin arm64，10核16GiB，执行前33GiB空余；Xcode27.2/27B52、iOS27.2 iPhone18Pro模拟器、Corretto17.0.21。原树 `/Users/webb/FolderSpanProjects/FolderSpan` 的5处既有修改完整保留。
- 独立副本基于client `96ce33de`，同步Fedora工作树binary patch和15个必要未跟踪Kotlin源码，Pro为实际gitlink `8e813582`。patch SHA256 `3cd581f3f5e377dff743a85cd225ce794a22065063c0a03d8548f49dabb732de`；完整bundle/tar指纹与命令在私有 `evidence/resume-ios/identity.json`、`README.md`。未复制凭据或构建产物。
- JDK17、`--no-daemon --no-parallel --max-workers=2`、driver4GiB、in-process、`-PstorageContentIosAppTest=true :core:linkDebugTestIosSimulatorArm64` 第二轮1m53s成功。首轮全局WebRTC路径断链，只通过任务独立 `IOS_NATIVE_XCFRAMEWORKS_ROOT` 修正，不改Mac全局链。
- 专用模拟器运行 `:core:iosSimulatorArm64Test` 精确过滤五类，38s，29项/25通过/4失败/0跳过：PasswordLocation5、PasswordHostContext9、PasswordTransfers8、FileProtectionIos2均通过；KeyStoreIos5项中1通过4失败，真实SecItem错误 `-34018`。
- 裸runner与默认Keychain组App均有同样权限失败；显式entitlement的临时签名被AMFI拒绝，现有开发签名在SSH下私钥交互不可用。未解锁系统Keychain或改ACL，未放宽/跳过SecItem断言。App启动退出0不被当作测试通过，按实际测试事件核对。
- 本次覆盖UTF8固定向量、跨本机引用恢复、锁定与真实本地文件加解密，不冒充iOS真实网络协议或真机验收。保留Keychain失败和7.2未勾，Android已有9Host+2Device通过不能代替该项。
- 本任务专用模拟器与App已删除，原树status保持不变，GradleDaemon为0；独立源码及原始XML/log保留，脱敏证据已复制至Fedora私有 `evidence/resume-ios`。

## 性能首轮Nextcloud超时记录

- SFTP已完成三轮写入/读取及三个独立JVM冷缓存阶段。Nextcloud三轮测量触发既定30分钟上限，XML为1项/1失败，1800.154s，TimeoutCancellationException，无其它错误。未产生成功样本JSON，不把物理对象进度补作计时数据。私有日志/XML和只读进度保留在 `performance-resume-1dn8e46t`。
- 规格要求实测并记录样本数，不规定三轮；后续Nextcloud使用明确的一轮样本重测，报告区分SFTP n=3和Nextcloud n=1，保留原超时与小文件高开销风险，不改安全校验或隐藏原失败。

## 2026-11-10 最终 JS/Wasm 生命周期复验（任务4.3、4.4）

- 全协议Chrome JS的13项成功与独立生命周期失败分开保留。失败根因为测试在createSettings初始化前取raw设置快照，把已有设置密钥库基础记录误判为内容密码持久化。修复仅调整测试基线，保留逐值内容密码拒绝、目标切换、迟到响应、断线与任务引用断言；未修改生产行为。
- 复用同源测试和已有WebUiBrowserHttp/Clock，增加JS/Wasm两个小型fixture URL helper；仅在 `-PstorageContentBrowserTest=true` 下注册对应测试目录，不新增依赖。首轮expect/actual同模块编译错误已修正，失败日志保留。
- 最终同一Gradle命令运行Chrome JS生命周期1项、Wasm生命周期与真实SFTP密码加解密2项，均通过，BUILD SUCCESSFUL 2m12s。Wasm只实测这个子集，不宣称完整13协议矩阵通过。精确命令、XML、scope.json在私有 `evidence/resume-browser-final`。
- 结合已有HTTP/WS、HTTPS/WSS Runtime真实交互与客户端web-ui.md安全通道、上下文归属和不确定提交说明，完成4.3/4.4。Runtime、两个fixture、Gradle及Chrome进程均已退出；性能用服务容器在最终性能结束后统一停止。

## 四份 delta 规格逐条证据映射

以下按各Requirement与Scenario映射实际证据。完整JVM的47项条件跳过不算真实协议通过；Google Drive/Dropbox正式授权及iOS Keychain保留未验，Wasm只验证SFTP子集。真实服务、失败和复验快照均见前文。

## access-network-drives/spec.md

| Requirement / Scenario | 对应证据 | 验证边界 |
| --- | --- | --- |
| **Writable network protocols share content encryption** | NetworkContentEncryptionAcceptanceTest；native-round3 与 targeted-round4；Chrome JS13项和最终JS1/Wasm2项XML | 原生八协议已有证据；Chrome JS经新版发行Runtime13组合全通过；Google Drive/Dropbox缺正式授权 |
| Use existing path-based protocols | NetworkContentEncryptionAcceptanceTest；native-round3 与 targeted-round4；Chrome JS13项和最终JS1/Wasm2项XML | 原生八协议已有证据；Chrome JS经新版发行Runtime13组合全通过；Google Drive/Dropbox缺正式授权 |
| Use newly added writable protocols | NetworkContentEncryptionAcceptanceTest；native-round3 与 targeted-round4；Chrome JS13项和最终JS1/Wasm2项XML | 原生八协议已有证据；Chrome JS经新版发行Runtime13组合全通过；Google Drive/Dropbox缺正式授权 |
| Verify through desktop and Runtime | 文档站 content-encryption 双语协议/平台矩阵；真实服务版本；Android host9/device2 | Google Drive/Dropbox正式授权缺失；iOS正规XCTest宿主45项通过（含真实Keychain），真机与iOS真实网络服务未验；Web按本轮结果 |
| Keep read-only sources read-only | NetworkContentEncryptionReadOnlySourceAcceptanceTest：HTTP目录、LinkShare至SFTP加密目标，反向上传拒绝，2项PASS；HttpDirectoryNetworkClientTest HTTPS只读配置；StorageContentSectionTest只读/能力限制 | HTTPS目录源未单独实测；不将HTTP当HTTPS证据 |
| **Managed entries retain stable logical identities** | StorageContentLogicalAccessTest、StorageContentPasswordTransfersTest、StorageContentIoRoutingTest；cross-vault-round2；VaultCommit/History/Pagination | 原生单测、跨位置SFTP/Nextcloud真实服务证据；Chrome JS13协议与Wasm SFTP真实入口通过 |
| Rename or move a managed entry | StorageContentLogicalAccessTest、StorageContentPasswordTransfersTest、StorageContentIoRoutingTest；cross-vault-round2；VaultCommit/History/Pagination | 原生单测、跨位置SFTP/Nextcloud真实服务证据；Chrome JS13协议与Wasm SFTP真实入口通过 |
| Copy or move between encrypted positions | NetworkContentEncryptionCrossLocationAcceptanceTest：SFTP/Nextcloud，2项PASS；cross-vault-round2 | 不同密码位置；目标真实提交权限失败保源，非同vault换owner替代 |
| Perform work outside the foreground upload screen | StorageContentLogicalAccessTest、StorageContentPasswordTransfersTest、StorageContentIoRoutingTest；cross-vault-round2；VaultCommit/History/Pagination | 原生单测、跨位置SFTP/Nextcloud真实服务证据；Chrome JS13协议与Wasm SFTP真实入口通过 |
| Enumerate a partially uploaded or damaged location | StorageContentLogicalAccessTest、StorageContentPasswordTransfersTest、StorageContentIoRoutingTest；cross-vault-round2；VaultCommit/History/Pagination | 原生单测、跨位置SFTP/Nextcloud真实服务证据；Chrome JS13协议与Wasm SFTP真实入口通过 |
| **Ordinary network operations remain compatible** | StorageContentIoRoutingTest、NetworkEditorTransferTest、StorageAccountStoreTest、ShareNetworkRouteClientTest；各协议普通文件共存流程 | Capabilities专项3项通过：受管拒绝原生版本/分享，范围外普通引用保留 |
| Load an existing ordinary connection | StorageContentIoRoutingTest、NetworkEditorTransferTest、StorageAccountStoreTest、ShareNetworkRouteClientTest；各协议普通文件共存流程 | Capabilities专项3项通过：受管拒绝原生版本/分享，范围外普通引用保留 |
| Read historical plaintext after enabling encryption | StorageContentIoRoutingTest、NetworkEditorTransferTest、StorageAccountStoreTest、ShareNetworkRouteClientTest；各协议普通文件共存流程 | Capabilities专项3项通过：受管拒绝原生版本/分享，范围外普通引用保留 |
| Destination authorization expires or the key locks | StorageContentIoRoutingTest、NetworkEditorTransferTest、StorageAccountStoreTest、ShareNetworkRouteClientTest；各协议普通文件共存流程 | Capabilities专项3项通过：受管拒绝原生版本/分享，范围外普通引用保留 |

## manage-network-drives/spec.md

| Requirement / Scenario | 对应证据 | 验证边界 |
| --- | --- | --- |
| **Protocol add screens and default persistence** | NetworkStorageFormTest、NetworkAddInlineFormTest、StorageContentSectionTest及对应状态测试；Shared targeted-round4共34项 | 完整JVM通过：Core2387项、Shared548项，无失败 |
| Save a persisted network entry | NetworkStorageFormTest、NetworkAddInlineFormTest、StorageContentSectionTest及对应状态测试；Shared targeted-round4共34项 | 完整JVM通过：Core2387项、Shared548项，无失败 |
| Save a session-only network entry | NetworkStorageFormTest、NetworkAddInlineFormTest、StorageContentSectionTest及对应状态测试；Shared targeted-round4共34项 | 完整JVM通过：Core2387项、Shared548项，无失败 |
| Save fails without creating a session-only substitute | NetworkStorageFormTest、NetworkAddInlineFormTest、StorageContentSectionTest及对应状态测试；Shared targeted-round4共34项 | 完整JVM通过：Core2387项、Shared548项，无失败 |
| Default FTP port | NetworkStorageFormTest、NetworkAddInlineFormTest、StorageContentSectionTest及对应状态测试；Shared targeted-round4共34项 | 完整JVM通过：Core2387项、Shared548项，无失败 |
| **新增存储选择与账号管理** | Shared targeted-round4表单/状态测试；十协议真实组件截图；CloudStorageNetworkClientTest | 已记录通过；第三方云正式授权边界独立保留 |
| 保存新连接 | Shared targeted-round4表单/状态测试；十协议真实组件截图；CloudStorageNetworkClientTest | 已记录通过；第三方云正式授权边界独立保留 |
| 刷新不改变连接身份 | Shared targeted-round4表单/状态测试；十协议真实组件截图；CloudStorageNetworkClientTest | 已记录通过；第三方云正式授权边界独立保留 |
| 在原页面切换协议 | Shared targeted-round4表单/状态测试；十协议真实组件截图；CloudStorageNetworkClientTest | 已记录通过；第三方云正式授权边界独立保留 |
| 在原页面编辑新增连接 | Shared targeted-round4表单/状态测试；十协议真实组件截图；CloudStorageNetworkClientTest | 已记录通过；第三方云正式授权边界独立保留 |
| **Encryption settings remain compact on shared forms** | StorageContentSectionTest；Shared targeted-round4截图；文档十协议新增截图 | 已记录通过；只读/能力限制不转成支持声明 |
| Open an add or edit form | StorageContentSectionTest；Shared targeted-round4截图；文档十协议新增截图 | 已记录通过；只读/能力限制不转成支持声明 |
| Open a read-only or unsupported protocol | StorageContentSectionTest；Shared targeted-round4截图；文档十协议新增截图 | 已记录通过；只读/能力限制不转成支持声明 |
| **Password setup and unlock use one contextual dialog** | StorageContentSectionTest与密码状态/生命周期测试；StorageContentPasswordLocationTest；targeted-round4 | 已记录通过；新建12至1024字符与已有密码原样验证 |
| Validate a new password | StorageContentSectionTest与密码状态/生命周期测试；StorageContentPasswordLocationTest；targeted-round4 | 已记录通过；新建12至1024字符与已有密码原样验证 |
| Unlock a position on another device | StorageContentSectionTest与密码状态/生命周期测试；StorageContentPasswordLocationTest；targeted-round4 | 已记录通过；新建12至1024字符与已有密码原样验证 |
| **Encryption setup participates in the existing save lifecycle** | NetworkStorageFormTest、NetworkAddInlineFormTest及对应状态测试；targeted-round4 | 已记录通过；先远端确认再本地保存，失败无会话回退 |
| Save a newly configured encrypted connection | NetworkStorageFormTest、NetworkAddInlineFormTest及对应状态测试；targeted-round4 | 已记录通过；先远端确认再本地保存，失败无会话回退 |
| Test without saving | NetworkStorageFormTest、NetworkAddInlineFormTest及对应状态测试；targeted-round4 | 已记录通过；先远端确认再本地保存，失败无会话回退 |
| Remote setup or local persistence fails | NetworkStorageFormTest、NetworkAddInlineFormTest及对应状态测试；targeted-round4 | 已记录通过；先远端确认再本地保存，失败无会话回退 |
| Change the target or cancel editing | NetworkStorageFormTest、NetworkAddInlineFormTest及对应状态测试；targeted-round4 | 已记录通过；先远端确认再本地保存，失败无会话回退 |

## unified-storage/encryption/spec.md

| Requirement / Scenario | 对应证据 | 验证边界 |
| --- | --- | --- |
| **Encryption is explicit and scoped** | StorageContentPasswordTransfersTest、StorageContentIoRoutingTest、StorageContentLogicalAccessTest；各协议原生共存验收 | 已记录通过；仅影响后续写入并保留在途策略 |
| Enable content encryption for a directory | StorageContentPasswordTransfersTest、StorageContentIoRoutingTest、StorageContentLogicalAccessTest；各协议原生共存验收 | 已记录通过；仅影响后续写入并保留在途策略 |
| Backend cannot safely update the classification manifest | StorageContentPasswordTransfersTest、StorageContentIoRoutingTest、StorageContentLogicalAccessTest；各协议原生共存验收 | 已记录通过；仅影响后续写入并保留在途策略 |
| Existing plaintext is encountered | StorageContentPasswordTransfersTest、StorageContentIoRoutingTest、StorageContentLogicalAccessTest；各协议原生共存验收 | 已记录通过；仅影响后续写入并保留在途策略 |
| Disable encryption after writing managed files | StorageContentPasswordTransfersTest、StorageContentIoRoutingTest、StorageContentLogicalAccessTest；各协议原生共存验收 | 已记录通过；仅影响后续写入并保留在途策略 |
| **Encryption keys remain under user control** | StorageContentPasswordLocationTest、StorageContentPasswordHostContextTest、StorageAccountStoreTest；Android host9/device2；WebUiStorageContentPlatformTest | 原生/Android已记录；iOS正规XCTest宿主45项通过（含真实Keychain），真机与iOS真实网络服务未验；Web浏览器按本轮结果填写 |
| Recover on a different trusted execution host | StorageContentPasswordLocationTest、StorageContentPasswordHostContextTest、StorageAccountStoreTest；Android host9/device2；WebUiStorageContentPlatformTest | 原生/Android已记录；iOS正规XCTest宿主45项通过（含真实Keychain），真机与iOS真实网络服务未验；Web浏览器按本轮结果填写 |
| Account is disconnected | StorageContentPasswordLocationTest、StorageContentPasswordHostContextTest、StorageAccountStoreTest；Android host9/device2；WebUiStorageContentPlatformTest | 原生/Android已记录；iOS正规XCTest宿主45项通过（含真实Keychain），真机与iOS真实网络服务未验；Web浏览器按本轮结果填写 |
| Password is wrong or the description is damaged | StorageContentPasswordLocationTest、StorageContentPasswordHostContextTest、StorageAccountStoreTest；Android host9/device2；WebUiStorageContentPlatformTest | 原生/Android已记录；iOS正规XCTest宿主45项通过（含真实Keychain），真机与iOS真实网络服务未验；Web浏览器按本轮结果填写 |
| Save or synchronize a configured connection | StorageContentPasswordLocationTest、StorageContentPasswordHostContextTest、StorageAccountStoreTest；Android host9/device2；WebUiStorageContentPlatformTest | 原生/Android已记录；iOS正规XCTest宿主45项通过（含真实Keychain），真机与iOS真实网络服务未验；Web浏览器按本轮结果填写 |
| **Encrypted data is authenticated and recoverable** | StorageContentVaultCommitTest、StorageContentPasswordTransfersTest、StorageContentIoRoutingTest；cross-vault-round2；disk-space-round2 | 已记录故障/取消/真实ENOSPC及提交失败保源；完整JVM Core2387/Shared548均无失败 |
| Ciphertext is truncated or altered | StorageContentVaultCommitTest、StorageContentPasswordTransfersTest、StorageContentIoRoutingTest；cross-vault-round2；disk-space-round2 | 已记录故障/取消/真实ENOSPC及提交失败保源；完整JVM Core2387/Shared548均无失败 |
| Resume an encrypted upload | StorageContentVaultCommitTest、StorageContentPasswordTransfersTest、StorageContentIoRoutingTest；cross-vault-round2；disk-space-round2 | 已记录故障/取消/真实ENOSPC及提交失败保源；完整JVM Core2387/Shared548均无失败 |
| Interrupted publication or insufficient temporary space | StorageContentVaultCommitTest；NetworkContentEncryptionDiskSpaceAcceptanceTest；disk-space-round2 | 12MiB独占tmpfs真实ENOSPC；1项PASS；移动端空间故障未验 |
| **Managed identity survives damaged ciphertext headers** | StorageContentLogicalAccessTest、StorageContentHistoryTest、StorageContentPaginationTest、StorageContentVaultCommitTest；Nextcloud双端交错 | 已记录通过；无可信检查点的新设备不能检测全部隐藏历史 |
| Managed ciphertext loses its complete header | StorageContentLogicalAccessTest、StorageContentHistoryTest、StorageContentPaginationTest、StorageContentVaultCommitTest；Nextcloud双端交错 | 已记录通过；无可信检查点的新设备不能检测全部隐藏历史 |
| Two clients update one encryption scope | StorageContentLogicalAccessTest、StorageContentHistoryTest、StorageContentPaginationTest、StorageContentVaultCommitTest；Nextcloud双端交错 | 已记录通过；无可信检查点的新设备不能检测全部隐藏历史 |
| Scope manifest cannot be authenticated after recovery | StorageContentLogicalAccessTest、StorageContentHistoryTest、StorageContentPaginationTest、StorageContentVaultCommitTest；Nextcloud双端交错 | 已记录通过；无可信检查点的新设备不能检测全部隐藏历史 |
| Delete races with a modification | StorageContentLogicalAccessTest、StorageContentHistoryTest、StorageContentPaginationTest、StorageContentVaultCommitTest；Nextcloud双端交错 | 已记录通过；无可信检查点的新设备不能检测全部隐藏历史 |
| Backend returns an incomplete or older history | StorageContentLogicalAccessTest、StorageContentHistoryTest、StorageContentPaginationTest、StorageContentVaultCommitTest；Nextcloud双端交错 | 已记录通过；无可信检查点的新设备不能检测全部隐藏历史 |
| **Location initialization preserves existing data** | StorageContentVaultAccessTest、StorageContentPasswordLocationTest；implementation任务2.2 | 已记录通过；旧格式只拒绝与保留，不迁移兼容 |
| Two devices initialize the same location | StorageContentVaultAccessTest、StorageContentPasswordLocationTest；implementation任务2.2 | 已记录通过；旧格式只拒绝与保留，不迁移兼容 |
| An existing legacy location is selected | StorageContentVaultAccessTest、StorageContentPasswordLocationTest；implementation任务2.2 | 已记录通过；旧格式只拒绝与保留，不迁移兼容 |
| Known password location metadata disappears | StorageContentVaultAccessTest、StorageContentPasswordLocationTest；implementation任务2.2 | 已记录通过；旧格式只拒绝与保留，不迁移兼容 |

## web-management-client/spec.md

| Requirement / Scenario | 对应证据 | 验证边界 |
| --- | --- | --- |
| **Advanced actions report availability and lifecycle honestly** | WebUiStorageContentPlatformTest、StorageContentPlatformBrowserTest；docs/networking/web-ui.md 56-66 | JVM平台及JS/Wasm生命周期通过；不保证页面关闭调度继续 |
| Encrypted storage is locked | WebUiStorageContentPlatformTest、StorageContentPlatformBrowserTest；docs/networking/web-ui.md 56-66 | JVM平台及JS/Wasm生命周期通过；不保证页面关闭调度继续 |
| Browser closes during a scheduled sync | WebUiStorageContentPlatformTest、StorageContentPlatformBrowserTest；docs/networking/web-ui.md 56-66 | JVM平台及JS/Wasm生命周期通过；不保证页面关闭调度继续 |
| **Encryption passwords are transient inputs to the selected Runtime** | WebUiStorageContentPlatformTest、WebUiHttpServerTest、WebUiStorageContentSecurityTest、StorageContentPlatformBrowserTest；真实HTTP/WS及HTTPS/WSS smoke | 真实HTTP/WS与HTTPS/WSS、Chrome JS/Wasm生命周期通过 |
| Set a password for a new network entry | WebUiStorageContentPlatformTest、WebUiHttpServerTest、WebUiStorageContentSecurityTest、StorageContentPlatformBrowserTest；真实HTTP/WS及HTTPS/WSS smoke | 真实HTTP/WS与HTTPS/WSS、Chrome JS/Wasm生命周期通过 |
| Refuse a password operation over remote plaintext HTTP | WebUiStorageContentPlatformTest、WebUiHttpServerTest、WebUiStorageContentSecurityTest、StorageContentPlatformBrowserTest；真实HTTP/WS及HTTPS/WSS smoke | 真实HTTP/WS与HTTPS/WSS、Chrome JS/Wasm生命周期通过 |
| Password or setup fails | WebUiStorageContentPlatformTest、WebUiHttpServerTest、WebUiStorageContentSecurityTest、StorageContentPlatformBrowserTest；真实HTTP/WS及HTTPS/WSS smoke | 真实HTTP/WS与HTTPS/WSS、Chrome JS/Wasm生命周期通过 |
| **Runtime changes invalidate encryption context** | StorageContentPlatformBrowserTest、WebUiStorageContentPlatformTest；sessionGeneration及表单生命周期测试 | JS和Wasm生命周期均通过迟到响应、断线、重连及不确定操作断言 |
| Switch Runtime while a password request is in flight | StorageContentPlatformBrowserTest、WebUiStorageContentPlatformTest；sessionGeneration及表单生命周期测试 | JS和Wasm生命周期均通过迟到响应、断线、重连及不确定操作断言 |
| Refresh the browser or lose the session | StorageContentPlatformBrowserTest、WebUiStorageContentPlatformTest；sessionGeneration及表单生命周期测试 | JS和Wasm生命周期均通过迟到响应、断线、重连及不确定操作断言 |
| Disconnect during publication | StorageContentPlatformBrowserTest、WebUiStorageContentPlatformTest；sessionGeneration及表单生命周期测试 | JS和Wasm生命周期均通过迟到响应、断线、重连及不确定操作断言 |


## 文档站最终交付（任务5.5）

- 独立文档工作树 `/home/webb/FolderSpanProjects/worktrees/extend-network-content-encryption-docs`，分支 `docs/extend-network-content-encryption`，提交 `82ee488b8cc40f72e28871b679d4f480e7da533a`（docs(network): 完善内容加密教程与分平台验收状态），提交后工作树干净。
- 39文件为26篇中英文教程、索引与12张截图。十种目标协议均说明默认关闭、同位置密码、首次保存、旧格式拒绝覆盖、元数据可见及密码遗忘限制，保留HTTP/LinkShare只读边界。JS八协议13组合、Wasm仅SFTP子集、Android模拟器9+2、iOS25通过/4权限失败和Google Drive/Dropbox未验均已双语同步。
- `npm ci`复核依赖后，最终 `npm run typecheck`、`npm run build`（zh-Hans/en）、`npm run check:i18n`（376篇/632处文案）、`npm run check:doc-anchors`（35,338链接/锚点）和diff检查均通过。没有把截图或文档构建算作第三方正式授权验收。
- 脱敏命令与检查日志快照在私有 `evidence/resume-docs-final`。无关主文档工作树法律页改动未触碰。

## 2026-11-10 最终性能实测（任务7.3）

正式8阶段成功，逐JSON核对68项测量样本。原Nextcloud n3超时保留，最终传输样本为SFTP n=3、Nextcloud n=1；双方冷缓存各n=3。下表加密对象计数为加密侧全部物理对象（含所列元数据子集）。

### 内容加密真实性能验收（2026-11-10）

- 执行端：远程主开发机 fedora / Linux x86_64；JDK17.0.20.1；HEAD96ce33de 加本任务保留的未提交改动。
- 样本：32 MiB 单文件；每批16×4 KiB小文件。SFTP明文及加密上传、下载每种各3批，最终3个大文件/48个小文件；Nextcloud写入各1批，最终1个大文件/16个小文件。cold两协议均各3个独立JVM样本。
- 服务：SFTP（OpenSSH10.0p1）与 Nextcloud34.0.5；正式八阶段单Gradle窗口串行，各阶段XML/私有日志独立保存。另保留Nextcloud原n3写入1800.154s超时失败：完成48文件所需成本超出本次30分钟上限，未落盘的计时不计样本；降低为n1是明示测量样本调整，不改变认证/完整性。
- cold每样本使用全新JVM、user.home、Preferences及XDG应用缓存；没有清除服务或OS页缓存。大/小文件使用独立密码位置，首次解锁内部也可重放历史，重建成本应结合首次列举。
- CPU/RSS仅测试JVM，CPU包含采样线程；不含Gradle、容器/整机。RSS及content-transfers暂存50ms采样可能漏瞬时峰；下载结果和源ByteArray不属暂存采样范围。
- RSS为进程绝对常驻集，不是操作独占内存；同一write JVM前次分配可保留。
- state.json含测试随机内容密码，保持0600且不公开；以下summary不含密码。

#### SFTP

阶段耗时（含Gradle）：SFTP-write=1m 49s，测试84.466s；SFTP-cold-0=55s，测试6.989s；SFTP-cold-1=20s，测试5.727s；SFTP-cold-2=22s，测试5.993s

| 操作 | n | 耗时中位ms [最小, 最大] | CPU中位ms | RSS峰MiB | 暂存增加峰MiB |
| --- | ---: | ---: | ---: | ---: | ---: |
| plain.large.upload | 3 | 373.25 [227.02, 626.53] | 810.00 | 353.37 | 0.000 |
| plain.large.download | 3 | 306.02 [248.09, 409.69] | 630.00 | 353.56 | 0.000 |
| encrypted.large.upload | 3 | 2345.61 [1957.31, 4010.22] | 2930.00 | 492.96 | 64.001 |
| encrypted.large.download | 3 | 1631.98 [1061.68, 1713.76] | 1800.00 | 493.04 | 32.001 |
| plain.small.upload | 3 | 62.05 [17.43, 62.14] | 80.00 | 493.59 | 0.000 |
| plain.small.download | 3 | 28.32 [28.04, 67.57] | 50.00 | 493.65 | 0.000 |
| encrypted.small.upload | 3 | 14024.03 [5370.94, 23683.53] | 6230.00 | 522.77 | 0.008 |
| encrypted.small.download | 3 | 6210.32 [3004.50, 10130.83] | 2640.00 | 522.63 | 0.004 |
| cold.large.first-password-unlock | 3 | 1133.06 [1118.24, 1868.05] | 2950.00 | 343.60 | 0.000 |
| cold.large.first-history-list-after-unlock | 3 | 805.41 [798.05, 830.10] | 1860.00 | 366.88 | 0.000 |
| cold.large.verified-download | 3 | 2016.83 [1939.58, 2141.55] | 3250.00 | 396.69 | 32.001 |
| cold.small.first-password-unlock | 3 | 161.48 [144.55, 194.15] | 220.00 | 444.73 | 0.000 |
| cold.small.first-history-list-after-unlock | 3 | 310.12 [297.60, 361.56] | 420.00 | 448.02 | 0.000 |
| cold.small.verified-download | 3 | 619.45 [618.78, 788.59] | 540.00 | 451.25 | 0.004 |

| 位置样本 | 明文对象/字节 | 加密对象/字节 | 元数据对象/字节 |
| --- | ---: | ---: | ---: |
| large | 3 / 100663296 | 8 / 100667853 | 5 / 2157 |
| small | 48 / 196608 | 98 / 231024 | 50 / 25776 |

#### Nextcloud

阶段耗时（含Gradle）：Nextcloud-write=8m 20s，测试468.641s；Nextcloud-cold-0=40s，测试20.966s；Nextcloud-cold-1=33s，测试14.843s；Nextcloud-cold-2=49s，测试35.046s

| 操作 | n | 耗时中位ms [最小, 最大] | CPU中位ms | RSS峰MiB | 暂存增加峰MiB |
| --- | ---: | ---: | ---: | ---: | ---: |
| plain.large.upload | 1 | 459.52 [459.52, 459.52] | 1300.00 | 270.48 | 0.000 |
| plain.large.download | 1 | 702.19 [702.19, 702.19] | 1800.00 | 321.25 | 32.000 |
| encrypted.large.upload | 1 | 9306.67 [9306.67, 9306.67] | 5720.00 | 407.49 | 64.001 |
| encrypted.large.download | 1 | 3314.06 [3314.06, 3314.06] | 2510.00 | 478.75 | 32.001 |
| plain.small.upload | 1 | 16590.88 [16590.88, 16590.88] | 1190.00 | 482.70 | 0.000 |
| plain.small.download | 1 | 3241.61 [3241.61, 3241.61] | 630.00 | 491.83 | 0.004 |
| encrypted.small.upload | 1 | 264323.26 [264323.26, 264323.26] | 23270.00 | 524.30 | 0.008 |
| encrypted.small.download | 1 | 152213.25 [152213.25, 152213.25] | 10850.00 | 533.41 | 0.004 |
| cold.large.first-password-unlock | 3 | 1356.07 [1314.83, 1748.74] | 2290.00 | 207.21 | 0.000 |
| cold.large.first-history-list-after-unlock | 3 | 699.79 [679.37, 1014.33] | 650.00 | 209.68 | 0.000 |
| cold.large.verified-download | 3 | 3157.22 [2275.84, 3186.16] | 3240.00 | 300.54 | 32.001 |
| cold.small.first-password-unlock | 3 | 921.32 [701.07, 1094.56] | 830.00 | 340.10 | 0.000 |
| cold.small.first-history-list-after-unlock | 3 | 3920.71 [3211.24, 5261.10] | 1560.00 | 354.74 | 0.000 |
| cold.small.verified-download | 3 | 8519.20 [5990.36, 9408.84] | 1940.00 | 396.69 | 0.004 |

| 位置样本 | 明文对象/字节 | 加密对象/字节 | 元数据对象/字节 |
| --- | ---: | ---: | ---: |
| large | 1 / 33554432 | 4 / 33556323 | 3 / 1091 |
| small | 16 / 65536 | 34 / 77380 | 18 / 8964 |

#### 实际命令与复现

私有runner设置JDK17、Android SDK、独立Test user.home/XDG/Preferences/tmp；参考tools/storage-test-services/README.md的性能配置与两个Test方法。

```bash
python3 /tmp/folderspan-encryption-acceptance-mlhq9j10/run-performance-phase.py PRIVATE_DIR SFTP write
python3 /tmp/folderspan-encryption-acceptance-mlhq9j10/run-performance-phase.py PRIVATE_DIR SFTP cold 0
python3 /tmp/folderspan-encryption-acceptance-mlhq9j10/run-performance-phase.py PRIVATE_DIR SFTP cold 1
python3 /tmp/folderspan-encryption-acceptance-mlhq9j10/run-performance-phase.py PRIVATE_DIR SFTP cold 2
### Nextcloud同样四阶段；cold2成功后仅删除用例UUID自有远端根。
./gradlew --no-daemon --no-configuration-cache --no-parallel --max-workers=2 \
  -Pkotlin.compiler.execution.strategy=in-process \
  '-Dorg.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g' \
  -I PRIVATE_PERFORMANCE_INIT :core:jvmTest --rerun \
  --tests 'com.folderspan.service.network.NetworkContentEncryptionPerformanceTest.pathProtocol'
### Nextcloud方法为cloudProtocol，环境变量和独立目录见README。
```

私有init在Test.doFirst设置user.home/XDG/Preferences/tmp，覆盖根build.gradle.kts的隔离测试默认目录；--no-configuration-cache防旧环境快照。初次home前置检查失败未执行远端写入，失败记录不计样本。

#### 成本与边界

- 多小文件加密的元数据/历史请求开销显著；保留中位/min/max和全部原始样本，结果不代表公网吞吐。
- 32MiB加密上传采样暂存增加约64MiB（明文与密文暂存并存），解密发布约32MiB；需按文件大小预留空间。更大文件/更多条目未在本轮测量。
- 未为指标减少认证、完整历史校验或临时文件保护。GoogleDrive/Dropbox、iOS、公网跨机性能未测。

## 前轮清理与交付核对（3ad9824b 基线）

- 主开发机的7个 `fsp-encryption-3c9e77f2` 测试容器均为exited，未删除数据卷；本工作树Gradle、Test JVM、Runtime、fixture和Chrome均无残留。SFTP、Nextcloud成功轮次及原超时轮次的自有远端根已按UUID范围清理，私有报告和原始日志保留。清理快照 `performance-resume-1dn8e46t/cleanup-confirmation.json`。
- Mac专用模拟器/App已删除，GradleDaemon为0，原工作树5处修改保留；没有用本机结果冒充Mac/iOS或真机验收。
- 完整JVM与Android验证后生产实现没有新增改动；后续只添加能力保护测试、修复浏览器测试基线与Wasm桥接、调整性能样本数并同步文档。只读核对受管分类/锁定/普通同名保护/原生分享拒绝及跨位置COPY后删源链，未发现可证实的新问题，未扩大为全仓审计。
- 跨仓库文档提交 `82ee488b` 已验证且工作树干净；客户端执行严格OpenSpec校验和diff检查。Google Drive/Dropbox正式授权、iOS Keychain仍未验，保留6.7/6.8/7.2未勾并不归档本变更；Wasm仅实测SFTP子集，真机与公网性能未测。


## 2026-11-10 性能修复与正规 iOS XCTest 验收

### 代码范围与安全边界

本轮基于客户端 `3ad9824b`，继续在同一 Fedora 隔离工作树修改，Pro 保持 `8e813582`；不改变远端格式、密码算法或原有开发阶段交付边界。

- Nextcloud 在一个 provider 生命周期内复用 HTTP transport，每次操作仍读取、验证并使用当前账号凭据；外部注入客户端的所有权不变。
- 每次完整历史验证只下载一次根记录，并复用该次已认证的字节；提交记录与密文对象采用每批最多4个结构化并发读取。所有读取完成后才更新检查点，失败或取消先等待子任务退出，再释放 provider 与操作密钥。
- 上传准备复用同一次观察的已认证父目录，末次新鲜视图仍检查目标路径、父目录和原修订。新 spool 生成只认证新鲜位置描述与根记录；实际上传前的 begin 仍完整验证历史、全部存活密文与已观察检查点，重试分支原有完整核对保留。
- 新增真实凭据更新/transport生命周期、根记录读取次数/并发上限、同长度篡改/检查点、取消收尾及新 spool 预检/实际上传前拒绝篡改和回滚测试。原竞态测试改为在原对象读取时注入并发提交，避免依赖已删除的“根记录第二次GET”；SourceChanged 与最终并发修订断言保持。

### 真实性能复测

同一 Fedora 与隔离 SFTP/Nextcloud 服务，32MiB单文件及16×4KiB一批。主表before/after均取同16文件首批单次样本；SFTP旧n3按批次累积到16/32/48文件，不能用旧n3中位数冒充同规模前后对比。Nextcloud传输before/after均n1。最终每协议8条传输+6条全新JVM/home冷应用缓存测量，共28条；另有4条4文件请求profile。cold并未清除操作系统/服务页缓存，且SFTP旧cold为48文件、最终cold为16文件，不作相同规模提速结论。

| 加密操作 | before 秒 | 最终 秒 | before/最终 | 最终CPU毫秒 | 最终RSS峰MiB | 暂存增加峰MiB |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| SFTP 32MiB上传 | 1.957 | 1.182 | 1.66 | 2120 | 472.68 | 64.001 |
| SFTP 32MiB下载 | 1.062 | 1.085 | 0.98 | 1500 | 478.40 | 32.001 |
| SFTP 16文件上传 | 5.371 | 3.681 | 1.46 | 5710 | 493.76 | 0.008 |
| SFTP 16文件下载 | 3.005 | 2.094 | 1.44 | 2790 | 439.39 | 0.004 |
| Nextcloud 32MiB上传 | 9.307 | 3.550 | 2.62 | 2920 | 425.03 | 64.001 |
| Nextcloud 32MiB下载 | 3.314 | 1.727 | 1.92 | 1580 | 509.49 | 32.001 |
| Nextcloud 16文件上传 | 264.323 | 93.983 | 2.81 | 17820 | 559.68 | 0.008 |
| Nextcloud 16文件下载 | 152.213 | 40.832 | 3.73 | 8780 | 564.95 | 0.004 |

CPU/RSS仅测试JVM，50ms采样的RSS为绝对驻留量，包含采样线程、不含Gradle与容器。暂存仅采样content-transfers，瞬时峰可能遗漏。原始before、首轮after和最终样本全部保留；n1及本机服务不能推导公网吞吐或稳定统计显著性，SFTP大文件下载没有改善。

同4×4KiB计数：Nextcloud加密上传552→424请求、20.155→13.681秒；下载240→224请求、8.822→4.729秒。最终16文件仍有上传3232/下载2432请求；完整历史和存活对象校验仍随条目增长，未宣称消除累计O(N²)开销。32MiB下载仍3次对象GET（约96MiB响应），上传2次（约64MiB）；32MiB加密上传仍需约64MiB暂存。远端格式及元数据数量不变：large共4对象/33,556,323字节，small共34对象/77,380字节。

完整计时、CPU/RSS/暂存、冷缓存和远端对象表见私有 `performance-final-noagrhjm/report.md`、`performance-comparison.{md,json}` 与 `request-profile-summary.json`。源码身份见 `source-identities-final.json`，4生产文件与最终关键回归逐SHA256一致。基线与中间after均保留，未挑选中间更快样本替换最终结果。复现使用原 `run-performance-phase.py` 和 `tools/storage-test-services/README.md`；新增opt-in `nextcloudRequestProfile` 提供4文件请求统计，Apache私有日志仅含方法、无query路径、状态、响应长度与耗时，无认证头/密码。

### 安全回归与真实协议

- 关键JVM回归55项全通过，0失败/错误/跳过；6类包括Nextcloud transport2、身份6、逻辑访问17、密码Host9、密码传输12、Commit9。完整命令、4生产SHA256、逐case及立即快照XML在 `preflight-regression-ouy0ksjz`。
- 当前最终源码的真实JVM协议13组合全部通过，0失败/错误/跳过；FTP/FTPS主动被动4、SFTP密码/私钥2、SMB1、NFSv3/v4 2、WebDAV/S3/Nextcloud/Seafile各1。13个UUID自有远端根全部清理，无保留/清理失败，运行前后4生产SHA相同。证据 `jvm-protocol-after-zz9mn6l5`，实际命令 `python3 /tmp/folderspan-encryption-acceptance-mlhq9j10/run-protocol-after.py`，Gradle1m52s。Google Drive/Dropbox仍按用户指示保留未验证。

### iOS 阻塞原因与最终结果

Mac.lan / macOS27.2 arm64、Xcode27.2(27B52)、iOS27.2(24B8117) iPhone18Pro模拟器，使用隔离Xcode App与Unit Testing Bundle加载原Kotlin测试framework。最终44项Kotlin与1项真实SecItemAdd/CopyMatching/Delete探针，共45项通过、0失败/0跳过；包含新增4项预检安全测试、原4项Keychain失败测试、固定Unicode密码向量、关闭/重启锁定、真实文件加解密、并发/取消/篡改和Nextcloud transport复用。4最终生产文件与7测试源码逐SHA一致，未修改原Mac工作树。

旧 `-34018` 是测试宿主缺少Keychain所需entitlement。正规Xcode模拟器宿主通过simulated xcent与链接时 `__TEXT __entitlements` 提供application-identifier，真实SecItem现返回0；不需要登录钥匙串解锁、私钥导出或ACL修改。所用为Sign to Run Locally，不能据此声称真机签名已验。[Apple错误定义](https://developer.apple.com/documentation/security/errsecmissingentitlement)、[Xcode测试宿主说明](https://developer.apple.com/documentation/xcode/adding-tests-to-your-xcode-project)。

最终可复现脚本 `run-ios-hosted-tests.sh` 已完整实跑：`:core:linkHostedTestsDebugFrameworkIosSimulatorArm64` 编译成功，`xcodebuild ... -scheme KeychainHarness -parallel-testing-enabled NO test` 成功55.592秒。Fedora私有 `evidence/resume-ios-xctest-final` 保留README、实际脚本、final-summary.json、原始xcresult、JUnit和身份/清理证明。141文件逐SHA校验，归档SHA256 `b4497a68fc5356170124dda543ba942c6b409ddefb907a5ca1ee4107fb35e856`。专用模拟器已删除，Mac原5处修改逐字保留，Gradle/xcodebuild无残留；真机及iOS真实远程协议未验。

文档站最终提交 `8a49e2ea09359318ec0dbfcf5c6c816c3675148c`，更新双语45项XCTest状态与索引；typecheck、双语build、i18n（376教程/632文案）、35,338个链接锚点及diff检查均通过，工作树干净；证据 `evidence/resume-docs-ios-final`。


### 最终 Android 与清理复验

- 最终4生产文件冻结后，Fedora API35/x86_64专用只读AVD再次运行 `/tmp/folderspan-encryption-acceptance-mlhq9j10/run-android-performance-final.sh`：JDK17、单worker/in-process、driver6GiB、`:core:testAndroidHostTest`两类与精确 `StorageContentPasswordAndroidTest` 的 `:core:connectedAndroidDeviceTest`；3m46s成功，Host9/Device2均0失败/0跳过。证据 `evidence/performance-final-android`，退出trap停止本次模拟器。结合最终iOS45项，完成7.2；不扩大为移动端全协议/真机验收。
- 真实协议结束后，Apache仅移除本轮2条profile配置，configtest Syntax OK并graceful成功；准确7个本任务容器全exited，数据卷保留，日志0600。before/中间after/最终测量进程均0，不触碰其他工作树构建。快照 `performance-final-noagrhjm/cleanup-result.json`。

- 最终完整JVM回归5m12s成功：Core2399项/0失败/0错误/48跳过，Shared548项/0失败/0错误/0跳过；48跳过为未启用的opt-in真实服务/性能入口，另行13真实协议已在上文实跑。命令 `python3 /tmp/folderspan-encryption-acceptance-mlhq9j10/run-full-jvm-performance-final.py`，内部JDK17、独立Xvfb、`--no-daemon --no-configuration-cache --continue :core:jvmTest --rerun :app:shared:jvmTest --rerun`，XML立即快照 `evidence/performance-final-full-jvm`；本次Xvfb退出。

- 最终受影响Core JS/Wasm编译 `./gradlew --no-daemon --no-parallel --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process :core:compileKotlinJs :core:compileKotlinWasmJs` 成功1m42s；当前修改后的浏览器真实工作流未再重跑，前轮JS13协议/Wasm SFTP证据按历史提交范围保留。最终4生产SHA仍与55项/13协议/iOS45/性能测量一致，Gradle/Test/Xvfb/本次Android模拟器无残留，7容器全exited，核对 `final-delivery-cleanup.json`。Google Drive/Dropbox保持6.7/6.8未勾，OpenSpec40/42，不归档。


## 2026-11-10 小文件性能继续修复（最终批量版本）

以下结果基于客户端提交 0b0ef63b 加本轮改动；本节取代上节对当前热路径及最终性能的描述，旧阶段与失败证据保留。Pro 仍为 8e813582；不改变远端格式，不新增迁移、升级、备份或旧格式兼容。

### 实现及认证边界

- 将元数据视图与全位置内容健康检查分开。每个正常文件操作仍重新列举全部材料、认证 location/root 与当前全部 commit、重放历史并检查已观察检查点；所有存活对象仍检查存在、长度、类型。目录列举无需反复下载无关文件的全部密文。显式完整 history 仍读取并校验全部存活对象。
- 上传新对象在提交前、提交后验证同一目标的长度与摘要；已有提交的完成重试仍重新核对目标对象。覆盖、重命名、删除验证选中条目或子树，下载以实际暂存的同一份字节完成长度、摘要和 AEAD 认证后才发布。损坏头部不会降级成普通文件。
- 复用同一次已认证视图携带的 scan，避免紧邻的重复列举；writeImmutable 前后新鲜列举及读回、末次修订/父目录/路径核对、检查点前后两次加锁检查均保留。
- Nextcloud 仅供加密材料认证的读取保留容器/祖先身份检查，跳过每个内部文件的原生 ID 自查；当前字节的认证位置、记录、对象摘要承担加密材料身份验证。普通文件下载继续使用原有文件 ID 检查。没有依赖 GET 不提供的 OC-FileId 或把 ETag 当作身份。
- Nextcloud 正式 DAV 目录 GET 使用 Accept: application/x-tar 与 files JSON 查询，一次最多读取 32 个 UUID 元数据材料，首批合并 location/root。每条最多 65584 字节，响应按 USTAR 头、块填充与两个终块严格限长，最坏 2130944 字节；只接受预期集合内的普通元数据文件，不解压、不落盘。校验 USTAR/checksum/精确路径/长度/零填充/结束块，未知、重复、缺失、链接、PAX、截断与超限均失败。每份字节仍独立认证，不缓存历史响应。
- 不支持批量读取的 provider 默认逐份有界读取；Nextcloud 只有明确不支持的状态或显式非 TAR 响应才回退。认证错误、服务器错误、畸形 TAR、超限和取消不吞掉；批次失败不推进已观察检查点。

### 同参数性能与实际限制

同一 Fedora 主开发机及任务隔离服务，32MiB 单文件和 16×4KiB 一批。下表 before 为本轮起点 0b0ef63b 的同参数首批 n1；每协议最终 8 条传输与 6 条新 JVM/home 应用冷缓存操作，共 28 条，另有 4 条 4 文件 profile。未清 OS/服务缓存，n1 不代表公网吞吐或统计显著性。

| 加密操作 | before 秒 | 最终秒 | 最终 CPU 毫秒 | RSS 峰 MiB | 暂存增加峰 MiB |
| --- | ---: | ---: | ---: | ---: | ---: |
| SFTP 32MiB 上传 | 1.182 | 1.232 | 2300 | 464.08 | 63.000 |
| SFTP 32MiB 下载 | 1.085 | 0.673 | 810 | 467.77 | 32.001 |
| SFTP 16 文件上传 | 3.681 | 2.211 | 4110 | 476.47 | 0.008 |
| SFTP 16 文件下载 | 2.094 | 0.941 | 1550 | 440.66 | 0.004 |
| Nextcloud 32MiB 上传 | 3.550 | 2.975 | 2420 | 423.18 | 64.001 |
| Nextcloud 32MiB 下载 | 1.727 | 1.319 | 1330 | 496.04 | 32.001 |
| Nextcloud 16 文件上传 | 93.983 | 38.610 | 7570 | 520.61 | 0.008 |
| Nextcloud 16 文件下载 | 40.832 | 14.368 | 2300 | 525.17 | 0.004 |

SFTP 大文件上传本样本没有改善。RSS/CPU 只含测试 JVM，50ms 采样可能漏瞬时峰；SFTP 上传捕获 63MiB 不代表设计空间需求降低，32MiB 上传仍按约 64MiB 暂存预算。远端格式/数量不变：32MiB 加密材料总 33556323 字节/4 对象，16 小文件 77380 字节/34 对象。

Nextcloud 16 文件请求上传 3232→944、下载 2432→320；对象 GET 为上传 32、下载 16，即 2n/n。4→16 文件全请求 236→944/80→320，archive GET 16→64/8→32。该范围全部历史少于每批 32 条，不能据此宣称任意规模为线性；超过上限增加批次。全响应字节上传 413182→3199006、下载 216780→2094576，全部当前历史仍重读/HMAC，逐文件操作的历史字节、重放和目录 XML 成本仍存在二次增长风险。普通明文 16 文件最终 2.875/1.820 秒，加密仍明显更慢，不把此次改进描述为完全消除小文件开销。未实测 32/64 文件规模性能。

中间元数据分层 86.364/51.843 秒、逐文件内部认证 47.173/20.418 秒及最终批量 38.610/14.368 秒均保留；不丢弃变慢样本。最终 cold 小文件 Nextcloud 首次解锁 566.59ms、历史列举 439.92ms、认证下载 927.79ms；SFTP 对应 161.52/35.16/144.65ms。完整 28 行、全部中间样本与请求增长见私有 performance-batch-final-12iwhh5k/report.md、final-versus-0b0ef63b.{md,json}、request-growth.json；最终 45 个 network 生产文件测量前后逐 SHA 一致。

### 最终安全回归和实际故障

- 关键 JVM 78 项全通过，0 失败/错误/跳过，含批次 32 边界、当前字节同长度篡改、缺失/多余/截断/取消不推进检查点、严格 TAR 5 项与 HTTP 6 项。证据 metadata-batch-regression-_erbk5hp。真实 3 成员 TAR 与逐份新鲜 GET 的 SHA 一致，独立解析器重放成功，坏头/截断拒绝，real-tar-helper-check-7rcg4zvl。
- 真实 JVM 13 协议组合全通过；跨位置 Nextcloud/SFTP 两项和真实 ENOSPC 一项均通过。Nextcloud 故障恢复需要对本次 UUID 根 scoped OCC scan 刷新权限缓存；SFTP 测试 fixture 以真实 chroot 为物理基准。早先 fixture 清理/路径失败保留，不称一次全绿。最终有效 16 项/0 失败/0 跳过，6 个变更生产文件三次快照与当前完全相同，汇总 real-regression-batch-final.json。
- 完整 JVM 4m19s 成功：Core 2422/0 失败/0 错误/48 opt-in 跳过，Shared 548/0/0/0。实际命令 python3 /tmp/folderspan-encryption-acceptance-mlhq9j10/run-full-jvm-small-file-batch.py；内部 JDK17、独立 Xvfb、--no-daemon --no-configuration-cache --continue :core:jvmTest --rerun :app:shared:jvmTest --rerun。XML 立即快照 evidence/small-file-batch-full-jvm，Xvfb 已退出。
- 最终 7 个本任务服务容器准确停止，卷和 Mounts 保持，Apache vhost 逐字恢复启用 profile 前备份且 configtest 成功；性能及故障自有 UUID 根和进程已清理。cleanup-result.json 不覆盖之后的 Android/完整 JVM 进程，最终总核对另记。
- Google Drive/Dropbox 依用户指示保持未验证，6.7/6.8 不勾，OpenSpec 40/42，不归档。iOS 按用户已有模拟器范围执行，不将缺少真机列为待完成条件。

- 最终 Android 3m51s 成功：主开发机 API35/x86_64 专用只读 AVD，Host9、Device2 均 0 失败/错误/跳过，命令 bash /tmp/folderspan-encryption-acceptance-mlhq9j10/run-android-small-file-batch.sh；内部 --no-daemon、单 worker、in-process、精确设备类过滤。证据 evidence/small-file-batch-android，退出 trap 已停止本次模拟器。
- 最终 Core JS/Wasm 编译 1m45s 成功：--no-daemon --no-configuration-cache --no-parallel --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process :core:compileKotlinJs :core:compileKotlinWasmJs。现存两处浏览器编译警告保留，未将编译结果描述为本轮真实浏览器全协议重跑。


## 2026-11-11 Google Drive／Dropbox 最终测试环境验收

### 范围与通过条件

本轮真实服务使用指定测试账号，通过本机 hosts 与已有 SSH 通道把 api.folderspan.com 指向 Ubuntu HTTPS 测试后端；OAuth、桌面 JVM 和 Web→Runtime 均使用该环境。公网 EdgeOne 不在验收范围。Google 应用仍处测试模式，指定测试账号通过不等于面向所有账号开放或 Google 正式审核通过。

6.7/6.8 按第六组公共条件分别完成：首次设置、两本机连接引用/独立会话同密码解锁、受管上传下载内容比对、普通文件共存、重命名、删除、错误密码不改远端、进度中断后的完整修订核对、锁定拒写及 UUID 根清理。Google 另保留根目录/分页/同名稳定 ID 自动化回归；Dropbox 另保留通用提交路径和旧格式/未知保留材料不静默重建回归。

### 传输修复及历史失败

StorageHttpApi 增加 owned clientFactory，只有 Google Drive/Dropbox 使用 createCloudStorageHttpClient。JVM actual 使用 Ktor Java engine 的系统 CA/JDK TLS 连接池、显式 NO_PROXY、连接超时 30 秒和请求超时 300 秒；未关闭证书/主机名校验，没有新增依赖。Android、iOS、browser actual 委托既有 no-proxy client，其他协议保留原工厂。外部 overrideClient 仍由调用方所有，响应取消、令牌读取和写请求不重试。

首轮失败保留作诊断：Google JVM 约 634 秒 TLS EOF；Dropbox JVM 约 515 秒在取消前无进度；旧 Web Google 约 900 秒在中断阶段超时，Dropbox 约 405 秒在重命名阶段 StorageContentException/Runtime EOF。它们阶段不同，不能统称为 TLS，也不能把延长超时视作修复。

HTTP/1.1 仅 Dropbox 的实验仍失败（约 88.815 秒，content.dropboxapi.com 只读下载 POST 的 SSLHandshakeException），其第九个实验根 /encryption-f5702306-0d0d-4c61-931e-7318edafed40 保留并明确不属于生产验收。此前八个失败根已由原清理 helper 逐 UUID 删除并 stat 确认不存在；清理结果 cleanup-result.json 为 8/8、失败 0、进程已退出。

### 最终真实结果

| 协议 | Linux JVM | Web→Runtime | 结果 |
| --- | --- | --- | --- |
| Google Drive | 609.699 秒，1/0/0/0 | 648625 ms，1/0/0/0 | 通过；测试根自动递归清理 |
| Dropbox | 501.538 秒，1/0/0/0；JDK Java HTTP/2 + 只读 Dropbox 重试 | 445694 ms，1/0/0/0；默认 HTTP/2 + Runtime readRetry | 通过；测试根自动递归清理 |

JVM 结果：/tmp/folderspan-cloud-jvm-local-20261111/acceptance-java-engine-result.json、acceptance-dropbox-read-retry-result.json 及对应 XML。Web 结果：/tmp/folderspan-cloud-web-20261111/java-http2-browser-evidence 与 final-dropbox-web-evidence；两项只有在公共流程完成并递归删除本次 UUID 根后才记录 passed。Web 运行共使用独立 Runtime，非跳过结果。

JVM 本地连接回归最终 5 项 CloudStorageHttpClientJvmTest 全部通过，覆盖 owned client 生命周期、连接复用、外部 client 所有权、HTTP 503 内容首响应重试、首 chunk 后不重放和写入只执行一次。早期 3 项/11 项 XML 仍保留作中间快照，最终结果以最终 5 项回归证据为准。

### 平台编译与未验证项

最终云工厂源码快照的 Android :core:compileAndroidMain 以 121.306 秒成功，iOS arm64 模拟器 :core:compileKotlinIosSimulatorArm64 以 33.401 秒成功；证据 /tmp/folderspan-cloud-platform-20261111/final-android-result.json、final-ios-result.json。两项均未重复原 85 项 iOS XCTest；iOS 真机、iOS 真实网络服务和 Android 设备功能验收不因本轮编译增加范围。

前轮 iOS 85/0/0 归档位于当前本地主机 /tmp/folderspan-encryption-acceptance-mlhq9j10/ios-batch-final-evidence.tar.gz，SHA256 6e94f93f267a9f6ce3444104a168876722a49bf5f3f75cb4e4c1568bd61cb81d；218 个文件摘要已复核一致。此前将其称为已回传 Fedora 是主机标注错误，不能据此声称远端存在该归档。

所有本轮 JVM、Runtime、fixture、SSH 转发和清理进程均已退出。代码、OpenSpec 与文档站分别提交；6.7/6.8 勾选后本变更达到 42/42，但不归档 Google 应用正式审核、公网 EdgeOne、iOS 真机或 iOS 真实网络服务范围。
