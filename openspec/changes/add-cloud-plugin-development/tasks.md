# Tasks

本清单只跟踪宿主实施，承接关系见 [design.md](design.md)。本次已开始宿主实现；复选框只记录实现及相应验证均完成的项，真实设备与环境验收仍独立保留。后端部署、商业配置和 Studio 页面由各自项目负责；既有 DevTools 全平台延期项不在此重复勾选。

## 1. 契约与连接入口

- [x] 1.1 记录工作树及 plugin 子模块基线，核对用户指定后端目录 developer.api、Swagger 和设备 HTTP 样例，形成协议字段/默认值/已有模块映射记录；验证不把设备 Ed25519 与包 P-256 身份混用。
- [x] 1.2 接入可配置可信 HTTPS origin、精确路径和 fragment 解析；用表驱动测试覆盖相似域名、用户信息、查询串、编码路径、重定向和非法票据，缺配置时不影响 CLI。
- [x] 1.3 在开发页及可用平台 URL 入口加入预览和显式确认，保留粘贴；交互测试证明打开链接不消费票据、不执行代码，兑换清单变化会重新检查权限。
- [ ] 1.4 补齐入口中英文、键盘焦点与错误恢复，更新 docs/product/plugin-development.md 和 Markdown 索引；验证两种语言下的预览、取消和失败流程。

## 2. 设备证明与租约

- [x] 2.1 以现有平台密码能力实现独立内存 Ed25519 身份及精确签名文本；使用与后端共享的测试向量验证 LF、无尾换行、标准 Base64、时间戳和 nonce，检测不可用平台并说明原因。
- [x] 2.2 对接 preview/redeem 与 renew/build/websocket/disconnect，测试单次票据竞争、已使用/过期票据和操作范围拒绝，确认失败不降级匿名或作者身份请求。
- [x] 2.3 实现保守租约计时和有界续租，覆盖断网、系统时间改变、休眠恢复、进程重启及过期不可续租；验证到期后确实停止执行而非只改变标签。
- [x] 2.4 实现本地撤销、远端 stop 和 epoch 失效清理，测试离线立即本地停止、迟到续租/下载不能复活及其他插件不受影响；在产品文档记录离线撤销和重配对边界。

## 3. WSS 与构建运行

- [ ] 3.1 接入单次短票据和限时首帧 WSS 认证，测试凭据不在 URL 查询、日志和持久缓存中，真实 Origin 不匹配时明确失败。
- [x] 3.2 实现消息作用域检查、请求关联、有界帧和队列、断线重连且不重放命令；用跨设备、旧 epoch、旧版本及慢消费者测试证明隔离和资源上限。
- [x] 3.3 接收当前完整构建 ZIP，验证 SHA256、清单 ID、路径和限额后交给既有装载流程；覆盖篡改、乱序、切换会话和资源异常，旧成功实例保持。
- [x] 3.4 复用状态恢复、热重载、热重启及权限差异确认；测试新增权限拒绝、启动失败回退、删除页面及同 id 正式插件数据隔离。
- [x] 3.5 更新产品文档的云端接入、故障恢复和构建状态说明，并同步索引；按文档完成本地契约环境演练，确认 CLI 原流程继续可用。

## 4. 调试反馈和能力适配

- [x] 4.1 上报实际运行 buildRevision 的日志、错误和状态，按 requestId 返回命令结果；测试迟到旧日志不被改写为新版本、超时不假报成功。
- [x] 4.2 复用既有 DevTools 可用能力并与中继允许集合取交集，覆盖 reload/restart 和各检查能力；测试 unsupported、正式实例拒绝及云端断点禁用，不重复实现检查器。
- [ ] 4.3 完成连接/运行/权限/错误状态的中英文和键盘回归，记录各平台声明能力；文档注明本地 DevTools 与首版云端能力差异。

## 5. 联合验证与交付证据

- [x] 5.1 运行改动所需的插件、共享 UI 和平台编译/测试，Gradle 一律带 --no-daemon；记录命令和结果并确认本次启动的应用、构建及子进程全部退出。
- [ ] 5.2 在真实已配置网关、OSS 和 HTTPS/WSS 环境下，与 Studio 从不同网络验证 URL 配对、保存热重载、旧日志定位、权限拒绝、断网及离线撤销；保存可复查证据。
- [ ] 5.3 分别记录 Android、Desktop Linux/macOS/Windows x64、iOS、Web JS/Wasm 的实际设备、URL 入口、origin 条件和能力；无设备或环境受限的平台保持未验收，不沿用本地 CLI 的通过结果。
- [ ] 5.4 与商城和后端验证开发实例隔离、审核前不可安装及批准后正式安装的衔接，参与完整工程到结算流程并记录宿主负责环节；普通作者不能获得运营权限。
- [x] 5.5 核对本提案、Studio 和后端原任务映射及文档索引，执行 openspec validate add-cloud-plugin-development --strict；全部验收记录写明真实通过和未完成项，不以提案文件存在替代实现证据。

## Workflow follow-up

- 实现及对应真实验收完成后，再按项目流程同步主规格并归档；当前仍有平台和联合验收待办，不归档。

## 2026-10-14 本地实施与验证记录

- 已实现：可信 origin 配置、精确 `/connect#原始票据` 与应用包装链接、预览确认和清单变化复核；独立内存 JCA/Web Crypto Ed25519；设备 preview/redeem/renew/build/websocket/disconnect；有界租约及失效清理；有界 WSS 认证/消息/命令队列；完整 ZIP 校验与既有原子热重载；真实构建日志、关联响应和六类既有调试能力。中英文和键盘动作已接入原开发页，不新建第二套页面或检查器。
- 配置：`-PpluginDevelopmentOrigin=https://实际可信开发域名`，默认空值，缺配置仍可使用本地 CLI。网页使用 `folderspan://plugin-development?url=<原HTTPS链接的URL编码>`；票据必须留在内层 HTTPS fragment。
- `./gradlew --no-daemon --no-configuration-cache :plugin:jvmTest --tests '*PluginCloud*' :plugin:compileKotlinJs :plugin:compileKotlinWasmJs :app:shared:compileKotlinJvm`：通过；9 个云协议/签名/生命周期测试，包含真实 QuickJS 实例在离线租约到期后的停止，以及不持久化云配对凭据。
- `./gradlew --no-daemon --no-configuration-cache :plugin:jvmTest --tests '*PluginCloud*' --tests '*PluginDevelopmentConnectionTest*' --tests '*PluginDevelopmentIsolationTest*' :app:shared:compileKotlinJvm`：通过；当轮 7 个云测试与 3 个既有 CLI/正式开发隔离回归。
- `./gradlew --no-daemon --no-configuration-cache :plugin:jvmTest --tests '*PluginWidgetDevelopmentTest*' --tests '*PluginDevelopmentInspectorTest*'`：通过；9 个既有原子热重载/启动失败回退/删除页面/状态恢复和检查器权限、跨目标、限额测试。
- `node --test plugin/tooling/test/cloud-device-identity.test.mjs`：通过；Web Crypto 内存身份、16 身份上限、关闭后不可签名、LF 证明，以及后端 `platform.DeviceSigningText` / `VerifyDeviceProof` 生成的固定向量交叉验证。`node --check`、两仓 `git diff --check` 与 `openspec validate add-cloud-plugin-development --strict` 通过。
- 所有本轮 Gradle 命令均为 `--no-daemon`，已在每轮结束确认本次 wrapper、daemon 及子进程退出。首次配置缓存因既有 Exec/脚本对象不可序列化而失败，使用 `--no-configuration-cache` 后通过；另一次命令被 SIGTERM 中止，已确认退出后重跑。没有清理其他构建进程。
- 剩余未勾选 1.4、3.1、4.3 与 5.2～5.4：两语言键盘 UI 实测、真实浏览器 Origin 拒绝、已配置网关/OSS/HTTPS/WSS 及跨网络设备联合验收。Android 源码编译已补齐；Android 设备、Linux 桌面完整 UI、macOS/Windows、iOS 和浏览器实机仍未验收。
- iOS 当前没有 Ed25519 provider，明确返回不可用并保留 CLI；Android 需要系统 JCA Ed25519，缺算法不降级到作者身份；Web 需要安全上下文与 Web Crypto Ed25519，浏览器真实 Origin 仍须服务端允许。未声称这些平台实机通过。
- 没有实际已配置的可信开发 origin/网关/OSS/WSS、账号和设备网络组合，因此 5.2～5.4 联合验收保持待办；本次未执行支付、审核、发布、收益或正式安装。

## 2026-10-14 可控传输与生命周期补充验证

- 最终 33 项 JVM 测试全部通过：21 项云协议/设备身份/票据/中继/生命周期测试，加 12 项既有 CLI、正式开发隔离、热重载与检查器回归。新增中继测试使用真实 QuickJS 和开发环境，HTTP/WSS 使用可控对端；不是实际网关或设备网络验收。
- 覆盖单次票据竞争、重用/过期票据、设备操作 403 拒绝且不改用作者/匿名身份；系统时间前后调整、休眠时单调钟暂停、会话绝对到期、请求耗时扣除与过期不可复活；离线租约真实停止运行、进程重启不恢复云身份、本地撤销与远端 stop 在迟到续租/下载期间立即关闭、迟到权限确认及旧界面事件不可重新启动。
- 覆盖 WSS 首帧与无票据 URL、每次重连新票据、跨设备/旧 epoch/旧版本拒绝、64 KiB 帧上限、32 命令队列上限、慢消费者发送截止和断线不重放；六类检查能力、禁止断点/私有文件扩权/正式目标、requestId 原样关联、命令超时失败和新构建后迟到旧日志仍携带旧 revision。
- 补测修复：到期租约失效锁存；撤销先关闭实例再等待网络；会话身份变化立即关闭；已关闭环境不执行迟到确认、回退或界面事件；发送超时升级为断线重连；可选检查字段读取与无 action 的配对 4xx 错误分类。
- 最终命令：`./gradlew --no-daemon --no-configuration-cache :plugin:jvmTest --tests '*PluginCloud*' --tests '*PluginDevelopmentConnectionTest*' --tests '*PluginDevelopmentIsolationTest*' --tests '*PluginWidgetDevelopmentTest*' --tests '*PluginDevelopmentInspectorTest*' :plugin:compileAndroidMain :app:shared:compileAndroidMain`，退出 0、33 测试失败 0；Android plugin 与 shared 编译通过，日志 `/tmp/folderspan-cloud-extra-android-final.log`。
- 最终生产源码的 `:plugin:compileKotlinJs :plugin:compileKotlinWasmJs :app:shared:compileKotlinJvm` 均完成编译；该轮测试记录器和 JUnit 返回类型问题已在上述最终 33 测试中修正并通过。测试报告位于 `plugin/build/test-results/jvmTest`。Web Crypto Node 测试再次通过。
- 本轮各次 Gradle 结束后均确认对应 wrapper/daemon 退出，最后按本轮 PID 范围和工作树检查无残留 Java 进程；未停止其他构建。当前本清单 15/21 完成，实际平台与部署验收不据模拟测试勾选。
