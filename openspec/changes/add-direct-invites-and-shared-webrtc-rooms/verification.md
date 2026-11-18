# 验收记录

验收记录覆盖 2026-11-18 至 2026-11-19。所有账号、邀请码及文件夹具均使用测试数据，记录仅保留脱敏结果。

## 直连邀请

| 设备与入口 | 已观察到的结果 | 待验证项 |
| --- | --- | --- |
| 本机 Fedora，Temurin/Corretto 17，JVM 设备会话 | `:core:jvmTest` 中的 `DirectInviteFileTransferJvmTest` 通过 IPv4、IPv6、同次应答重试和双邀请并行。读取已授权文件并比对 SHA-256，拒绝越权路径，两端连接退出后清空。另通过迟到候选丢弃的控制器用例。 | 独立原生进程与移动端配对。 |
| Mac mini arm64，隔离源码副本 `FolderSpan-direct-verify.jviqJs` | `DirectInviteFileTransferJvmTest` 四例通过。 | 独立桌面端与其他平台的配对。 |
| Windows 10 x86_64，隔离副本 `FolderSpan-direct-verify-517b8e36/direct-jvm` | Gradle 配置遇到本机原生内存不足。使用在 macOS 编译的测试类和 Windows x86_64 原生 JAR，在 Windows Temurin 17 执行 JUnit，四例通过。另用两个独立 JVM 进程从 `127.0.0.1:12086` 完成签发、一次提交邀请码、设备认证、1 MiB 文件 SHA-256 校验和对端会话释放。 | Windows 本机构建、桌面应用界面和 ICE 选中路径统计。 |
| Fedora，Android 15 独立模拟器 `emulator-5556` | `:app:androidApp:assembleDebug` 构建并安装。Android 发码经本机端口转发给 JS。无可用媒体路径时，JS 在 TLS 和应答完成后明确提示 ICE 失败。配置局域网 STUN 后，一次粘贴完成设备会话认证。JS 本地统计选中 UDP `srflx ↔ srflx`，接收的 49 字节合成文件与源文件 SHA-256 一致。另在干净 Android 15 模拟器中，用 `adb reverse` 的 `127.0.0.1:12041` 连接独立 JVM 签发端，取得设备认证并成功执行 `RootPaths`、`ListPath`。 | Android 接收方向文件 SHA-256 和 ICE 选中路径统计。Android 已显示远端 1 MiB 文件，默认远端打开下载被应用缓存保护拦截。 |
| Mac mini arm64，iOS 27.2 隔离模拟器 | `:core:compileKotlinIosSimulatorArm64` 以及 `xcodebuild -workspace app/iosApp/iosApp.xcworkspace -scheme iosApp` 成功。签发端从 `127.0.0.1:12040` 提供固定证书的设备 TLS，邀请码指纹与监听证书一致。连续两次 TLS 对端断开后仍保持监听，Mac JVM 随后使用邀请码完成设备会话认证，读取 1 MiB 合成文件并核对 SHA-256。反向用 `127.0.0.1:12044` 的 Mac JVM 签发，iOS 一次提交完成设备认证。信令通道关闭后，iOS 保持运行并显示可打开文件的会话，主动断开后签发端观察到释放。 | iOS 接收方向文件哈希及 ICE 选中路径统计。 |
| Fedora，Chrome 中的 Wasm A 和 JS B，各自的 FolderSpanHeadless | `12040` 回环设备入口完成一次粘贴、设备会话认证、选中 UDP `host ↔ host`。两端应用日志确认同一合成文件的 49 字节读流结束。重载签发页后，对端 PeerConnection 关闭，旧监听端口释放。 | 浏览器与原生端的正向双角色配对，合成文件哈希及目标切换验收。 |
| Fedora，Chromium 156 与独立 JVM 对端 | JS 和 Wasm 分别接收原生端邀请，原生侧确认设备会话认证，两个浏览器均实测选中 UDP `host ↔ host`。JS 和 Wasm 分别以自己的 FolderSpanHeadless 的 `127.0.0.1:12040` 发码，原生接收端完成设备认证，分别读取 1 MiB 与 49 字节合成文件并核对 SHA-256。 | 与移动端配对的验证范围见对应平台行。 |
| Fedora，Chromium 156 中的 JS A 与 Wasm B，各自的 FolderSpanHeadless | 一次粘贴完成设备认证，Wasm 本地统计选中 UDP `host ↔ host`。打开真实远端文件并确认下载，Wasm 的 DataChannel 收到 56 字节合成正文，SHA-256 与源文件相同。同期接收方的管理 WebSocket 帧中无该文件正文。 | 本次文件正文观察来自接收端。 |

iOS 首次接收在认证完成后因读线程与关闭线程同时使用 OpenSSL 对象崩溃。关闭现在先终止套接字上的阻塞读写，并在最后一个操作退出后释放 OpenSSL 对象。`IosDeviceSessionByteChannelTest` 在 iOS 27.2 模拟器以实际 OpenSSL 和套接字复现阻塞读，关停及重复关闭通过。此次重装构建时模拟器迁移了应用容器路径，持久证书无法从新路径解密。复测仅重新生成了专用模拟器的测试证书。

浏览器文件打开初次失败，原因是文件列表回传对端原始标识。将 WebRTC 文件元数据绑定到当前已认证会话后，私有与公开客户端的 JVM 回归通过，浏览器重新读出了合成文件。公开客户端使用 `-PincludeProMain=false` 独立验证。

实际断开触发的 `RTCErrorEvent` 会被当前 WebRTC 依赖误转成 `ErrorEvent`，导致 Wasm 崩溃。修复后，本机重新构建 Wasm 开发版，并在两仓通过 JS 与 Wasm 编译。新版 Wasm 的文件哈希复验见上表，错误事件的完整浏览器复验待补。

本机独立 Linux 网络命名空间运行现有 `scripts/verify_webrtc_network_lab.py`。`turn-udp`、`turn-udp-cancel` 验证仅可用 TURN 时，房间传输选中 UDP relay 且设备 RPC 与文件 SHA-256 通过。`no-path` 按预期终止，三组均清理了测试进程。

另用两个独立 JVM 进程运行正式的直连协调器和设备协议。入口关闭与固定证书指纹错误均返回接触阶段失败，无设备会话。两端先完成文件读取并校验 1 MiB 合成文件的 SHA-256，随后在独立 Linux 网络命名空间切断媒体路径，两端会话均释放。在 `turn-udp` 的同一隔离网段和 coturn 进程里，直连邀请在设备 TLS 可达的情况下返回 ICE 阶段失败，未建立设备会话。随后原有房间用例实测选中 IPv4 UDP relay，设备 RPC 与相同文件的 SHA-256 通过。测试进程退出。直连外部对端夹具通过临时 Gradle 初始化脚本注入，房间对照使用 `-PwebrtcInterop`。

本机对 JVM Headless 与 FolderSpanHeadless `9ba7fe8` 运行同一份管理 WebSocket 和设备 TLS 夹具。两宿主均宣告直连邀请版本 1，证书提取结果匹配公钥，固定指纹协商 `folderspan/1`，错误指纹被拒绝。另一登录会话不能关闭原会话的握手连接。登出会关闭已拨通的连接，管理连接关闭时正在等待 TLS 响应的拨号也会释放，新管理会话可正常请求。JVM 桥回归还验证了不受信网关拒绝、旧页面轮询拒绝和取消后的资源释放。Wasm 页面通过切换目标登出 JVM 并登录旧版 Rust 预览宿主，跨网管理明确提示更新 Runtime。

## 官方房间

- 后端开发机的隔离 MySQL 通过个人房间迁移与并发首登、成员审批代次、注销写入屏障验证。两个 WebRTC 实例和隔离 Redis 通过跨实例席位、复合设备身份、漏通知撤权、房间删除及旧信令协议拒绝验证。执行过变更 Go 模块的 `go vet ./...` 和 `go test ./... -race -cover`。
- 后台注销相关 PHPUnit 通过 38 项。私有客户端和 Pro 的 MockEngine 回归覆盖房主导出、当前成员配置、凭据原值、过期会话与网关检查。公开客户端完成公共模型、界面与协议资源同步，文档站完成类型检查、双语构建及 i18n 检查。
- 在专用后端开发机的 `/tmp/folderspan-roomlab-Ckzw7Pbu` 启动独立 MySQL、Redis、用户登录、WebRTC RPC、两个 WebRTC API 和 Traefik。网关仅监听 `127.0.0.1:18437`，经 SSH 转发和独立测试证书访问。三账号四设备用真实登录及签名请求通过 ForwardAuth，未登录请求返回 401。可在该目录查看脱敏的 `backend-signed-receipt.json` 和 `pause-expiry-receipt.json`。
- 从旧库数据开始迁移。测试账号的三个自建房间满额后仍取得唯一的个人房间，原自建房间 ID 保留，TURN 原值仅从房主详情和获批连接配置返回。待审、重复申请、未经授权的审批、协议 v1 拒绝、获批账号的两设备加入、全局满员、三个账号使用同一设备号的定向信令与撤权均通过实际 HTTPS/WSS。
- 客户端补充 `OfficialWebRtcDeviceSessionJvmTest`，在真实 DTLS/SCTP DataChannel 上用相同设备号、不同账号的两个复合身份执行设备认证。另一账号首次出现时拿不到第一个账号的令牌或文件授权，且不会消费原批准。独立审批后，两端只能读取各自授权的文件，撤销其中一台的权限时另一台仍能读取。私有和公开客户端分别运行该用例、`OfficialWebRtcIdentityTest` 和 `DeviceSessionBootstrapAuthorizationRegistryTest`，各通过 10 项。定向转发和房间成员资格由前述真实网关回归覆盖。
- 本机 Fedora 的 Pro JVM 客户端通过同一个独立 TLS 网关，使用实际登录服务、请求签名插件和官方房间适配器完成登录、列房、读取房主详情、房间码编码与解码、Ktor WebSocket v2 入房。解码结果不含登录令牌或请求签名头。隔离测试命令为 `./gradlew --no-daemon :proMain:jvmTest --tests '*RoomlabGatewayNativeTest'`，测试源码通过临时 Gradle 初始化脚本注入。
- 本机 Fedora 的 JS 与 Wasm 开发制品通过 Chromium 156 和两个独立的 JVM Runtime 管理会话连接隔离网关。JS 房主用真实账号登录、进入历史自建房间并导出房间码。对页面复制的实际房间码解码，未发现登录令牌或签名字段。Wasm 使用另一账号真实登录，一次粘贴查到上次移除的状态，重新申请后进入待审。JS 房主批准请求返回 200，Wasm 刷新为已批准并通过受保护的 Runtime 桥入房。同账号另一个 JVM 客户端使用不同设备号登录，v2 入房响应同时列出已在线的 Wasm 设备。对应定向命令为 `./gradlew --no-daemon :proMain:jvmTest --tests '*RoomlabGatewaySecondDeviceTest'`，测试通过临时 Gradle 初始化脚本注入。
- JS 房主可切换自建房间与个人房间，个人房间只提供编辑。Wasm 成员主动退出后，自建房间从列表移除，重新导入显示已退出。重新申请并被拒绝后，申请状态显示房主拒绝，房主待办恢复空态。核对了两套语言资源与主要操作的可访问名称。联调发现关闭申请弹窗会取消官方列表刷新并留下进度指示，修正后在 Wasm 人为延迟列表请求，确认关窗后列表仍刷新成功。私有和公开客户端 `WebRtcRoomStateTest` 各通过 14 项，公开客户端共享 UI 编译通过。
- 演练在隔离网关暂停导出、申请和审批。存续的 WSS 和连接配置仍可用，个人房间仍受保护。随后使用隔离库的生命周期夹具设置 4 秒冷静期截止，写入在冷静期被拒绝，截止后约 3.2 秒完成清退。后台使用实际 WebRTC 域清理代码及 MySQL 事务清理七条记录，重复执行结果一致，其他房间与成员数据保留。迟到审批返回 `401 user.account_deletion.expired`。这一用例从预置生命周期和交接状态开始，完整跨域注销申请流程仍待验收。

- 在同一独立网关接入正式用户 API、用户 RPC 以及九域协调拓扑，新增服务仅使用独立 MySQL、Redis、MongoDB 和 PostgreSQL。头像 OSS 启动检查使用回环的只读桶元数据夹具。用已参与房间联调的测试成员账号真实登录，带设备信息的签名资格请求返回 200 并可申请，随后本人密码复核与签名申请返回 200。MySQL 的受理代次为 6，记录了 Agent、消息、订单、支付、插件、举报、设置、用户和 WebRTC 共九域的同代确认。脱敏结果位于独立环境的 `deletion/gateway-apply-receipt.json`。真实冷静期截止为 2026-11-19 23:59:15（北京时间，服务端微秒值保存在脱敏记录），到期后的交接与完整后台清理待验收。
