# 视频预览验收记录

## 配套输入

SDK `0.1.0` 的 Compose ABI 为 `1.13.0-r1`，稳定 `@folderspan/sdk` 模块的 ABI 仍为 `1`。生产宿主 registry 的 SHA-256 为 `abaf176a3702f1c5bf6b86cd2b28deae0fe31906ba376f957957dbbbab210320`，配套 JS 和 Wasm 生产 Worker 归档均为 `e96bc00b48c046c789ebf27292fa414cdc61761c4d8896d222eb405e21e70357`。不同签名包验证不同入口，不互相代替。

| Studio 签名输入 | SHA-256 | 用途 |
| --- | --- | --- |
| account-online，和本次 `studio-build.zip` 字节相同 | `2617e28b3ffd273b7577f6036e3e5924b0c3ac08661677b79c89e81d838e35b7` | 隔离 Go/MySQL 送审、分发、在线解包和对应 Admin 只读登记详情。清单只声明稳定 ABI `1`，不作播放证据。 |
| standalone，原生文件菜单 | `0fea636b83208b9c9de8fb603030fc5b601840c448f58ec7b649c254d82f3e14` | 原生本地文件授权和文件菜单预览输入。 |
| standalone，Web 授权、选文件和预览按钮 | `61afac0f0c01a7a1639b4a259a1403145833e0a6435de5e535e1f7a4f7a482f0` | 清单含五个实际 `1.13.0-r1` Compose 模块，已在 Go 验签和正式 JS/Wasm Chromium 宿主实播。 |

统一样片为 180 秒 H.264/AAC MP4，SHA-256 `bc195cbcb355ddbc8224e9c3a4bcd8a4a284e1bf7da33ffe2d456bcf73a3b697`。Studio 模拟预览、实际 Studio 配对的登记独立窗、插件宿主原包播放、后端验签以及后台只读查看是不同证据，不以其中一项推断另一项。

本机复核 Studio 两份构建回执与配套生产 Worker 原档，两种 Worker 内的原始 registry 与 Go 联测交接的当前 registry 逐字一致。ABI 表 36 项中 27 项切换到 `1.13.0-r1`、9 项不变，当前、稳定及退役三个已签回归向量的原包、清单及签名字节均与回执相符。Admin 只读回执使用 `2617e28b…` 同一在线原包和后端投影 `e1332d0a…`，其分发派生包 `9dac9c29…` 另记。该在线包仅声明稳定 ABI `1`，后端另验的 `61afac0f…` 才声明五个 `1.13.0-r1` 模块。真实播放记录使用表中对应的独立签名候选，未把在线包只读联测当作播放，未把 Studio 模拟当作实际宿主。交叉核验收据 SHA-256 `ce4c59945d3ff34feac2cca4c9026ea7df6230953d68f3b17e6060164a048793`。

## 宿主契约

- `node --test test/types.test.mjs` 在 `plugin/sdk` 通过，覆盖 `FileRef`、`Promise<void>`、`videoPreview` 及拒绝路径字符串和指定窗口参数。
- `:plugin:jvmTest --tests '*PluginVideoPreviewTest' --tests '*PluginHostContextTest'` 在本机 JDK 17 下通过，共 11 项。包括未连接宿主、无前台、缺少组件、授权独立、挂载后解析、撤权和不向调用方暴露真实路径。Android 自有文件弹出菜单仍绑定同一前台宿主租约，后台或已经关闭的宿主不能捕获。
- `:app:shared:jvmTest --tests '*PluginVideoPreviewControlsTest'` 两项通过，覆盖触屏不必先取得键盘焦点、仍须先挂载、桌面与 Web 键盘焦点门槛不变，以及播放控件的键盘和触屏交互。
- 中文和英文 API 参考分别解释可信点击、当前目录的读权限、浏览器当前标签页及只返回 `void` 的边界。四个示例片段经 `tsc` 对配套 SDK 检查，两种语言的正式站点构建和锚点核对通过。

## 本机原生接入

- JVM 的共享 Range 规则和真实 IPv4 回环共 10 项通过。链接分享既有范围和路由额外 45 项通过，未修改分享服务。iOS ARM64 模拟器的 Darwin 回环两项也实际通过，覆盖 `HEAD`/`GET`、`206`/`416`、直接偏移、关闭中断和失效引用。
- Fedora x86_64 的 GStreamer 1.28.9 用统一样片通过本机解码预检，实际解出 640×360、24 fps 视频和 48 kHz 单声道音频。双路接到测试 sink 并收到 EOS，不算桌面界面播放或声音输出。
- Linux x64 首批正式 TAR 在 Intel/Mesa 的加速 Xwayland 能输出声音但画面黑。Nucleus 3.0.4 在无表面 GBM 路径筛选 `PBUFFER` 时本机返回 0 个合用配置，改为显式 `EGL_DONT_CARE` 后保留原扩展、OpenGL 和失败条件，无法建立输出时报告错误。只替换 Linux x64 的媒体库，同源锁定的 Ubuntu 22.04 下两次重建一致，其他架构原库未变。见 [Nucleus 的 EGL 配置选择](https://github.com/NucleusFramework/Nucleus/blob/v3.0.4/media-engine/src/main/native/linux/video_output.c#L199-L220)。
- Linux x64 正式 TAR `a44e87cd2947fad94086e225b051a4c334f002e9cd74b30c6137d6cd07733d3b` 实际加载修复库，在同一加速显示环境用原签 `0fea636b…` 播放，检测到真实 48 kHz PCM，暂停跳到 02:33 后画面与原样片色卡匹配。关闭时文件描述符和该预览的回环监听退役。缺 GStreamer 显示固定中英文安装提示，无可用 DRM 的负例明确报错，不退成无提示的纯音频。18 项私有桌面测试通过；已有托盘、拖放、剪贴板、Canvas 和无插件宿主回归，不代报多屏 DPI 或其余架构实播。
- 同一 Linux TAR 的真实 Charts 折线和数据表通过，与视频插件和主窗口同时存在于不同原生窗口。分别关闭插件窗口不影响另一个窗口和主窗，关闭视频容器前后的 Charts 数据表截图逐字相同。补验不代替两个同时播放的独立窗口或实际多屏 DPI 测试。
- 同一 Linux x64 TAR 后续以两个真实 Tao 独立窗口同时播放不同 H.264/AAC 文件。画面和约 623/930 Hz 两条 PCM 音轨可区分，暂停、跳转及关闭其中一个预览或容器时，另一个继续出帧和发声。分别关闭后各自的文件描述符、媒体监听和音轨退役。两档虚拟屏幕间迁窗保留窗口身份及焦点且可继续操作，本轮还通过实际 Canvas 回归，但未证明物理多屏下 DPI 重算。
- 当前私有源码再跑真实 `:app:desktopApp:run`，主窗口为 Withdrawn 时，原独立窗口从真实按钮发起预览并播放、暂停、定位至 02:29.667。通过实际 GNOME 托盘恢复同一主窗、位置及焦点，之后以托盘 Exit 正常退出，Gradle 返回 0。当前 `:run` 还复核了双独立窗口实播及 623/930 Hz 音轨隔离、GTK 与 Compose 双向剪贴板、原生文件拖放、100%/200% 双虚拟输出的逻辑尺寸与焦点。物理多屏的逐屏密度重算未测。实际桌面 JAR SHA-256 `0a49d88a301e27b28fcd91d24fce74398e6e1b821ff94c69d45d99b360f88ba6`，本机运行回执 SHA-256 `8ccea6c9fa1a868859a880c5e25aba525aee90ae1dada59a44600a047643e8dd`。
- Android API 36 x86_64 的 Nucleus/Media3 隔离夹具实际定位到未缓冲的 157.999 秒、关闭停止读取、处理损坏样片和取消在途读取通过。Compose Android 1.13 图形载体迁移后，私有 `:app:androidApp:assembleDebug` 使用官方 compileSdk 37.1 并通过 AAR 校验；保留 `minSdk` 26、`targetSdk` 37 和无插件设置。
- 最终 x86_64 APK SHA-256 `13965fadaf489a95c88ca92e3a9dfbb441da9d136ea1326f5be47d7bb069b8ff`，在独立 API 36.1 模拟器以 `0fea636b…` 原签包通过行菜单和选择菜单纯触控播放、AAC 解码、暂停、拖至 02:39、关闭与退后台。外部 UID 实际拒绝，撤销目录后菜单消失，日志无媒体 URI。未做物理设备或全应用中播放时并发撤权，未把独立夹具的未缓冲定位当作该 APK 的数据。
- 后续从当前源码用 JDK 17 重新 `:app:androidApp:assembleDebug`，x86_64 APK SHA-256 `c4a0d5ee775880235037a866a4c36fcb204bced2e7cc4e4e752e3105a646972f`。隔离 `Pixel_Tablet` Android 16 / 36.1 无头实例中，原签 `0fea636b…` 和统一 H.264/AAC 样片从真实文件行菜单播放，测得与原片一致的约 624 Hz 数字音频、暂停停在 00:08、定位后实际显示 02:23.917 的帧。关窗释放 ExoPlayer 和音轨，播放时外部 Shell UID 被系统拒绝，关窗后撤销目录规则会收回菜单；未证明正在播放时的在途撤权或未缓存定位。未连接物理设备做安装或操作，未改变原 AVD，测试实例及其可写数据已清理。这是模拟器实测而非 Android ARM64 真机证据。
- macOS ARM64 在冻结源码归档 `179baefe4901f0570ec1ca3001164fe30e20b6bacd6a835ac0314417e09994e2` 上通过 `:app:desktopApp:createReleaseDistributable`。`.app` 启动器 SHA-256 为 `f5bb4364b00b37133f22338ccbdf73556d88ce4393ee099bbd1a3a697ed39ce7`，Bundle ID `com.folderspan`，仅本地临时签名，未生成或安装 DMG。包内媒体、Tao、Metal、托盘和 QuickJS 原生库均为 ARM64。匿名资料下由真实界面安装原签候选、打开登记的独立窗已验证。协议确认会启动默认 LAN 服务，本轮进程沙箱没有证明非回环流量和监听已被拦截，因此未确认协议或实播。
- 用户随后允许匿名实播期间短暂运行默认后台服务。该轮发现并修复了私有发行镜像缺失 `jdk.httpserver` 的崩溃，`jimage` 核实新镜像内部已包含 `HttpServer.class`。实包接着收到 206 但解码报错。相同原样片经真实 AVFoundation 做了四组对照，只有无后缀和 `application/octet-stream` 同时出现时复现格式不识别；提供固定 `.mp4` 或 `video/mp4` 任一个提示，实际解码均通过。回环候选改用固定允许的后缀与 MIME，不暴露真实文件名；对照探针不算 Nucleus 整包实播。
- 最终 macOS ARM64 归档 `4251517c3a73294f5c3f16400dcc290ed670882230309d95af8e77c5696b84d2` 的实际发行镜像启动器 SHA-256 为 `f0cce0ac68c84696e895f751b838802b27dd82c14d055bcd81aba043b3984d3d`。同一原签 `0fea636b…` 和 MP4 经真实文件菜单播放，实际画面出帧和输出音频，暂停停在 00:07，定位 02:02 后收到新偏移的 HTTP 206 并恢复播放。关闭后该回环监听与音频均归零，撤权后菜单消失。未登录、创建分享或修改全机设置，测试进程已退出。匿名默认服务期间观察到两条应用自发的非回环 HTTPS 连接，未确认其用途。未测试 MOV、DMG 安装或 macOS x64。
- iOS 在 Mac ARM64、Xcode 27.2 的隔离目录，以归档 `c47b152a88d5b9172aba257a7d37ef7e192ba8cd69d4d0d4c38f8eb89fc51d9f` 通过两个实际 owner、Gradle 的 `:app:shared:compileKotlinIosArm64` 和 `:app:shared:compileKotlinIosSimulatorArm64`，以及有本地签名的 Xcode ARM64 模拟器应用构建。原签 `0fea636b…` 在 iPhone 18 Pro 模拟器纯触控播放，实测 620 Hz 合成音频、暂停、定位到 02:17、关闭与退后台。播放中授权目录锚点失效关闭流，另在插件详情撤销目录规则后菜单入口消失。没有收集 AVPlayer 的精确已缓冲区间，也没有在视频仍可见时提交目录规则撤销。
- 同一 iOS 应用和样片在原 ARM64 模拟器做了竖屏、横屏和回到竖屏的实播，画面继续出帧并保持同一个媒体监听，关闭回文件列表后监听归零。未核瞬时掉帧或 iOS 真机。
- 在全新 iOS 27.2 ARM64 模拟器安装逐字节核对的同一 App，从真实文件菜单用原签 `0fea636b…` 打开统一样片。定位前只送出文件首 33,177,132 字节，算上最多一块在途读取，上界为 33,439,276。真实触屏拖动后约 50 ms 首次送达此前未读取的目标帧包 `[113273071, 113304323)`，随后实际显示 02:28.708 的样片水印并续播。只读范围探针没有修改 App 或保存 URL、令牌、媒体正文。关闭后监听从 1 归零且不再送出数据。机读回执 SHA-256 `11601329be87bd740a98f6aebcf9e7d56b21cb48a72116bdc719c6d5cf1f8c11`，历史 iOS 专用模拟器保持关机。
- iOS `Info.plist` 的 ATS 例外只包含 `127.0.0.1`，不放开全局 HTTP。这符合 iOS 17 及以后可为单个 IP 设置例外的配置形式。见 [Apple 的 ATS 本地连接说明](https://developer.apple.com/documentation/bundleresources/information-property-list/nsapptransportsecurity/nsallowslocalnetworking)。
- Windows x64 解包并校验同一桌面快照的 9,796 个文件。真实 Gradle 离线空项目对照只有两处缓存都在 NTFS 上时通过。用户缓存放到 VirtioFS 触发 `fileHashes.lock` 超时，项目缓存放到 VirtioFS 触发 `buildOutputCleanup.lock` 超时。未在空间不足的系统盘运行完整构建，无 Windows 安装包或播放结果。
- Windows x64 后续只在 C 盘用 9,814 个经复核的文件完成 `:app:desktopApp:createReleaseDistributable`，未使用 Z 盘。Media Foundation 先因无后缀和通用 MIME 无法识别格式，再因回环服务拒绝带点号的合法 DLNA 头未能读到范围数据。固定安全的文件类型提示并接受该头后，原样片恢复实际 206 与解码。Nucleus 3.0.4 的 Texture 输出另有 RGBA 不兼容，用同一设备保留 DXGI 管理器，只将解码与共享纹理格式改为 BGRA，原生对照才恢复连续帧。Windows x64 私有镜像的媒体 JAR 为 `b0174f50fc7322f57319188101e9f8377ccf4bbefda9b430f25bc1a6b63c26fc`，其中 DLL 为 `19e1220bad481b315852affa42fef5dacff947813f700ad2169f214267f53eac`。本机回环及宿主定向 JVM 回归共 10 项通过。原生对照不计作正式镜像界面播放。
- Windows 10 x64 的独立 RDP 会话用该正式镜像实际加载了同一 DLL。仅使用本地功能，通过界面安装未改签的 `0fea636b…` 并只授权合成样片目录，从文件菜单打开 03:00 的 H.264/AAC 视频。相邻截屏有不同的时间码和正确的红蓝色卡，远程音频捕获有 74,684 个非零 PCM 样本；暂停稳定在 00:26.667，跳到 02:46.625 后续播至 02:49。关闭预览后该媒体回环监听退役。未确认网络功能协议、登录 FolderSpan 账号或创建分享。未测 Windows ARM64、MSI 安装或该正式镜像的精确缓冲区间。

## Headless 回归

本机在 `FolderSpanHeadlessPublic` 运行 `cargo test --locked --all-targets --jobs 2`，普通版 105 项通过、2 项原有忽略，加入 `--features pro` 后 123 项通过、3 项原有忽略。Web 工件工具的 9 个 Python 测试通过。没有增加 Rust 视频解码器、文件端点或协议字段；这些结果不代替正式配套的正常及错误工件验证。

开源 `FolderSpanPublic` 的无插件桌面 `:app:desktopApp:compileKotlin` 通过。`runtimeClasspath` 中仍有既有通知和托盘依赖，但没有 Tao 窗口或 Nucleus 播放器依赖。以新构建的 Headless Pro 二进制（`df423f06c1280563755722a6788e8d8b685a8fe16d56ccfea25213ed040553a1`）加载先前已验的正式 Wasm 发行批次，隔离 Chromium 使用原签 `61afac0f…` 播放、暂停、定位到 157.935 秒、关闭和重新选择均通过。实际浏览器解码 40 帧及 22,096 字节音频，媒体阶段没有上传或媒体 HTTP 请求。本次不把旧 Web 批次记为新开发运行的证据，也不代报普通版的完整生产配套。

后续用同批私有生产 JS/Wasm 及真实 Headless 二进制，在隔离回环重复六种组合。Pro 两目标均让浏览器用原签 `61afac0f…` 实际解码视频和 AAC、暂停、跳转和释放 Blob。普通版手工设置 `--web-root` 后会静态提供私有 Web，缺资源时返回 404。配套校验工具拒绝错宿主锁或未封装目录，未把工具拒绝当作宿主启动拒绝。两种 Rust 宿主均未加载私有桌面媒体或 Tao。这些是私有 Web 的配对回归，不是正式仓的普通版或 Pro 封装配套证明。

另按正式仓固定的公开客户端 `f8bfa17…`、Rust 宿主 `5769bb7…`、Pro 实现 `c095166…` 与 `proMain` `cdffa16…` 本机重封装两套 Linux x64 配套。普通版内置 JS，Pro 的原生和 JS 分包，锁 SHA-256 分别为 `2c62aa6ca699f6e4311afe39160ded0c7c840092f20c8393fb98bc2f2cd498e5` 和 `292efd88abd6c156ef07f99d399344a6c096d5be4420e495a118d648dd553af7`。两版校验匹配工件、实际启动包内 Rust 并在登记入口渲染登录页；打包工具拒绝两个交叉错配和两个缺件，另实测手工覆盖会静态提供已存在资源或返回 404。独立进程均未加载私有桌面媒体组件。正式 Pro 按原发布输入不含私有插件，浏览器播放归属仍由独立的私有 Web 实播证明。未改发布输入或对外发布。

## 数据边界

中英文引导页和站点的软件隐私政策现有「本地文件与内容」段落涵盖选中文件的预览及必要内容读取。已逐段核对站点与私有、公开客户端的同一段内容一致，中英文 SDK 说明区分前台点击、目录授权、标签页和模拟结果。新预览接口只接收 `FileRef`，复查 `files.read` 和目录授权，实际媒体仅供发起设备或该浏览器标签页的可信播放器读取。其 `Promise<void>` 不返回临时媒体地址或媒体数据，也没有触发上传、在线分享或 Studio 云项目保存的路径。与设备连接、账号服务和另行授权的 `fs` 读取区分，现阶段不改变既有政策版本或用户同意记录。平台是否按设计兑现仍以各实际验证记录为准。

## Web 开发版与文件读取

- 正式 Web JS 和 Wasm Chromium 原签播放已覆盖播放、暂停、远跳转、窗口复焦、撤权、跨标签拒绝、导航和坏片。两条 `DevelopmentRun` 同样使用原签和统一样片，实际播放、暂停、远跳转、关闭、撤权和导航通过，Wasm 原有三例目录碰撞通过。JS 开发版曾在第二页面 `DOMContentLoaded` 等待 30 秒时超时，同字节复跑证实开发脚本约 8 秒下载完毕，第二窗约 41–44 秒才到 DOM。两次等候真实界面后的同源标签隔离均通过，第二窗不能借用文件或媒体引用，第一窗继续播放。两种开发制品均用独立原签诊断件实测，在目录已授权但从未选片时，猜测或未选择的路径均返回 `not_found`，未生成 Blob。Wasm 负例复用原 Webpack 配置，HTML、JS、主 Wasm 与 registry 都同字节。复核排除了测试器对只读 SDK 静态脚本的误报，未见媒体上传、云保存、导出或整文件桥接。
- 补测 Chromium 读取同一 SHA 的真实样片，JS/Wasm 在拖动前只读取文件起始 12,582,912 字节，分别在拖动后首次读取约 121 MB、120 MB 的目标帧区间，才出帧至 158.875 秒、157.917 秒。跟踪仅记录本次 Chromium 进程树对指定样片的系统调用和读取长度；两端界面的 `buffered` 仍显示整段，实际证据是浏览器首次读取此前未取的文件偏移，不是界面显示未缓冲或物理盘冷读。回执 SHA-256 `cf7553aefa7a73ed08c1f241f6af8cb3900307235ade9f280d835f5ba4c5d18c`。

## 移动与 Web 联合验收

移动端验收以实际模拟器客户端为准，物理设备不再是门槛。Android 的实际应用证据与同 SHA-256 `c9071591…` provider 的模拟器设备测试配对，后者验证了 Binder 隔离、随机读取、关闭原 URI/FD 和撤权中断在途读取。iOS ARM64 模拟器的实播、旋转、后台返回、关闭与授权失效测试满足平台接入验收。上述结果不表述为物理设备通过。

移动与 Web 联验已补齐首次读取目标区间的证据。Android 的未读范围回执来自同平台独立 Media3 测试，私有 APK 的原签插件实播和权限回执另记。iOS ARM64 模拟器和 Web JS/Wasm 均记录了由真实播放器定位触发的首次文件区间读取。音视频、暂停、关闭与撤权或坏片的证据按测试环境区分，不外推到手机物理扬声器或内核冷缓存。

## 桌面验收缺口与后续确认

- 在此前记录的三套桌面实播之外，当时还缺 Windows ARM64、macOS x64 和 Linux ARM64 的可运行应用和实播回归。Windows x64 来宾不是 ARM64，Apple Silicon 开发机不能运行 x64 探针，本机 Linux 没有可用 ARM64 图形来宾。不得用跨编译或另一架构的结果补记通过。安装包、安装流程和安装包签名不再是本提案的验收项，既有发布规则保持不变。
- 2026-12-09 复核工作区验收资源：现有 Windows 来宾通过 `echo %PROCESSOR_ARCHITECTURE%` 确认是 `AMD64`；Mac 通过 `uname -sm` 确认是 `Darwin arm64`；本机是 `Linux x86_64`，本机的 `qemu:///system` 与 `qemu:///session` 均未列出已配置来宾，未发现可用的 Linux ARM64 图形环境。该轮三种架构没有新增实播证据，任务 5.2 当时未勾选。获得对应架构的图形环境后，逐端用当前私有构建、上述原签候选和统一 MP4 验证播放、暂停、定位、关闭释放，再完成 Canvas/Charts、主窗与独立窗、文件选择及既有打开行为回归。记录制品摘要、启动命令、实际画面与音频。
- 后续 Windows x64 修复了媒体 Widget 测试制品混入未修补 QuickJS DLL 的问题，并用同一原签 Widget 样例复验通过。这不是 `ui.openVideoPreview` 的新增平台验收。该轮核查的 QuickJS Windows JNI 构建只支持 x64；Windows ARM64 需要匹配的本机 JNI 库和图形环境，不能拿 x64 DLL 或 x64 回执替代。当轮未找到 macOS x64 与 Linux ARM64 的对应图形验收环境，5.2 当时未勾选。

### 用户实测确认

用户确认已在本地完成并通过任务 5.2 的实播与桌面回归，覆盖此前待验的 Windows ARM64、macOS x64 和 Linux ARM64。据此将 5.2 标为完成。

此结论来自用户实测报告。用户未附此次实测日志，未提供可核对的对应制品摘要和执行命令；本轮未独立复验。上方仍保留此前各次验收及环境核对的原始结论。
