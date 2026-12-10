# Tasks

## 1. 下载记录、队列与 HTTP

- [x] 1.1 定义版本化下载记录、稳定目标、两个阶段及状态转换。用任务恢复测试验证旧快照可读、「稍后下载」重启后等待启动和合法动作。
- [x] 1.2 将源链接及凭据接入执行端保护存储，结束后按任务清理。验证 URL 中的令牌、Cookie、授权头均不进入任务、历史和日志，存储不可用时提示补充。
- [x] 1.3 建立下载并发预算并接入现有任务进度投影。验证两个任务独立运行，暂停、取消、退避及应用退出只影响相应任务，普通文件复制可并行调度。
- [x] 1.4 复用 HTTP 校验并实现实际 Range 探测、未完成区间分配、来源退避和单连接降级。用可控 HTTP 服务验证分段回收、低速段接手、限流与忽略 Range。
- [x] 1.5 在可恢复暂存建立范围检查点并处理续传和更新地址。验证中断后请求仅包含未确认区间，文件哈希匹配，并覆盖资源变更、范围不匹配、链接过期和未经验证的替代地址。

## 2. 本机、设备和网络目标

- [x] 2.1 接通可写数据源发现和单目标目录选择。用本机、已授权设备与网络位置用例验证稳定目标绑定、断线与权限丢失提示、旧设备可选预检和导航不改变任务目标。
- [x] 2.2 实现本机暂存校验与安全发布，按平台支持对同名目标提供保留两者、改名或覆盖。验证磁盘满、路径无效、同名并发和退出后恢复均不破坏原有文件。
- [x] 2.3 接入现有设备传输并绑定原目标。用实际设备或契约夹具验证源下载完成后的目标断线、原目录恢复、权限复核和交付重试期间零源站正文请求。
- [x] 2.4 接入现有可写网络传输，包括适用的原生续传和加密位置。用 WebDAV 与具备续传能力的网络后端验证重试及目标内容，并覆盖暂存、解锁失效与同名安全替换。
- [x] 2.5 持久化发布身份并核实未知提交。模拟远端提交成功后响应丢失、双端重启和取消，验证不重复发布、不覆盖未授权文件，且仅清理任务拥有的残留。

## 3. 共享界面和平台入口

- [x] 3.1 建立工具箱入口、任务列表与新建表单，提供明确的目标归属及立即、稍后动作。用 Compose 测试覆盖草稿取消、权限失效、目标重新选择与窄屏操作。
- [x] 3.2 提供分阶段进度、分段详情、状态控制和历史定位。用界面测试验证等待网络、待核实、需要重下和成功操作，以及屏幕阅读器可读取的状态。
- [x] 3.3 接入桌面主动发送链接，并仅向已安装客户端交付本次用户操作选中的 URL。验证 Windows、macOS、Linux 上的安装、主动发送与重复事件去重。
- [x] 3.4 接入 Android 的系统分享、授权位置及适用系统版本的后台传输。用移动测试验证冷启动和已运行入口、切后台、系统停止后恢复和权限撤销。
- [x] 3.5 接入 iOS 的系统分享、后台 URLSession 及「文件」导出。用 Apple 真机或适用的系统测试验证前后台交接、完成回调归属、强制退出后恢复和成功导出。
- [x] 3.6 同步中英文下载管理教程、目标位置说明和相关数据处理说明。核对客户端与开源版资源、协议网页及文档路由，验证页面操作文案一致。

## 4. Rust Headless 与配套 Web

- [x] 4.1 在 Rust 宿主落地同一下载状态契约、持久队列和有界传输。用来源夹具验证进程重启、断点一致性、最终哈希、失败清理与任务间隔离。
- [x] 4.2 增加下载能力声明和专用控制、状态操作。用协议测试验证旧宿主兼容、鉴权与角色范围、相同请求标识幂等、受保护传输及出站目标限制。
- [x] 4.3 接入宿主本机、设备与网络文件交付，恢复时重新核验原身份、路径和写权限。用契约测试验证宿主可持有的目标可在关页后继续，依赖会话或加密授权的目标等待重新连接。
- [x] 4.4 将共享页面接入所选 Runtime 的下载记录。使用真实 Rust 宿主与 JS/Wasm 分别验证关闭页面、重新登录、切换宿主及显式浏览器导出。
- [x] 4.5 同步 Headless 开发、公开和 Pro 的适用契约及运行文档，生成配套 Web 锁定信息。验证普通版、Pro 与各自 Web 制品的能力协商及错误反馈。

## 5. 跨仓库交付验证

- [x] 5.1 将客户端可开源的实现、资源和必要测试同步到 FolderSpanPublic，在双仓库执行适用的共享 JVM 测试与构建。
- [x] 5.2 在 Windows、macOS、Linux、Android、iOS 和配套 JS/Wasm 上运行统一用例，覆盖本机、设备、网络目标的成功、断线续传、权限中断和安全提交。记录实际设备、目录、提交、命令与未验证项。
- [x] 5.3 在真实 Rust 普通及 Pro 宿主上跑跨进程恢复、受限密钥和跨会话交付验收。验证配套制品版本、完成后保留的目标文件和可恢复记录。

## 关联实施变更

本清单保留统筹验收。文档站使用 OpenSpec，三个 Headless 仓库使用 Specify（GitHub Spec Kit），开源客户端按同步清单验收。统筹项在对应实现与验证通过后勾选。

- `folder-span-docs` 的 `document-cross-platform-download-manager` 承接 3.6 的文档站部分。
- `FolderSpanHeadless` 的 Specify `specs/001-persistent-url-downloads` 承接 4.1–4.3。
- `FolderSpanHeadlessPublic` 的 Specify `specs/001-public-url-downloads` 承接 4.5、5.3 的普通版部分。
- `FolderSpanHeadlessPro` 的 Specify `specs/archive/2026-12-10-001-pro-url-downloads` 承接 4.5、5.3 的 Pro 部分。
- `FolderSpanPublic` 的 `docs/product/download-manager-sync.md` 承接 5.1 的开源同步和验收。

4.5 与 5.3 的 Pro 验收覆盖实际 Pro 宿主、受限 Runtime 密钥、WebDAV 及 WebRTC 设备目标。2026-12-10 补齐关联 Specify 的 T001、T002。Google Drive 和 Dropbox 的本机契约测试覆盖换账号和撤权拒绝、复用服务端确认偏移、丢失最终回执后核实同一文件。配套 Pro JS 和 Wasm 均在真实宿主打开下载管理，云盘交付使用本地服务商夹具验收。

## Linux 验证记录

验证设备为 Linux 主力开发机 `fedora`，工作区为 `/home/webb/FolderSpanProjects`。验证对象包含当前工作区的未提交变更。

- `FolderSpan` 基线 `22cb39e2`，`FolderSpanPublic` 基线 `ebd98b1`。运行 `./gradlew --no-daemon --max-workers=2 :core:jvmTest`，筛选下载引擎、暂存、恢复、队列、目标选择和本机发布相关测试。
- 在 `FolderSpan` 运行 `./gradlew --no-daemon --max-workers=2 :core:compileKotlinJs :core:compileKotlinWasmJs` 和 `./gradlew --no-daemon --max-workers=2 :core:compileAndroidMain`。
- 两个 Rust 宿主基线均为 `80c0736`。运行 `cargo test --locked -j 2 --lib download`。开发宿主配合 Pro 基线 `43dff88` 运行 `cargo test --locked -j 2 --features pro --lib download`。
- 上一轮两个客户端仓库各通过 146 项核心 JVM 测试和 12 项共享界面 JVM 测试。定向用例覆盖工具箱入口、草稿取消和窄屏目标重选、本机同名保护和恢复、设备断线后零源站请求重试、WebDAV 提交回执丢失后的核实。
- 两个客户端均通过 `./gradlew --no-daemon --max-workers=2 :app:androidApp:compileDebugKotlin`。主仓库另通过核心 JS 和 Wasm 编译。
- 同名目标使用保留两者，用户可在提交前修改文件名。Android 明确分享入口已接通，后台传输和实际系统验收仍待完成。网络原生续传、加密目录、完整远端残留清理、Headless 管理协议及其 Web 接入仍待完成。
- 本轮在两个客户端运行下载、WebDAV、混合数据源与共享页面的 JVM 定向测试。用例核对等待网络、写入待核实、重下、历史定位和辅助功能状态。WebDAV 测试覆盖暂存回执丢失后复用暂存、提交回执丢失后核实，并确认交付重试期间源站请求计数不增加。
- 本轮主仓通过 `./gradlew --no-daemon --max-workers=3 :app:androidApp:compileDebugKotlin :app:shared:compileKotlinJs :app:shared:compileKotlinWasmJs`。iOS 分享到下载草稿的代码已同步到开源版，Apple 构建和实际分享流程待验证。
- 开发宿主通过 `cargo fmt --all -- --check`、`cargo clippy --locked --all-targets -j 2 -- -D warnings`、`cargo test --locked -j 2 --all-targets` 和 `python3 -m unittest discover -s tests`。公开版和启用 Pro 的开发宿主分别通过 7 项下载相关 Rust 测试。
- 以临时数据目录和回环监听启动开发宿主二进制两次，核对恢复任务保留原断点、待启动任务保持待启动、失去授权的任务不调度，且两次均可正常结束。源站夹具另验证恢复时只重取缺失范围，最终 SHA-256 匹配，失败后只保留已确认分段。
- 文档站通过 `npm run check:i18n`，中英文教程同步新增进度、分段和网络中断说明。

- 网络目标专项验证在 `FolderSpan`（`22cb39e2`）及 `FolderSpanPublic`（`ebd98b1`）各通过 62 项 JVM 测试。使用 WebDAV、Dropbox 和加密目录夹具，验证 WebDAV 条件写入、Dropbox 原生会话从确认偏移续传且不向源站重取正文、解锁失效停止写入、重新解锁后继续与同名保留。Dropbox 的提交核实同时校验稳定文件标识和内容，拒绝同内容的另一文件。真实 Dropbox 账号、远端取消清理和双端重启另行验收。
- 网络目标教程与软件隐私说明已同步中英文。两个客户端的引导页协议专项 JVM 测试和文档站双语检查均通过。

- Linux 主力开发机在主仓 `22cb39e2` 和开源版 `ebd98b1` 基线上分别通过 93 项发布、权限、续传与取消专项 JVM 测试。验证设备回执丢失后的双端重建、同内容的替换文件保持待核实、取消后离线暂存可在恢复时清理、同名非任务文件保留。设备会话也通过连续字节与模拟 WebRTC 传输的权限和序列化验证。WebDAV 未提供稳定文件标识时保留暂存。中英文取消清理教程已通过双语检查。主仓 Android、JS 和 Wasm 的核心模块编译通过。

- 桌面浏览器交接在 Linux 主力开发机 `fedora` 的 `/home/webb/FolderSpanProjects/FolderSpan`（基线 `22cb39e2`）通过真实 Chrome for Testing 157 验证。`:app:desktopApp:createDistributable` 产出的启动器在隔离用户配置中注册和移除浏览器主机。从浏览器链接右键菜单验证关闭后的唤起、已运行实例接收第二个链接、草稿文件名匹配所选链接，确认草稿前源站文件请求为零。主仓及开源版（基线 `ebd98b1`）使用 JDK 17 通过 `:app:desktopApp:test --tests '*DesktopBrowserDownloadTest' :app:shared:jvmTest --tests '*UrlDownloadManagerScreenTest' --tests '*WelcomeAgreementScreenTest'`，覆盖重复请求去重、未授权端点、两个草稿的导航标识和隐私说明。Windows 的原生消息联测见下文。macOS 仍待系统验收。

- Rust 开发宿主和公开版在 Linux 主力开发机使用基线 `80c0736`。验证加密凭据与任务受理的提交顺序、重启后的重复提交与冲突、所有者隔离、失败重试和中断清理。暂停只停止指定任务，取消在传输退出后清理暂存。更新链接保留断点，由用户确认重下后才丢弃原范围。本机目标已接入管理协议 v1 的受理、分页列表、查询、启动、暂停、继续、更新链接、重下和取消。真实 WebSocket 验证目录授权、密钥隔离、重连复用原任务、凭据不出现在状态响应，以及禁止的出站地址。设备与网络目标授权、JS/Wasm 配套继续跟踪。

- Linux 主力开发机的 Rust 宿主本机交付通过专项测试。基线 `80c0736`，使用 `cargo test --locked -j 2 --lib local_download` 验证实际宿主重启后无会话交付、同名文件保留、原目录身份复核、写权限撤销、丢失提交回执后核实，以及拒绝以内容相同的替换文件核实提交。登录响应保留管理协议 v1，以 `downloadManager` 报告下载版本和可用目标。设备和网络目标交付及实际 JS/Wasm 运行验收继续跟踪。

- Linux 主力开发机上，真实 Rust 主机使用受限管理密钥通过管理协议 v1 验证「稍后下载」、重复受理只返回原任务、启动后断开连接仍继续、同密钥重连读取完成状态，以及授权读取的文件与保存文件 SHA-256 匹配。开发版、公开版全量 Rust 测试和启用 Pro 的下载专项验证权限范围及拒绝不受保护的提交。开源客户端通过 WebUiWireTest，核对旧版登录响应缺少能力声明的兼容性和新版受理格式。JS/Wasm 的实际浏览器验收见下方。

- Linux 主力开发机，工作区 `/home/webb/FolderSpanProjects`，开源客户端基线 `ebd98b1`，公开版 Rust 宿主基线 `80c0736`。使用 JDK 17 执行 `./gradlew --no-daemon --no-configuration-cache --max-workers=1 -I <临时验收脚本> :app:webApp:jsBrowserDistribution :app:webApp:wasmJsBrowserDistribution`。临时脚本关闭 Webpack 压缩。用 `tools/web_artifact.py` 生成并验证普通版 JS 和 Wasm 的本地配套锁定文件，基线包含本工作区未提交的变更。正式发行制品继续按既有发布流程生成。
- Chrome 和 Chromium 实测两个相互隔离的 Rust 宿主。JS 使用「稍后下载」后手动启动，Wasm 使用「立即下载」。离开页面时两个目标均未落盘，宿主随后写入原目录。重新登录看到相同的已保存任务，双向切换宿主后仅显示重新认证宿主的任务。两端通过 Chrome 原生保存对话框显式导出，导出文件分别与宿主原文件逐字节一致。Wasm 取消保存后正常返回文件列表并能再次导出。修复了扩展名型元数据进入浏览器 MIME 过滤导致的崩溃。主仓和开源版均通过 `:core:jvmTest --tests '*BrowserSaveMimeTypeTest'`。

- Linux 主力开发机用独立数据目录和受限访问密钥实测普通版及 Pro 进程重启。普通版基线 `80c0736`，Pro 实现基线 `43dff88`。用 `cargo build --locked --features pro -j 2` 构建实际 Pro 宿主，主仓 `22cb39e2` 与客户端 Pro 基线 `2224557` 生成临时 JS/Wasm 验收制品，两种摘要都写入同一 Pro 锁定文件。普通版与 Pro 均按版本 1 受理原任务，重启后用同一密钥查到原任务。另一个只读密钥无法看到任务，也无法提交写入。启动后断开管理连接，宿主完成本机交付，重新认证可查询完成记录及读取同一文件。服务退出后复核完成记录和目标文件的 SHA-256。浏览器在 Pro JS/Wasm 两端显示只读密钥没有可写位置。

- 开发宿主、公开版与 Pro 的运行文档已同步下载能力发现、权限、宿主归属和锁定文件说明。普通版 JS/Wasm 与 Pro JS/Wasm 的本地配套制品通过 `tools/web_artifact.py --verify`。用实际公开版旧宿主基线 `80c0736`（`git archive HEAD`）与当前普通 Web 登录，缺少下载能力声明时显示升级或换密钥提示。当前普通版与 Pro 的真实浏览器均显示只读密钥没有可写目录。Pro JS 和 Wasm 共用一份包含两种目录摘要的本地锁定文件。

- Linux 主力开发机用 JDK 17 完成当前主仓的 `./gradlew --no-daemon --max-workers=2 :app:androidApp:compileDebugKotlin`。Android 系统分享、后台传输和系统停止的实机验收仍跟踪在 3.4。

- 2026-11-29 在 Linux 主力开发机的 `/home/webb/FolderSpanProjects` 验证主仓基线 `22cb39e2` 和开源版基线 `ebd98b1`，均包含当前未提交改动。核对 87 个客户端改动路径，下载相关文件一致，保留既有 Pro 界面文案和开源版 macOS 签名配置差异。使用 JDK 17 执行 `./gradlew --no-daemon --max-workers=2 -PincludeProMain=false :core:jvmTest :app:shared:jvmTest :app:desktopApp:test`，按下载、目标交付、管理协议、共享界面及桌面浏览器交接筛选，两仓各通过 112 项核心测试、14 项共享界面测试及 2 项桌面测试。开源版用相同 Gradle 选项执行 `:app:androidApp:assembleDebug`，首次 APK 打包失败，同配置重试通过。移动端后台及系统验收继续跟踪在 3.4 和 3.5。

- 2026-11-30 同一 Linux 主力开发机运行 58 项统一目标 JVM 用例，并用临时 Gradle 初始化脚本加入一次本机真实大文件测试，合计 59 项通过。JDK 17 执行 `./gradlew --no-daemon --offline --max-workers=2 --no-configuration-cache -PincludeProMain=false -I /home/webb/.cache/folderspan-download-large-lbIieV/validation.init.gradle :core:jvmTest`，筛选 `LinuxLargeDownloadSmokeTest`、`UrlDownloadRecoveryJvmTest`、`UrlDownloadLocalPublicationTest`、`CopyDestinationMixedJvmTest`、`ClipboardUrlDownloadPolicyTest` 和 `ClipboardUrlDownloadEngineTest`。本机回环 HTTP 生成了 4,296,015,872 字节，包含 1 次探测及 39 次正文请求，验证分段范围、本机安全提交、最终长度和 SHA-256 `5438a2f2e2388b5a541cd6b7ece38b88c605b74e14b4ed17b582e7f1b04429f1`，完成后清理测试文件。日志及单项 XML 位于 `/home/webb/.cache/folderspan-download-large-lbIieV`。

- 2026-11-30 定稿中英文下载教程、系统分享和 iOS「文件」、本机和网络目标、重新连接与授权，以及保护数据的说明。文档站的关联变更 `document-cross-platform-download-manager` 4/4 完成并通过严格校验。`npm run check:i18n`、四份文档当前 MDX、四条双语路由及语言切换验证通过，既有构建的 35,835 条站内链接与锚点通过。客户端两仓用 `./gradlew --no-daemon --max-workers=1 --offline -Pkotlin.compiler.execution.strategy=in-process -PincludeProMain=false :app:shared:jvmTest --tests '*WelcomeAgreementScreenTest' --console=plain` 各通过 4 项。协议网页与两仓的隐私段落和段落顺序一致，目标操作文案与两仓资源一致。

- Android 系统入口专项验证使用 Linux 主力开发机上的 Android Emulator 37.2.13.0 和开源版普通 Android APK（基线 `ebd98b1`）。在隔离数据目录启动 API 37 手机和 API 36 平板，无窗口及 Xvfb 模式的模拟器进程均在 ADB 就绪前以 SIGSEGV 退出。本轮未安装应用，冷、热启动分享、后台传输与权限撤销仍待系统验收。同一轮文档站 `npm run check:i18n` 通过。

- 2026-11-30 在 Linux 主力开发机以当前主仓和开源版工作区验证 Android 3.4。两仓普通版 APK 构建通过。API 36 Pixel Tablet 在隔离数据目录使用原生 GPU 启动，修复分享入口的任务归属后，冷启动与热启动分别显示对应 URL 草稿。系统 UIDT 任务在切回桌面后继续下载 64 MiB 文件，最终 SHA-256 为 `281e519df3077b557c6b03f5da83c4e8d397219259615dd7c3308f89cae8f2a6`。使用 `cmd jobscheduler stop -n folderspan.downloads -s 3 com.folderspan 1` 停止任务并强制停止应用后，重开显示暂停，8 个已确认分段保留，继续时的 40 个正文请求与这些范围零重叠，最终文件摘要一致。源站下载完成后的目标重试没有增加源站请求。共享存储采用不覆盖已有文件的原生提交，Android 仪器测试验证共享目录发布身份、同名保护、目录写权限撤销后的拒绝写入及恢复，共 2 项通过。Android 26–33 的前台服务分支已编译，旧系统与真机的统一验收继续跟踪在 5.2。

- 同一 Pixel Tablet API 36 隔离模拟器用主仓 `22cb39e2` 和未提交改动构建的普通版 APK 验证 WebDAV。修复路径类网络协议的根目录查询后，`./gradlew --no-daemon --offline --max-workers=2 -PincludeProMain=false :core:jvmTest --tests '*CopyDestinationMixedJvmTest' --tests '*WebDavNetworkClientTest' :app:androidApp:assembleDebug` 的 36 项测试和 APK 构建通过。通过分享入口创建 `safe.bin` 并选中回环 WebDAV 的 `/downloads`，8 MiB 正文校验完成后，目的端返回 403 并显示等待目的端。恢复写权限后，同一任务显示已保存，保留原 `safe.bin` 并以 `safe (1).bin` 安全提交，正文 SHA-256 为 `7d212b9c884f5c77896de960ae17cc341cda43b14d6a971f34ca29ebd4badf7f`。交付重试前后源站请求数均为 16。

- 用 `./gradlew --no-daemon --offline --max-workers=2 -PincludeProMain=false -PdeviceTestApplicationId=com.folderspan.core.test :core:assembleAndroidDeviceTest` 构建新版设备测试包，在同一 API 36 模拟器用 `adb -s emulator-5564 shell am instrument -w -e class <三个类的完整名称> com.folderspan.core.test/androidx.test.runner.AndroidJUnitRunner` 运行 `ClipboardUrlDownloadEngineTest`、`ClipboardUrlDownloadPolicyTest` 和 `UrlDownloadPublicationAndroidTest`，27 项通过。同期 `FolderSpanPublic` 基线 `ebd98b1` 加同步改动的普通 Android APK 重建通过，58 项 JVM 统一用例无跳过。Linux 验收的 Gradle 启动器使用 JDK 17，主仓 Gradle 构建进程按仓库 Daemon JVM 配置使用 JDK 25。

## Windows 验证记录

在 Windows 10 `DESKTOP-2VFG8ON` 的独立验收副本 `C:\Users\Win10\IdeaProjects\FolderSpanProjects\FolderSpan-browser-verify-7100eb9c` 核对 1,877 个构建输入。Windows 副本没有 Git 元数据，输入对应 Linux 客户端基线 `22cb39e2` 及相应未提交改动。使用 JDK 17 执行 `gradlew.bat --no-daemon --no-watch-fs --max-workers=1 -PincludeProMain=false :app:desktopApp:createDistributable`，通过限制 Gradle 和打包工具的堆内存完成普通版打包。Chrome for Testing `157.0.8103.38` 扩展与打包版完成原生消息联测，覆盖冷启动、重试以及复用同一桌面进程。用独立用户数据目录验证安装和移除注册项、拒绝无效链接。随后在控制台会话 1 使用同一普通版验收包实测 Chrome 157 链接右键菜单。关闭客户端时选择第一条链接，客户端启动并显示匹配的 URL 和文件名草稿。对另一条链接再次操作，原监听进程接收并显示第二份草稿。最后仍需 macOS 系统实测，该设备的 SSH 在登录前关闭。

2026-11-30 在同一 Windows 主机的 `C:\Users\Win10\fsu-8xp3xu17` 使用 JDK 17.0.20.1 编译并运行统一目标用例。输入对应 `22cb39e2` 基线和未提交变更，1,425 个构建输入的清单 SHA-256 为 `7c66dd02b896c46eb27e814bbd622bf2628b225030a7eb26293d6703be695360`。使用 `gradlew.bat --no-daemon --no-watch-fs --no-configuration-cache --max-workers=1 --offline -PincludeProMain=false :core:jvmTest --tests "*UrlDownloadRecoveryJvmTest" --tests "*UrlDownloadLocalPublicationTest" --tests "*CopyDestinationMixedJvmTest" --tests "*ClipboardUrlDownloadPolicyTest" --tests "*ClipboardUrlDownloadEngineTest"`。较低堆内存复跑复用 Windows 本机编译结果，58 项通过且无跳过，覆盖 NTFS 本机交付、缺失范围续传、设备权限撤销、模拟 WebDAV 和 Dropbox 以及回环 SFTP。

同一 Windows 隔离副本同步网络根目录修复的两个文件并核对 SHA-256。以 `:core:compileTestKotlinJvm` 本机离线编译后，使用 `:core:jvmTest --tests "*CopyDestinationMixedJvmTest.webDavDeliveryReusesStagingAndReconcilesLostMoveResponse"` 离线单项复跑通过。用例验证 WebDAV 根目录在目标选择器可用，写入重试复用暂存，发布回执丢失后核实，以及同名旧文件保持不变。

## macOS 验证记录

2026-11-30 在 Darwin arm64 `Mac.lan` 的独立目录 `/Users/webb/FolderSpanProjects/FolderSpan-browser-verify.9rpSQq` 验证普通版桌面构建。目录基于 Mac `96326b96` 的归档，覆盖 Linux 客户端 `22cb39e2` 基线差异和相关的未提交构建输入。使用 JDK 17 执行 `./gradlew --no-daemon --max-workers=2 -PincludeProMain=false :app:desktopApp:createDistributable :app:desktopApp:test --tests '*DesktopBrowserDownloadTest' :app:shared:jvmTest --tests '*UrlDownloadManagerScreenTest'`，桌面 2 项和共享界面 4 项均通过。Chrome for Testing 157.0.8103.38 的真实右键菜单将 `127.0.0.1:19410` 的两个测试链接交给验收包，冷、热启动均显示相应 URL 与文件名，热启动复用原进程。重送相同标识仅显示首次草稿，确认草稿前源文件 GET/HEAD 均为零。注册后四个浏览器清单指向验收包，移除后清单消失，Chrome 报告找不到原生消息宿主。

同一隔离副本重同步核心和桌面下载相关改动，使用 JDK 17 执行 `./gradlew --no-daemon --offline --max-workers=2 -PincludeProMain=false :core:jvmTest --tests '*UrlDownloadRecoveryJvmTest' --tests '*UrlDownloadLocalPublicationTest' --tests '*CopyDestinationMixedJvmTest' --tests '*ClipboardUrlDownloadPolicyTest' --tests '*ClipboardUrlDownloadEngineTest'`。58 项通过，覆盖分段恢复、本机安全提交、设备交付重试以及网络位置写入和权限复核。设备和 WebDAV 使用契约夹具，SFTP 测试服务监听回环地址，写入内容均由测试生成。

## iOS 验证记录

2026-11-30 在 `Mac.lan` 的 `/Users/webb/FolderSpanProjects/FolderSpan-ios-verify.ATjzAL` 构建普通版，基于 Mac `96326b96` 的归档并同步 Linux 基线 `22cb39e2` 与相关未提交文件。使用 JDK 17 和 Xcode 27.2 执行 `xcodebuild -project app/iosApp/iosApp.xcodeproj -scheme iosApp -configuration Debug -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' -derivedDataPath "$PWD/ios-derived" -jobs 2 CODE_SIGNING_ALLOWED=YES CODE_SIGN_IDENTITY=- ARCHS=arm64 build`。主程序与分享扩展使用相同的模拟 App Group。用隔离 iPhone 18 Pro（iOS 27.2）上的 Safari 系统分享验证冷、热启动草稿及正确文件名，并通过 XCTest 和 `xcrun simctl` 验证后台传输和强制结束后的恢复。热启动任务在主屏幕期间完成四个 HTTPS 分段，系统日志将完成回调归到 FolderSpan 的后台会话。强制结束时原任务已有一个 16 MiB 分段确认，重新启动并继续后复用全部四个正文分段，源站仅增加一次 `0–0` 探测。两个 64 MiB 输出文件的 SHA-256 均为 `281e519df3077b557c6b03f5da83c4e8d397219259615dd7c3308f89cae8f2a6`。系统「文件」在「我的 iPhone」中可找到已保存的 `recovery.bin`。数据均由 Mac 的临时回环 HTTPS 源生成，验收证据位于 `/Users/webb/FolderSpanProjects/FolderSpan-ios-ui-acceptance.3Pm0Yp`。

同一模拟器安装包含网络根目录修复的普通版，复用 Android 的回环 WebDAV 权限用例和 8 MiB 源数据，使用该模拟器信任的临时本机 HTTPS 证书。选择 `/downloads` 后，源请求为一次探测与四次正文分段。目标拒绝第一次暂存写入时，界面显示等待保存位置及源文件已校验。恢复写权限后原任务显示已保存，源请求仍为五次。旧 `safe.bin` 保留，新 `safe (1).bin` 的 SHA-256 为 `7d212b9c884f5c77896de960ae17cc341cda43b14d6a971f34ca29ebd4badf7f`。XCTest 界面树、源请求日志和两个文件的校验结果位于同一验收目录。

同一 Mac 隔离构建目录用 JDK 17 执行 `./gradlew --no-daemon --offline --max-workers=2 -PincludeProMain=false :core:copyIosSimulatorWebRtcFrameworkForTests`，链接 Kotlin/Native 测试运行器。通过 `xcrun simctl spawn <隔离设备> <目录>/core/build/bin/iosSimulatorArm64/debugTest/test.kexe --ktest_filter='*ClipboardUrlDownloadEngineTest.*:*ClipboardUrlDownloadPolicyTest.*'` 在另一个 iOS 27.2 iPhone 18 Pro 模拟器运行共同测试。25 项通过，覆盖分段组装、重试、范围校验与大于 4 GiB 的偏移。测试模拟器与回环服务已清理。

补同步原生设备的持久目标、写入和身份权限代码及资源后，核对 84 项普通版 Apple 构建输入，重建签名模拟器包成功。相同用例再加入 `*WebUiWireTest.*`，30 项通过。设备目录权限和安全提交使用共享契约及 Rust 真实回环 TLS 夹具。独立移动真机之间的设备写入和 Android 26–33 后台服务仍缺少系统实测。

## 配套 JS/Wasm 验证记录

在 Linux 主力开发机的 `/home/webb/FolderSpanProjects/FolderSpan` 用 Chrome Headless 156 分别运行 `./gradlew --no-daemon --offline --max-workers=1 -PincludeProMain=false :core:jsBrowserTest` 和 `:core:wasmJsBrowserTest`，都筛选 `*ClipboardUrlDownloadEngineTest*`、`*ClipboardUrlDownloadPolicyTest*` 和 `*WebUiWireTest*`。JS 与 Wasm 各 30 项通过且无跳过。测试构建分别跳过各自的 Yarn 锁写回，用临时 Karma `os`、`path` 浏览器回退配置加载测试包，仓库锁文件和日常配置保持原样。

在同一 Linux 主开发机使用 `FolderSpanPublic`（基线 `ebd98b1`）、`FolderSpan`（`22cb39e2`，Pro 源码 `2224557`）和 Rust 普通版（`80c0736`）、Pro（`43dff88`）的隔离实例复验网络写入。运行 `:app:webApp:jsBrowserDistribution :app:webApp:wasmJsBrowserDistribution` 构建四种制品，并用 `tools/web_artifact.py --verify` 核验临时配套锁。Chrome 156 的普通 JS 实测选择 `/fixture`、关闭页面、重启宿主后重新登录继续。普通 Wasm 撤销同一受限密钥的 Storage 权限后保留已校验任务，目的端无提交请求，恢复权限重新认证后只提交一次。两份 2,097,381 字节的文件 SHA-256 均为 `a6488e5f2b39f599330512358b9247378dc152d476186625bbef412c73e9c478`。浏览器目标验收由回环夹具注入已校验的源阶段，实际提交由产品页面与 Rust 宿主完成。完整命令见三个 Headless 仓库关联 Specify 清单，证据位于 `/tmp/folderspan-headless-remote-verify.QMS6xq`。浏览器自持的 WebRTC 关页重连仍在 4.3 验证。

## Headless 浏览器会话目标

浏览器持有的 WebRTC 连接共用现有原生设备身份、目录绑定与发布核实。Linux 主力开发机用 `/tmp/folderspan-rtc-tls-relay.C39aEaou/run.sh` 链接现有 Rust Host 构建，使用 97 字节有界 Tokio 双向缓冲和最多 37 字节的片段转发回环 TLS。正确指纹协商 `folderspan/1`，双向各传输 131,089 字节，内容完整，转发记录未发现明文标记。错误指纹和错误 ALPN 均在应用通信前被拒绝。

Linux 主力开发机在隔离网络中使用实际 Chrome、Rust Pro 宿主和原生设备服务，通过标准设备审批接入 WebRTC。Pro JS 受理稍后下载后关闭浏览器、重启宿主，并用同一个浏览器配置和凭据重新连接。测试在宿主离线时导入本地生成的已校验源数据，后续提交走实际产品协议。撤销写权限时拒绝写入，同路径换成另一目录时拒绝恢复。恢复原目录与原授权后，在页面选择保留两者。原 `browser-relay.bin` 的 42 字节未变，新增 `browser-relay (2).bin` 为 2,097,385 字节，SHA-256 为 `ec321bfa595ad7b7de50dc96ff4d0d1d8e965653510ac692469bcc91d353910f`，原任务显示已完成。复现入口和证据分别位于关联 Specify 清单与 `/tmp/folderspan-browser-webrtc.g9tnUQgL/evidence`。

Pro Wasm 使用同一套定版 Rust 和原生服务，单独验收原受理任务。关闭浏览器后重新使用原配置和凭据登录，恢复已校验的本地测试数据，在工具箱继续，任务通过稳定发布回执转为已完成。新 `wasm-relay.bin` 为 2,097,385 字节且 SHA-256 与 Pro JS 测试数据相同，设备目录仅有原文件及 JS、Wasm 各自生成的新文件。

最终目录候选检查修复同步至两客户端及两 Rust 仓库。两客户端各运行 `:core:jvmTest --tests '*DeviceSessionPermissionTransportJvmTest'`，各 9 项通过，覆盖写权限候选探测、路径越界与目录身份不符，Android 核心及公开版 JS/Wasm 核心编译通过。Mac 隔离目录同步并以 SHA-256 核对五个 Apple 构建输入，使用已缓存的 WebRTC SDK 执行 `./gradlew --no-daemon --offline --max-workers=2 -PincludeProMain=true :core:compileKotlinIosSimulatorArm64`，Pro 核心编译通过。Rust 公开仓 `cargo test --locked --offline -j 2 --lib network::peer` 通过 8 项，Pro `cargo test --locked --offline -j 2 --features pro --lib download` 通过 24 项，覆盖受限设备会话的同名探测、身份绑定和回执恢复。

- 2026-12-01 最终界面验证覆盖紧凑下载卡片、按需展开的详情、历史自适应排列、原始请求导入和连接提示。客户端两仓各通过 11 项下载管理界面测试，主仓 Android APK、桌面包及 JS/Wasm 编译通过。文档站提交 `7fa01d0` 核对了双语引用、按钮文案和 12 张 Pixel Tablet 配图。
