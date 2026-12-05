# Tasks

## 1. 公开 SDK 与清单契约

- [x] 1.1 按 design.md 导出 RuntimeInfo、CapabilityState、CurrentUser、FilePickerOptions、约束和权限类型及三个方法；补齐声明注释并通过有效调用与非法参数的 TypeScript 消费用例。
- [x] 1.2 清单模型、解析和夹具加入必填 buildSdkVersion；通过缺失、null、非法 semver、有效版本和签名后篡改的回归。
- [x] 1.3 CLI 从实际配套 SDK 元数据生成构建版本并维持外部 imports；更新构建说明，验证正式/开发包同源记录、声明/注册表不一致拒绝及 SDK 不进入业务 bundle。

## 2. 环境与能力快照

- [x] 2.1 注入实际宿主类型、版本、平台和实例模式，读取 HostSdkRegistry 及当前插件权限；通过构建/宿主版本不同、正式/开发/模拟、零额外权限和撤权快照测试。
- [x] 2.2 为七项能力计算四态和具体原因，禁止副作用探测及账号状态泄露；通过无 UI、未知通知条件、未接入提供器和不执行网络/文件/权限操作的用例。
- [x] 2.3 更新 SDK 注释和 plugin README 环境查询说明，并以公开导入的示例编译检查字段和语义。

## 3. 账号提供器及授权

- [x] 3.1 经 Pro 集成边界接入宿主当前会话，按白名单生成三个字段；通过昵称缺失但有邮箱、头像移除、退出、切号和资料更新的用例，断言结果无邮箱、令牌及原始响应。
- [x] 3.2 HostApi 先验证 account.read 再读取资料；通过未声明、未授予、撤销、已授权未登录、无提供器的不同结果及正式/开发实例隔离测试。
- [x] 3.3 安装确认和权限详情增加 account.read 中英文说明与独立撤权入口；验证用户能看见读取范围、拒绝/重新授予/撤销，且目录授权不授予账号权限。

## 4. 授权范围内的文件选择

- [x] 4.1 为既有选择器提供内部数据源注入，原普通调用保留原行为；增加受限根、书签、面包屑和目录加载用例，断言不会调用普通磁盘全盘列表。
- [x] 4.2 接入 files.read、当前目录授权和安全网关校验；通过范围外初始目录、只有写权限、受保护路径、符号链接、通配目录及不支持远端的回归。
- [x] 4.3 映射显示/选择约束及单选/多选并在确认时重验；通过种类、扩展名、大小、不可选反馈、空选择和允许当前目录的 UI/逻辑用例。
- [x] 4.4 接入前台用户交互和弹窗控制器，释放撤权、停用、重载及重复请求；验证后台拒绝、取消 null、同实例单请求、长时间用户等待及旧回调不会进入新实例。
- [x] 4.5 在 SDK 注释和示例中说明不新增授权、必填初始目录和错误恢复，编译示例并用桌面实际界面确认按钮、键盘和返回行为。

## 5. 桥接与跨平台集成

- [x] 5.1 同步 prelude、可信模块导出、Native/Web、正式/开发依赖组装、CLI 模拟入口及测试宿主替身；由同源生成链产生资源，运行 SDK 构建与相关 Node/Worker/原生引擎测试确认无手工镜像漂移。
- [x] 5.2 CLI 模拟报告真实 cli 宿主元数据和 simulation 模式，模拟用户默认 null；验证显式模拟授权与用户、账号查询拒绝及未读取真实 CLI 凭据。
- [x] 5.3 运行 ./gradlew --no-daemon :plugin:jvmTest :app:shared:jvmTest :proMain:jvmTest，记录命令、提交与结果并确认本次进程退出。
- [x] 5.4 按现有目标完成 Android/iOS 编译及 Web JS/Wasm 桥接验证；分别记录实际平台、目录、命令、结果和未验证项，不以 JVM 或模拟结果替代。
- [x] 5.5 与后端新契约验签、Studio 构建/模拟和文档示例联合核对三个入口、必填字段及授权语义，更新必要 Markdown 索引；各仓验证结果可追溯且不包含用户凭据。

## 实施验证记录

- 2026-11-08，本地主工作树 `/home/webb/FolderSpanProjects/worktrees/add-quickjs-plugin-system`，主仓提交 `aed3ba9642fc2bcb82d6c3fc3a0f830d004ddbd6`、plugin `1cd1eef0828770253e7665434aab23fb92af6b71`、proMain `6ec97c977eecb5253cc9e33b305c8b752deb47e2` 加本次未提交实现；保留已有及并行界面修改。SDK/CLI 维持 0.1.0，没有兼容、迁移、备份、升级流程或版本提升。
- `JAVA_HOME=/home/webb/.jdks/corretto-17.0.21 ./gradlew --no-daemon --no-build-cache --max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g -Pkotlin.compiler.execution.strategy=in-process :plugin:jvmTest :app:shared:jvmTest :proMain:jvmTest` 成功；三个模块分别 399、599、510 项，失败均为 0，按既有配置跳过 8、1、3 项。SDK 的 `npm test` 共 478 项通过，SDK 构建、CLI 构建来源/不一致拒绝、公开类型正反消费测试通过。
- 真实 Compose 桌面测试覆盖受限根、目录导航、单选、键盘确认/取消；截图位于 `app/shared/app/shared/build/reports/plugin-file-picker/desktop.png`。HostApi 回归验证四态能力、用户白名单、先授权后读取、撤权、同 ID 正式/开发实例隔离，以及选择器越界、重复、长时间等待和旧回调隔离。
- Mac 为 Darwin arm64、Xcode 27.2，独立工作树 `/Users/webb/FolderSpanProjects/worktrees/plugin-host-context-20261108`；接口相关源码及依赖测试材料通过 191 个文件 SHA-256 同步核对。命令为 `./gradlew --no-daemon --max-workers=2 -Dorg.gradle.jvmargs=-Xmx4g -Pkotlin.compiler.execution.strategy=in-process -PiosNativeXcframeworksRoot=/tmp/folderspan-host-native -Pfolderspan.graphics.ios.konanc=/Users/webb/.konan/kotlin-native-prebuilt-macos-aarch64-2.4.20/bin/konanc :plugin:compileKotlinIosSimulatorArm64 :app:shared:compileKotlinIosSimulatorArm64`，通过；使用该机器已有的 JDK 17、Ninja、WebRTC 和各本地原生框架，没有改动原工作树的未提交内容。
- Linux 本地同一工作树、同一提交及未提交实现，使用 JDK 17 执行 `./gradlew --no-daemon --no-build-cache --max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g -Pkotlin.compiler.execution.strategy=in-process :core:compileAndroidMain --rerun :plugin:compileAndroidMain :app:shared:compileAndroidMain :plugin:compileKotlinJs :plugin:compileKotlinWasmJs`，4 分 9 秒编译成功；本次 Gradle 命令已退出，完整日志为 `/tmp/folderspan-plugin-final-platforms.log`。Web 桥接另由下述真实浏览器 Worker 用例验证，不将编译结果代替设备运行验收。
- CLI 实际 Chromium/Studio Worker 验证 `cli/simulation`、真实平台、默认无账号授权、已授权未登录和显式模拟用户。Studio 的新接口专项、页面/动作共享用户、手机横竖屏及桌面编辑、构建和正式下载验签通过。后端新契约及双语文档示例已联合核对；后续 Studio 全量测试已修复旧断言并达到 1743 项全部通过；文档补全与全站验证分别记录在对应仓库。
- 同机 Linux 桌面另外完成真实账号配对验收：通过临时 Gradle 任务编译 release 运行时，按原 classpath 顺序复制并核对 196 项运行依赖，在独立资料目录运行真实桌面应用及原生 QuickJS。Studio 账号 A 与客户端账号 B 均经正常界面登录；账号/目录审批后，`runtime.getInfo()` 返回 `folderspan/linux/development` 和实际 SDK 0.1.0，`account.getCurrentUser()` 仅返回 B 的 UUID、昵称和头像字段；退出 B 后立即返回 null。真实选择器验证批准目录、不可选扩展名、空选择禁用、确认 `.txt` 和取消 null。
- 运行包为 Studio 实际导出的原始 ZIP，SHA-256 `40fa7cbd519f6bbdf848be2dddde7b5d726d7fb1e11634ede8597ae4c6ae5834`，通过已有官方本地开发服务配对；同一字节包已通过本次后端读取校验。报告位于 Studio 的 `test-results/host-context-pairing-20261108/`。后续已定位并更新在线 pluginrpc 的旧严格清单校验器，真实 Studio 云端上传 HTTP 200、ready=true、buildSdkVersion 0.1.0；云端脱敏证据单独记录于 `test-results/host-context-cloud-20261108/`。
- 后续移动运行验收已追加：Android 专用模拟器完成实际产品登录、权限确认、环境/当前用户和受限文件选择界面验证；iOS 专用模拟器完成真实原生 QuickJS SDK 测试，具体结果及实质边界由移动验收记录补充。未以模拟器结果声明物理手机或完整 iOS 产品界面通过。
- Android 16 Google APIs x86_64 独立模拟器 `emulator-5570` 使用上述同源实现、JDK 17 执行 `./gradlew --no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx3g -Pkotlin.compiler.execution.strategy=in-process -PfolderspanBuildType=release :app:androidApp:assembleDebug`，3 分 57 秒构建成功。安装 APK SHA-256 为 `272da8dc34f8bca6469d62c06ff715470f6a25c105e2fb20228b63a63e806145`。正常界面登录专用新账号、确认 `account.read` / `files.read` 与独立目录授权后，实际原生插件返回 `folderspan/android/development`、构建/宿主 SDK 均为 `0.1.0`；账号结果严格只有 UUID、昵称、头像地址，且 UUID 与客户端账号一致。
- Android 真实宿主选择器使用 `/storage/emulated/0/Download/folderspan-host-context-approved`，通过系统正常设置界面授予宿主文件访问后验证：`.bin` 不可选且空选择确认按钮禁用，`.txt` 确认返回批准目录中的路径，取消返回 null。官方本地开发服务经本次模拟器 ADB 反向端口连接；为适配宿主将域名解析到 localhost 的测试环境，另将模拟器 443 反向到已有的本机 TLS 转发，没有修改宿主 hosts、用户转发或产品代码。
- Studio 云端同一原始构建（SHA-256 `240938b739721af799ce9335b6ec03f56709acd7a9aaf0ecad738ad1ded7018b`）通过不同客户端账号正常配对并加载到 `Connected · Revision 1`，实际返回 Android 环境和客户端三字段资料。测试工程声明的 Linux `/tmp` 目录在 Android 不存在，安装时的安全目录绑定正确拒绝该授权；在正常授权界面移除该目录、确认未授权任何目录后重载同包成功，未调用云测试工程的 Linux 文件选择按钮。本地和云配对均已正常撤销，客户端最终显示未登录；本次开发服务、反向映射、模拟器及临时密码和配对凭据均已清理。
- iOS 在上述 Mac 独立工作树使用 `-PhostSdkIosHarness :plugin:linkHostSdkEvidenceDebugFrameworkIosSimulatorArm64` 构建专用 UIKit 测试应用，并在 iOS 27.2 arm64 专用模拟器执行 5 项测试，全部通过。新增实际原生 QuickJS 公共 SDK 用例验证 `ios` 平台、SDK 版本、账号三个字段及空值；另外验证正式/开发授权隔离、查询前先验权、账号更新不缓存与选择器参数严格校验。账号提供器为显式测试替身；完整 iOS 产品登录、授权和文件选择界面及物理手机未验证，未将此结果替代这些范围。专用模拟器已关闭。脱敏运行报告、逐步 UI 证据和截图见 `build/reports/mobile-host-context-20261108/`，其中 `report.json` 记录平台、目录、提交、实际命令和验证边界。
- 归档收尾：plugin 已提交 `c9f37687df896e3ae642e3de68f419f1bee3ed27`，proMain 已提交 `017272811afb842c8eb7daef7f8e1f8d90168124`；主仓记录这两个实际依赖引用。按选中源码独立构建 SDK、12 项定向测试及 159 个 TypeScript 示例通过。补齐桌面 CLI 进程测试两处清单夹具的必填 buildSdkVersion 后，在本地同一工作树以 JDK `/home/webb/.jdks/corretto-17.0.20.1` 执行 `./gradlew --no-daemon --max-workers=1 -Dorg.gradle.jvmargs="-Xmx2048m -Dfile.encoding=UTF-8" -Pkotlin.compiler.execution.strategy=in-process :app:desktopApp:compileTestKotlin`，1 分 49 秒编译成功；日志为 `/tmp/folderspan-archive-20261108/client-desktop-compile.log`，本次 Gradle 进程已退出。仅归档本项提案，保留其他活跃提案及未关联改动，未推送。
