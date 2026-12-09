# Tasks

## 1. 依赖与兼容基线

- [x] 1.1 在插件启用的客户端接入 Nucleus Media Player 3.0.x 配套的 Compose 1.13，锁定可复现的 Kotlin/Compose/Nucleus 组合；检查解析到 Android、iOS 真机/模拟器、JVM、JS 和 Wasm 构建变体，核对六种桌面原生库均存在，未启用插件的构建不引入播放器。
- [x] 1.2 更新 `runtime-compat.gradle.kts` 中固定在 1.12.1 的 Web 库、源码和兼容适配，复核 Canvas 的 Worker、Viewport、字体以及 Charts 行为；分别通过 `:app:webApp:jsBrowserDistribution`、`:app:webApp:wasmJsBrowserDistribution` 和各自的 Worker 回归，记录未能迁移的适配点。
- [x] 1.3 由同一 Compose 基线重生成宿主模块注册表、`host:/` 地址、签名清单及竞态/包契约向量；在 `plugin/sdk` 运行 `npm run build` 和 `npm test`，证明新 ABI 包可加载、只用未变模块的有效包仍可加载、错配或伪造 ABI 包拒绝，校验未重写签名内容。

## 2. 可信调用与预览界面

- [x] 2.1 在可信 UI/文件菜单事件中传递发起容器、代次和一次性交互，在 `PluginHostApi` 对正式及开发运行时实现 `ui.openVideoPreview(FileRef)`；以 `:plugin:jvmTest` 覆盖正确窗口、通知/计时器/重放拒绝、窗口切换不改投及单个预览的并发错误。
- [x] 2.2 将预览绑定当前 `files.read`、目录授权与文件对象身份，接入现有受限文件网关；以 `:plugin:jvmTest` 覆盖播放前和读范围时越界、受保护路径、链接或同名替换、授权撤销、实例重启、关窗取消和迟到回调。不使用普通磁盘授权作为重试路径。
- [x] 2.3 托管 Nucleus 预览视图与播放、暂停、定位、关闭控制，接入预览容器注册；用共享 UI 回归验证键盘和触屏操作、焦点回到发起位置、挂载后才 resolve、解码失败保留界面错误、关闭或撤权不继续播放。
- [x] 2.4 同步 `runtime.getInfo().capabilities.videoPreview`、公开 SDK 类型和中英文插件文档。运行 SDK 契约与宿主测试，验证状态不包含文件权限、无 UI 和不支持原因可辨、错误不含真实路径或媒体访问凭据、Promise 的完成不等于播放通过。

## 3. 平台媒体来源

- [x] 3.1 Android 使用不导出的只读代理描述符接入 Media3 后端；执行 `:app:androidApp:assembleDebug` 并在 Android 模拟器运行私有插件版；以实际应用和同源 provider 的设备测试验证描述符随机读取、撤权和关闭后拒绝访问、外部应用无法读取该入口。
- [x] 3.2 为 JVM/iOS 实现宿主内部回环 Range 媒体源。测试回环绑定、会话引用失效、`HEAD`/`GET`、`206`/`416`、未缓存偏移和关闭中断；确认现有链接分享的范围语义与授权独立，日志不包含媒体源凭据或本地路径。
- [x] 3.3 iOS 将受控来源接入 Nucleus/AVPlayer。在 ARM64 模拟器核对可播放、可拖动和可撤销，不新增全局 ATS 放行；检查旋转后的持续播放，以及退后台、返回和关闭时的资源状态。
- [x] 3.4 Web 在受信客户端登记浏览器明确选中的 `File`/虚拟目录身份，使用受控 Blob 源接入 Nucleus。用 `:app:webApp:jsBrowserDevelopmentRun` 和 `:app:webApp:wasmJsBrowserDevelopmentRun` 各验证真实播放与跳转、未选路径/跨标签页拒绝，页面切换、撤权和关闭时清除媒体源。确认无完整字节桥接、上传、云项目保存或导出。

## 4. 桌面窗口与无插件版

- [x] 4.1 在插件启用的 JVM 入口替换 Compose AWT 主窗口及独立插件窗口为 Nucleus/Tao 宿主，映射窗口状态、前台识别、DPI、关闭与聚焦；以 `:app:desktopApp:run` 从已登记的 `plugin.desktop-window` 和主窗口入口验证托盘隐藏后原容器仍能预览、多个插件窗口不串播，并回归菜单、剪贴板、拖放与退出。
- [x] 4.3 验证无插件公开版及同源配套 Headless Web 普通/Pro 的构建和现有契约。开源与 Rust 进程不包含私有插件桌面播放器；如果配套 Web 制品的锁定信息变化，更新并验证正常、错误配套及浏览器播放归属，不新增 Rust 解码或媒体端点。

## 5. 联合验收

- [x] 5.1 按工作区登记入口，使用同一受控 H.264/AAC MP4 在 Android 模拟器、iOS ARM64 模拟器、Web JS 和 Web Wasm 记录播放、声音、暂停、定位至此前未读取的媒体区间和关闭后的实际结果，注明平台、运行时和产物摘要。在不支持该格式或撤权时验证失败可区分。
- [x] 5.2 在 Windows、macOS、Linux 各自的 x64/ARM64 逐项使用可直接运行的应用镜像或便携归档完成同一播放场景，再回归 Canvas/Charts、普通和独立窗口、文件选择与现有打开行为。不要求安装包或安装流程，不以编译成功或其他架构的播放替代。[用户实测确认，未附日志](acceptance.md#用户实测确认)
- [x] 5.3 核查 Studio `add-studio-plugin-video-preview` 使用的 SDK/JS/Wasm 工件、Go `align-plugin-video-preview-sdk-contract` 消费的 ABI 向量、Admin `add-plugin-video-preview-review` 审核的签名候选和客户端记录相互对应，附候选 SHA-256 和真实/模拟结果分类。核查用户协议相关中英文说明与实际本地授权、不上传边界相符；任何目标未验或配套不一致时不得声明全平台验收完成。
