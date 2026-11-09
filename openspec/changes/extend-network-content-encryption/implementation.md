# 网络内容加密扩展实施记录

## 执行环境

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

除已勾选任务外，其余任务尚未完成；尤其十种协议真实服务、浏览器、移动端及性能尚未验收。

## 基础实现与自动化验证（任务 1.2、1.3、2.1）

- NetworkDriveExtras 以 ProtoNumber(8) 追加可选 StorageContentLocationReference，字段仅为 formatVersion、enabled、root（现有 StoragePath）和 vaultId。NetworkState 和 Pro 快照均直接保留原有加密 extras 字节，不增加第二套存储。
- 密码位置使用独立 FSPANVLT v1（124 字节）：版本、UUID、600,000 次 PBKDF2 参数、32 字节盐、12 字节 nonce 和 AES-GCM 包装的随机 32 字节位置主密钥。域分离的 AAD 绑定完整头部；严格长度和派生参数检查先于密码计算。创建采用 12–1024 字符策略，读取不复用创建时的最小长度策略。
- 固定密码向量使用 Node 内置 crypto 独立生成，覆盖空格、中文、重音字符和代理对；现有 iOS 密码原语将最小长度策略留给具体格式调用方，仍保留固定盐长度/派生次数约束。iOS 实机尚未验证。
- 独立 FSPANCMT v1 提交使用位置密钥派生的独立 HMAC 认证用途密钥，绑定位置、操作、条目、父目录、父修订、逻辑名称、对象 ID、长度和摘要。现有 FSPANENC 分块格式的 scope 绑定 vaultId/entryId/objectId，替换任一身份或损坏整个头部均不能发布明文。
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
