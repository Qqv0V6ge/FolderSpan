# 内嵌媒体验收记录

下方的平台和网络证据使用迁移前的独立插件 `org.folderspan.media-widget-demo`、`main` 页及原签包。当前媒体示例已并入 `plugin/examples/sdk-showcase/`，从「SDK 功能示例」目录打开 `media` 页面。合并后的示例尚未重跑这批平台测试。

媒体夹具位于 `plugin/examples/sdk-showcase/fixtures/media/`。固定插件子模块中的 10 个夹具与 [iOS 历史验收输入](evidence/ios-arm64/evidence/inputs.json) 的 SHA-256 逐项一致。[查看固定版本的媒体夹具](https://github.com/Qqv0V6ge/plugin/tree/67d158e85b99ae0f5a095ea55621bdf55f471683/examples/sdk-showcase/fixtures/media)

本机复核历史证据时，`SIGNED_FIXTURE` 指向本归档下的 `evidence/signed-sample/`，其中包含原验收签包、签名回执和 `fixtures/`。若使用本机 `fixtures` 软链接，其相对目标为 `../../../../../../plugin/examples/sdk-showcase/fixtures/media`。原验收附件 `org.folderspan.media-widget-demo-1.0.0.fsplugin` 的 SHA-256 为 `c2108fc157801096381ba31c2e9b152fd89a7a53398ea40a7926b93a41c706b8`，可对照[签名回执](evidence/signed-sample/verification.json)。历史构建产物和本机软链接不提交到 Git。

## 归档提交前源码复验

在本机 Fedora x86_64 用隔离源码快照验证本次待提交的客户端和私有插件代码，未带入其他工作区改动。已通过桌面 Kotlin 编译，以及 `PluginMediaCommitTest`、`PluginMediaWidgetSchemaTest`、`PluginVideoPreviewTest` 共 12 项 JVM 专项。仓内 SDK Showcase 使用同次宿主构建的 SDK 成功生成临时签名示例包；通用插件模板仍使用发布的 SDK。签名为临时测试身份，产物和密钥不随提交。这次源码复验不替代原来的各平台实播。

## SDK

最终 SDK tarball SHA-256 为 `ca6e5b94e0fd330a8b78ac691f8cd53e665f8935eb52f5b945bb38255b089522`。运行时模块 `@folderspan/sdk` 的 ABI 为 `1`。隔离构建与 43 项定向测试通过，Web SDK 加载器已对新样例和五个旧签名包完成验签、加载和字节核对。测试还覆盖了倍速、响度和均衡器边界及篡改拒绝。[SDK 与签名包回执](evidence/compatibility/sdk.json)

从客户端根目录可构建当前包含媒体课程的 SDK Showcase 包。该包不会改写下方迁移前的历史签名证据。

```bash
./gradlew --no-daemon :plugin:packageShowcasePlugin -Pfolderspan.pluginEncryption=none -Pfolderspan.pluginSigningKey=/abs/author.fsplugin-signing-key
```

## Studio 与文档

在 Studio 仓运行 `npm ci` 后使用下列命令。组件测试验证点击、播放状态、定位、页内放大、模拟离线进度和卸载，并检查媒体外部请求数；工作区测试通过登记的 `studio.project-workspace` 入口导入样例源码。Studio 使用模拟时间，不解码媒体。

```bash
npm run build
node scripts/test-preview-media-widgets.mjs
node scripts/test-media-workspace.mjs ../FolderSpan/plugin/examples/sdk-showcase
```

双语 Widget 开发文档通过类型检查、双语生产构建与 `npm run check:i18n`。本机 Node 构建使用 `NODE_OPTIONS=--max-old-space-size=8192`。中英文接入示例通过最终 SDK 的 TypeScript 独立类型检查。

迁移前的 Studio 生产构建、2,065 项 Node 测试和上述专项浏览器命令通过。工作区实测在 Chromium 导入独立媒体样例源码，使用真实 QuickJS、内建视频控件、自绘音频控件，时间推进且样例远端域请求数为零。截图保存在 Studio 的 `test-results/media-widgets/workspace-video.png` 和 `workspace-audio.png`。

完整的 `npm run test:browser` 已在隔离目录重跑成功。Chromium 和 Firefox 的报告各含 29 项通过检查。

## 网络专项

JS 与 Wasm 浏览器专项均使用当前插件实现及临时签名安装流程。两个受控 HTTPS 域验证了 HLS/AES 读取、同源 Blob 生命周期和拒绝跳转，JS 与 Wasm 分别报告 17 个授权请求、0 个未授权服务请求、0 个带认证头的请求。Wasm 专项实际解码出 320×180 视频帧。浏览器隐藏重定向目标时会拒绝此次请求，即使最终域已获授权。目前仅支持单件至多 64 MiB 的网络媒体和有限点播 HLS。

JVM 的隔离 HTTPS 专项记录了 31 次授权请求，未授权服务和认证头计数均为零。该回执包含分片、初始化段、密钥、重定向、缓存撤权与 Range 读取的命令及结果。[三端网络回执](evidence/network/verification.json)

完整 Wasm 开发制品的结构体含 10,340 个字段，超过本次 V8 的 10,000 字段上限。Wasm 专项使用同一插件主代码、签名安装辅助与定向用例，关闭增量链接并启用 DCE。整应用平台验收另记。

## 客户端 JVM 编译与回归

在私有客户端根目录执行以下命令通过，共 12 项专项用例。单独运行插件全量 JVM 测试共 438 项，其中 39 项失败、8 项跳过，含 Compose UI 文本实现未注册等错误。全量结果尚未通过。旧 `ui.openVideoPreview` 的 QuickJS 调用、当前窗口绑定和撤权等 8 项在该次全量运行中均通过。[旧预览契约回执](evidence/compatibility/legacy-host.xml) · [全量失败明细](evidence/compatibility/full-jvm-failures.md)

```bash
./gradlew --no-daemon --max-workers=2 :app:shared:compileKotlinJvm :plugin:jvmTest \
  --tests '*PluginMediaCommitTest' --tests '*PluginMediaWidgetSchemaTest' --tests '*PluginVideoPreviewTest'
```

2026-12-09 在本机 Fedora x86_64（客户端 `b6ca73862`、插件 `43c386df` 加当前工作区改动，使用 Corretto 17 启动 Gradle）先按下列命令复现 443 项中 39 项失败、8 项跳过。统一初始化无界面测试的 Compose Skiko 图形与文本后端，修正 JVM 1.13 段落清理的实例调用和像素对照，并将两种 Compose 1.13 `TextMeasurer` 构造签名接回原有缓存槽预算；未放宽单个缓存槽的计费或未知资源拒绝。最新全量 JUnit 结果为 **434 项通过、1 项失败、8 项跳过**。`PluginMediaCommitTest`、`PluginMediaNetworkTest`、`PluginMediaWidgetSchemaTest`、`PluginVideoPreviewTest` 以及文字默认值和缓存回归通过；共享客户端 JVM 编译通过。

```bash
./gradlew --no-daemon --max-workers=2 --console=plain :plugin:jvmTest --rerun :app:shared:compileKotlinJvm
```

剩余 `DevelopmentPluginEngineTest.defaultFactoryPublishesMainOwnedFramesQueuesInputAndReleasesPrivateOwner` 在关闭开发图形宿主时返回 `cleanup_pending`（`Development graphics have not physically retired`）。目前未定位到未退役的具体图形资源；没有跳过该测试或把全量标为通过。

全量复验后扩充真实 QuickJS 夹具，分别覆盖带或不带 `LocaleList` 的 `TextMeasurer` 构造签名、显式大小与省略大小。以下两个专项通过。另行尝试的 `:plugin:graphics:jvmTest` 因其现有测试源码的 `SkiaGraphicsContext.dispose` 与 Compose 1.13 API 不兼容等问题未通过编译；不能用 `:plugin:jvmTest` 的专项通过代报该套件。

```bash
./gradlew --no-daemon --max-workers=2 --console=plain :plugin:jvmTest \
  --tests '*PluginTextMeasurerCacheEngineIntegrationTest' --tests '*PluginStableTextDefaultsIntegrationTest'
```

## 客户端实播

桌面使用登记的 `plugin.desktop-window`，Web 使用 `plugin.web-window`。逐端结果仅在当前客户端通过正常入口运行该签名包后登记。旧弹窗的实播记录独立保存在 `add-plugin-video-preview`。

### Linux x64

本机从含本轮未提交内容的隔离源码执行 `./gradlew --no-daemon --max-workers=2 --build-cache :app:desktopApp:createDistributable`。源码清单摘要为 `5d9f73bb221faa149014ecfad343a3f363ef55955b7c5faf685e38b3badbf065`。镜像内的五个项目 JAR 与各模块构建输出逐字相符。[项目与镜像对照](evidence/linux-x64/jvm-project-jars.json) · [启动器摘要](evidence/linux-x64/linux-launcher.sha256)

从工具箱安装同一原签包，进入登记的插件窗口并授权合成目录。视频默认控件播放后画面出帧，独立音频输出测得 439.45 Hz，暂停后 32,768 个采样均为零。视频定位至 3,850 / 6,000 毫秒，画面对应第 92 帧。纯音频自绘控件播放同样测得 439.45 Hz，暂停后定位至 1,000 / 6,034 毫秒。移除目录授权后，插件回到停止状态，再次点击播放返回 `cancelled` 且 PCM 样本全部为零。切到管理窗时音频已停，本次未测得持续发声期间撤权的停止延迟。[视频画面](evidence/linux-x64/linux-video-frame.png) · [视频定位](evidence/linux-x64/linux-paused-seek.png) · [纯音频](evidence/linux-x64/linux-audio-frame.png) · [撤权后重播](evidence/linux-x64/linux-replay-denied.png)

### Android 无头 Pixel_Tablet

从本批源码执行 `./gradlew --no-daemon --max-workers=2 --build-cache :app:androidApp:assembleDebug`。在专用 ADB 服务上启动 `Pixel_Tablet`（`-no-window -no-snapshot`），测试目标为 `emulator-5584`。x86_64 APK 的 SHA-256 为 `edc96fe9453ac51a502c7492e3906f0e6ea8a4bd51f3d896413d92ad6272a24e`。经工具箱安装同一原签包，在样例页授权合成目录并选择视频或音频。[APK 摘要](evidence/android-pixel-tablet/android-apk.sha256) · [安装输入](evidence/android-pixel-tablet/android-install-input.sha256)

视频默认控件实际出帧，暂停定位至 4,295 / 6,000 毫秒，录音主峰 440.11 Hz。纯音频自绘控件实际播放、暂停、定位至 1,000 / 6,034 毫秒，录音中有两个连续的 100 毫秒窗口以样片频带为主。离页返回工具箱，管理页撤销目录授权后，原目录的媒体选择被拒绝。首次离页后 0.7 秒仍观察到 started；连续录音复测见下文。专用模拟器已退出。[视频](evidence/android-pixel-tablet/android-video-playing.png) · [纯音频](evidence/android-pixel-tablet/android-audio-playing.png) · [频谱与采样](evidence/android-pixel-tablet/audio-analysis.json) · [撤权拒绝](evidence/android-pixel-tablet/android-picker-denied.png)

#### 原 APK 离页连续录音复测

在同一 APK 与原签包上循环播放 440 Hz 样片，以工具箱首帧对齐录屏时间。独立的 997 Hz 参考音在离页后继续输入，用于区分真正静音和录音中断。两次离页后，最后一个含样片音的 50 毫秒窗口中心分别晚于工具箱首帧 598 和 588 毫秒。首次离页点击后约 0.7 秒原 AudioTrack 仍显示 started，约 1 秒为 paused，2 秒时已消失。第二次约 1 秒时原音轨已消失。两次均在之后 1 至 3 秒录到参考音，样片音低于检测阈值。手动暂停对照的最后一个含样片音的窗口中心约在点击后 272 毫秒。

[第一次离页录屏](evidence/android-leave-original/av-back/capture.mkv) · [离页前](evidence/android-leave-original/av-back/before.png) · [离页后](evidence/android-leave-original/av-back/after.png) · [第一次测量](evidence/android-leave-original/av-back/analysis.json) · [第二次测量](evidence/android-leave-original/av-back-repeat/analysis.json) · [暂停对照](evidence/android-leave-original/av-pause/analysis.json)

#### Android 修复版离页复测

Android 在插件 Activity 确实结束时，于 `ON_PAUSE` 关闭媒体请求。暂时打开文件选择器沿用原生命周期。修复 APK 的 SHA-256 为 `42a791b1c39886e82656c765387b8d4c89838132a5cb263d87170339a88a44fc`，专用模拟器内核对了 APK 与同一原签插件的摘要。两次返回时，最后一个检出 440 Hz 样片音的窗口中心均早于工具箱首帧，分别提前 559 和 327 毫秒。两次点击后约 0.7 秒，原 AudioTrack 都已移除。两次分别取得 4.07 和 4.48 秒的工具箱画面出现后录音，参考音仍在，样片音未持续。ExoPlayer 从 Activity finish 至释放分别为 190 和 21 毫秒，原 APK 为 942 和 967 毫秒。

[设备上安装的摘要](evidence/android-leave-fixed/after-install.sha256) · [两次返回及暂停对照](evidence/android-leave-fixed/pcm-summary.json) · [播放器释放时间线](evidence/android-leave-fixed/timelines.json) · [播放中截图](evidence/android-leave-fixed/av-back/before.png) · [返回工具箱截图](evidence/android-leave-fixed/av-back/after.png) · [原始录屏](evidence/android-leave-fixed/av-back/capture.mkv)

同一修复 APK 又通过了视频实播和定位复核。真实工具箱打开原签样例，默认控件播放 MP4，暂停处为 3,042 / 6,000 毫秒。触摸进度条后保持暂停，位置变为 4,324 / 6,000 毫秒。视频区域逐帧比对确认，暂停截图对应源片第 73 帧，定位截图对应第 103 帧。[逐帧比对](evidence/android-leave-fixed/video/seek-match.json)[修复版视频实播](evidence/android-leave-fixed/video/playing.png) · [后续画面](evidence/android-leave-fixed/video/playing-later.png) · [暂停定位](evidence/android-leave-fixed/video/seek.png)

### iOS 27.2 ARM64 模拟器

Xcode 27.2 在隔离目录构建完整客户端。iPhone 17 Pro 模拟器从工具箱安装本批原签样例，只授权合成样片目录。视频从 100 推进到 900 毫秒，暂停于 1,417 毫秒，定位到 1,000 毫秒后画面显示 WebVTT 字幕。纯音频从 850 推进到 2,750 毫秒，总时长 6,034 毫秒。按应用进程测得 +2 dB 增益实际提高 2.078 dB，叠加 440 Hz 的 +3 dB 均衡器后再提高 3.001 dB。[视频进度](evidence/ios-arm64/evidence/iosd-46-video-progress.png) · [定位及字幕](evidence/ios-arm64/evidence/iosd-56-vtt-at-one-second.png) · [纯音频](evidence/ios-arm64/evidence/iosd-66-audio-later.png) · [测量回执](evidence/ios-arm64/evidence/summary.json)

返回工具箱后，连续 96,256 个应用音频采样均为零。切到主屏并等待三秒后同样为零，回到插件页显示 stopped，未自动续播。紧贴主屏转场的采样窗口仍含声音。离页后在管理页撤销目录，再选同一视频和音频均被拒绝。暂停定位时曾显示缓冲 7,034 毫秒、总长 6,034 毫秒，插件标题也与状态栏时钟部分重叠。iOS 的 HTTPS/HLS、离线、SRT 和真机仍待验证。用 `python3 openspec/changes/archive/2026-12-09-add-plugin-media-widgets/evidence/ios-arm64/verify.py` 可在客户端根目录复核本次原图和读数。[完整报告与重跑命令](evidence/ios-arm64/report.md) · [离页截图](evidence/ios-arm64/evidence/iosd-108-toolbox-after-playing.png) · [撤权拒绝](evidence/ios-arm64/evidence/iosd-128-final-denied-audio.png)

### macOS ARM64

Mac 的隔离资料通过 Aqua 启动完整客户端，加载本批五个项目 JAR、平台运行库及本批新增的四个纯 JVM 依赖。真实工具箱安装同一原签样例，向其授权合成目录。视频画面推进至 6,000 毫秒结束；纯音频进度从 795 推进至 3,246 毫秒，暂停后定位到 1,000 毫秒。SRT 与 WebVTT 均有画面文字，视频在同一插件窗内放大。[视频](evidence/macos-arm64/06-video-next.png) · [纯音频](evidence/macos-arm64/08-audio-play.png) · [SRT](evidence/macos-arm64/14-srt.png) · [WebVTT](evidence/macos-arm64/12-vtt-paused.png)

按本次进程 PID 测得响度增益 +1.977 dB，叠加 440 Hz 均衡器后增加 +3.038 dB。音频播放期间撤销读取权限，随后 74 个音频采样块全部为零。重播显示 `cancelled`，缓冲位置偶有超过时长的读数。该端网络媒体与离线尚无实播回执。[界面与音效回执](evidence/macos-arm64/summary.json) · [撤权静音](evidence/macos-arm64/levels-read_revoked.json)

补录当轮 Aqua 启动命令：原 `aqua.plist` 在 `RunAtLoad` 时运行 `/usr/bin/python3 /private/tmp/folderspan-media-run_001fbb7e9d07/desktop-vM9nwZl2/gui.py`，脚本以 Corretto 17 和原 [JVM 参数](evidence/macos-arm64/launch-arguments.json) 执行 `com.folderspan.MainKt`。原机留存回执的源码快照、原签包摘要、217 项类路径和清理 PID 与已有回执对应。此处只是补录已有实测的启动命令，不是本轮在 macOS 重跑。

### Windows x64（含先前部分验证）

Windows 10 x64 在隔离目录加载本批五个 JVM 项目 JAR。QuickJS 宿主实际验签原样例并生成两种 Widget 节点。Nucleus 3.0.4 的 Media Foundation 解码器在 500 和 2,500 毫秒输出不同的视频帧，纯音频路径验证了时间推进、暂停及定位，释放后会话数为零。服务会话 0 内完整客户端启动到 Tao 后，ANGLE 创建交换链返回 `0x887A0022`。当时无登录用户，登记的 GUI 页面实播、设备音频输出仍待验证。[宿主回执](evidence/windows-x64/host-verified.stdout.txt) · [原生解码日志](evidence/windows-x64/native-verified.stdout.txt) · [原生解码帧](evidence/windows-x64/mf-decoded-thumbnail.png)

2026-12-09 复核：工作区登记的 Windows 验收机可通过 SSH 访问，`echo %PROCESSOR_ARCHITECTURE%` 返回 `AMD64`，`query user` 返回 `No User exists for *`。未从服务会话重复启动 GUI，未取得新实播证据。任务 2.2 仍待验：登录并解锁交互桌面后，使用包含本批变更的私有构建，从工具箱按 `plugin.desktop-window` 入口安装并打开上述同一原签样例，授权合成媒体目录。分别记录内嵌视频出帧、拖动定位、纯音频输出、暂停与释放，再保存构建与启动命令、截图和音频证据。`ui.openVideoPreview` 的弹窗记录不能替代此项。现有 macOS ARM64 截图和回执保留；后从原机留存的 Aqua 启动资料补录该次命令，见上方 macOS 记录。

同日后续：用户解锁后，以 `query user` 确认 Windows x64 控制台会话 1 为 Active。通过临时、手动启动且无触发器的计划任务，以 Temurin 24 执行 `java.exe @app.args`，沿用上次验证中包含内嵌媒体组件的五个 JVM 项目 JAR、Windows 发行依赖和独立测试资料。原签包摘要与本提案一致。在真实客户端选择「仅使用本地功能」，通过「工具箱 → 插件 → 更多操作」看到「从文件安装」。此后 SSH 在服务器 banner 前中断或超时；没有确认安装成功、到达插件页、出帧、定位或音频输出。**2.2 仍待验**。此轮仅有界面树观察，未保存实播截图。[控制台部分回执](evidence/windows-x64/interactive-console-partial.json)

Windows 开发机恢复后的实测（仍为 Windows 10 x64 控制台会话 1，未使用 Windows 11 CI）：以 Temurin 24 运行 `java.exe @app.args`，入口为 `com.folderspan.MainKt`，使用上一批 Windows 发行依赖、媒体组件 JVM JAR 和新的隔离测试资料。原签包摘要复核一致，真实界面完成安装并显示「插件已安装」。按登记入口从工具箱打开独立窗口。仅在临时资料中启用软件协议状态；未登录账号、创建共享、授权个人目录或选择网络媒体。应用默认本地网络服务有启动日志。

**此轮失败在插件启动阶段。** 独立窗显示 `Plugin event queue is full or stopped`，正常「重新加载」后仍报同样错误；关闭窗口后再从工具箱打开，管理页显示「插件多次异常，已自动停用」。未绕过自动停用，未到达媒体源选择、视频出帧、定位或纯音频输出；不能据此判断解码器或音频设备异常。已确认本轮应用进程退出、隔离测试资料已删除、两轮临时计划任务均已清理。当轮任务 2.2 未勾选。

[原签包安装审核](evidence/windows-x64/interactive-install-review.png) · [独立窗停用](evidence/windows-x64/interactive-plugin-stopped.png) · [管理页自动停用](evidence/windows-x64/interactive-auto-disabled.png) · [产物摘要与测试回执](evidence/windows-x64/interactive-runtime-failure.json)

Windows x64 修复后在同一开发机的交互控制台复验。JFR 将启动失败定位到 Windows JVM 实际加载的 QuickJS DLL 缺少 `nativeConfigureJobOwners` 与 `nativeHasKeptObjectEntries`；该 DLL 的摘要与 Linux JAR 中夹带的未修补 Windows 库一致。JVM 打包改为只收录当前目标重建的 JNI 库。本轮按锁定源码、Windows JNI 头及 Zig 0.15.2 重建 Windows x64 DLL，并确认 Windows 客户端进程加载的是新摘要。最终源码重新构建的 DLL 与实播加载的 DLL SHA-256 完全一致。`test_jvm_target.py` 两项通过；本机 QuickJS JVM 的 24 项测试通过，Linux JVM JAR 只含 `jni/linux_x64/libquickjs.so`。以隔离资料运行 `java.exe @app.args`，从工具箱打开同一原签包，仅测试合成样片。

实播结果：默认视频的两张截图水印从 00:01.500 推进到 00:03.083；暂停在 3,292 ms，拖动后仍暂停于 4,376 ms，画面更新。视频音轨的进程级 WASAPI 22 个采样均非零。自绘音频正常播放，23 个采样均非零；暂停后定位至 1,000 ms。隐藏播放节点后 26 个采样均为零。临时资料目录下的媒体选择曾被拒，正式复验使用单独合成目录并按正常入口授权，没有扩大到其他目录。Windows 测试实例退出，实播资料、样片副本和计划任务均已清理。

[构建及实测回执](evidence/windows-x64/jni-fixed-playback.json) · [视频首张](evidence/windows-x64/fixed-video-first.png) · [后续出帧](evidence/windows-x64/fixed-video-later.png) · [暂停定位](evidence/windows-x64/fixed-video-seek.png) · [纯音频](evidence/windows-x64/fixed-audio-later.png) · [音频定位](evidence/windows-x64/fixed-audio-seek.png) · [隐藏后状态](evidence/windows-x64/fixed-audio-hidden.png)

### Web JS 阶段制品

Gradle 的 `:app:webApp:jsBrowserDevelopmentExecutableDistribution` 生成本次阶段制品，`webApp.js` 的 SHA-256 为 `cc0cd58f658b6bfb224786e34dc3567a82ce6bea6a68d8b76cce63e9e02555b1`。在仅回环的网络命名空间内，Chrome 148 分别连接从公开宿主源码构建的普通版和启用 Pro feature 的宿主，导入同一原签包并打开登记的独立页。两次均观察到 320×180 视频、已解码音频字节、暂停和定位。视频在同一页展开和收回，音频模式创建独立 AUDIO 元素。

| 宿主 | 二进制 SHA-256 | 实播证据 |
| --- | --- | --- |
| 普通版 | `af3d900e0cf7b7cfd6c01b2e8bbf8616134456eaf20850eabcb469cc9287e367` | [解码回执](evidence/js-stage-public/receipt.json) · [视频](evidence/js-stage-public/video.png) · [音频](evidence/js-stage-public/audio.png) |
| Pro | `81b9f4b96a54abbc52376b069911d2d410b133f3f494e878b29e9fe7962af52f` | [解码回执](evidence/js-stage-pro/receipt.json) · [视频](evidence/js-stage-pro/video.png) · [音频](evidence/js-stage-pro/audio.png) |

测试浏览器预置临时引导状态。登录请求在回环宿主上使用当次 TUI 生成的临时访问凭证，插件安装授权仍在界面中确认。Playwright 自带的 Chromium 141 无法解码同一 H.264/AAC 文件，单独加载也返回 MEDIA_ERR_SRC_NOT_SUPPORTED。阶段实播发生在附属媒体错误处理的后续修正之前。

普通版配对的扩展回归还验证了 HLS 清单、初始化段、分片和 WebVTT 请求、单条下载完成、离线播放及删除。离线回放未再次请求媒体清单或分片。[请求与解码回执](evidence/js-stage-public/hls-offline.json)

含封面和字幕错误处理修复的 JS 分发主脚本为 `f8844453aedb9ede9c7062fc3b175020199b479ebafdfdf06b2b06c0cc511805`。该版本在 Pro 宿主上通过上述检查，并在真实目录授权及浏览器选择器中播放了本地 MP4 与 MP3。其构建早于默认控件的配色修正。[完整回执](evidence/js-auxiliary-fix-pro/receipt.json) · [本地视频](evidence/js-auxiliary-fix-pro/local-video.png) · [本地音频](evidence/js-auxiliary-fix-pro/local-audio.png)

该 JS 版本还在音频 Widget 中实测了静音、50% 音量、1.25 倍速、循环回到开头及停止。点击响度增益 +2 dB 和 440 Hz 均衡器后，浏览器 Web Audio 图中的线性增益为 1.2589254，滤波器实测 440 Hz、+3 dB，同时观察到非零音频信号。[音效回执](evidence/js-auxiliary-fix-pro/audio-effects.json)

在普通宿主的同一 JS 制品上，测试 HTTPS 服务延迟一个已收到的 HLS 分片。此时点击取消后状态恢复为无副本，切到离线来源得到 `not_found`。完整重新下载后离线回放通过，最后删除成功。[取消与回放回执](evidence/js-auxiliary-fix-public/receipt.json) · [制品摘要](evidence/js-auxiliary-fix-public/inputs.json)

在后续一次普通版 JS 复跑中，签名安装成功，但插件页显示运行中止。90 秒内没有媒体请求，未进入解码或撤权断言。先前该制品的成功回执保留。本次仅从界面观察到中止，原因尚待复核。[未通过回执](evidence/js-auxiliary-fix-public/repeat-startup-failure.json) · [当时的页面状态](evidence/js-auxiliary-fix-public/repeat-startup-failure.txt)

### Web JS 最终配色制品

`:app:webApp:jsBrowserDevelopmentExecutableDistribution` 使用最终配色与附属资源错误处理的源码构建，主脚本 SHA-256 为 `1c0a3a2759c3289ee6a93ce8e0229651bd9f144e22bad890c9784ca737ac958c`。首次 Webpack 耗尽默认 Node 堆；复用 Kotlin 编译结果并设置 `NODE_OPTIONS=--max-old-space-size=8192` 后，标准分发构建成功。Chrome 148 配对普通 Headless 和原签包完成 16 项检查，包括网络及本地音视频、进度、定位、增益与 EQ、页内放大、HLS、离线取消/回放/删除和生命周期。撤销网络授权后，重新进入插件再选择 HTTPS 样片返回 `permission_denied`，该域新增请求为零。该轮未使用插件启动恢复按钮，页面异常为零。[构建回执](evidence/js-final-public/build.json) · [实播回执](evidence/js-final-public/receipt.json) · [网络视频](evidence/js-final-public/video.png) · [纯音频](evidence/js-final-public/audio.png) · [本地视频](evidence/js-final-public/local-video.png)

### Web JS 生产分发（免压缩验收）

标准任务 `:app:webApp:jsBrowserDistribution` 退出 0。保留 Kotlin 生产链接、DCE 和生产 Worker，本轮临时设置关闭 Webpack 最终压缩。Chrome 148 配对隔离 Pro 宿主和原签包，从实际分发入口播放本地及网络音视频，通过 16 项检查，浏览器退出 0 且无页面异常。构建重新链接得到 `d76368fd…`，与前一次失败的压缩尝试生成的主链接不同；源码与最终输入摘要已分别记录。[生产实播回执](evidence/js-production-unminified/receipt.json) · [制品摘要](evidence/js-production-unminified/inputs.json) · [构建命令](evidence/js-production-unminified/build-command.txt) · [浏览器命令](evidence/js-production-unminified/browser-command.txt) · [视频截图](evidence/js-production-unminified/video.png) · [音频截图](evidence/js-production-unminified/audio.png)

### Web JS 完整压缩生产分发

`:app:webApp:jsBrowserDistribution` 成功构建完整压缩制品。相同的两遍 Terser 压缩使用串行调度和 14 GiB Node 堆，Gradle 用时 39 分 12 秒。主脚本为 36,377,732 字节，SHA-256 是 `202bc08de507ae2f112361fcfa096d0abef3359c04592977e51bd96c783c0b28`。93 项配套资源、96 项生成条目以及生产脚本实际引用的 Worker 均已核对。免压缩和压缩制品使用同一 Kotlin 生产链接 `d76368fd…`。此前一次构建遭 SIGTERM 中断，另一次压缩子进程耗尽 8 GiB 堆，两者均未生成验收用生产分发。

Chrome 148 从该分发的 index.html 进入真实 Pro 宿主并加载原签包，16 项检查通过，浏览器及 Gradle 均退出 0，页面异常为零。覆盖本地及 HTTPS 视频与纯音频、暂停定位、页内展开、音效、HLS、离线操作，以及撤权后停止和再次尝试时零外发请求。[实播回执](evidence/js-production-compressed/receipt.json) · [构建、宿主与原签包摘要](evidence/js-production-compressed/inputs.json) · [配套校验](evidence/js-production-compressed/sidecars.json) · [构建命令](evidence/js-production-compressed/build-command.txt) · [实播命令](evidence/js-production-compressed/browser-command.txt) · [视频](evidence/js-production-compressed/video.png) · [纯音频](evidence/js-production-compressed/audio.png)

### Web Wasm 阶段制品

本地 `:app:webApp:wasmJsBrowserDistribution` 标准生产构建得到 SHA-256 为 `1fd44339d8f591cb93eaf0c67d1a4b0187c9d0a3f3b984c846f08ecb27d48321` 的主模块。在隔离网络的实际 Pro Headless、Chrome 148、同一签名包组合中，通过 HTTPS 视频与纯音频、两者暂停与定位、页内放大、HLS 播放、字幕请求、下载、离线回放与删除。该阶段制品早于附属媒体错误修正及后续控件配色修正。[解码与请求回执](evidence/wasm-stage-pro/receipt.json) · [视频](evidence/wasm-stage-pro/video.png) · [音频](evidence/wasm-stage-pro/audio.png)

同一 Wasm 制品与普通宿主的扩展回归，还在签名页实际申请 `/browser-media` 目录授权，并使用浏览器选择器分别选择 MP4 和 MP3 播放。[完整回执](evidence/wasm-stage-public/receipt.json) · [授权本地视频](evidence/wasm-stage-public/local-video.png) · [授权本地音频](evidence/wasm-stage-public/local-audio.png)

### Web Wasm 最终制品

生产分发主模块 SHA-256 为 `c23cbc353e15e9f2568a350cd17433056fa85c0f04fca2f07adaddb85ed03b7f`。它包含封面与字幕错误处理以及默认控件配色修正。Chrome 148 配对 Pro 宿主通过 11 项签名页检查，覆盖本地与 HTTPS 音视频、播放进度与暂停定位、页内展开、音效、HLS 和单条离线副本的取消、回放及删除。画面解码为 320×180，纯音频路径观察到已解码字节及非零音频信号，浏览器未报告页面异常。[逐项回执](evidence/wasm-final-pro/receipt.json) · [制品摘要](evidence/wasm-final-pro/inputs.json) · [最终视频画面](evidence/wasm-final-pro/video.png) · [纯音频](evidence/wasm-final-pro/audio.png)

同一最终制品还在播放中换源、离开页面及关闭插件标签页，管理页中原先可读取的媒体 Blob 随后均失效。换源后新媒体维持暂停。通过插件管理页撤销网络授权后，旧地址失效，已观察到的解码器均暂停或释放。该轮共 15 项检查，页面异常为零。[生命周期回执](evidence/wasm-final-pro/lifecycle.json)

### Web 重跑

从客户端根目录重跑，`WEB_DIST` 指向本次 JS 或 Wasm 分发目录，`HOST` 指向待验 Headless 可执行文件，`SIGNED_FIXTURE` 指向包含 `.fsplugin`、`verification.json` 和 `fixtures/` 的目录。历史复测使用下方迁移前签包；验证当前集成时改用 SDK Showcase 签包，并将 `fixtures/media/` 复制到该目录的 `fixtures/`。浏览器脚本根据签包 ID 选择旧 `main` 页或当前 `media` 课程。在有 Wayland、Xwayland、OpenSSL、Python pexpect 和 Playwright 的 Linux 主机设置 `FOLDERSPAN_CHROMIUM` 为可解码样片的 Chrome 可执行文件。

```bash
export FOLDERSPAN_PLAYWRIGHT="$(realpath ../folderspan-plugin-studio/node_modules/playwright)"
bash scripts/verify_plugin_media_isolated.sh "$WEB_DIST" "$HOST" "$SIGNED_FIXTURE" "$OUTPUT"
```
