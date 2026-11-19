# 验收记录

验收记录覆盖 2026-11-18 至 2026-11-19。所有账号、邀请码及文件夹具均使用测试数据，记录仅保留脱敏结果。

## 直连邀请

| 设备与入口 | 已观察到的结果 | 待验证项 |
| --- | --- | --- |
| 本机 Fedora，Corretto 17，两个独立 JVM 进程 | `:core:jvmTest` 中的 `DirectInviteFileTransferJvmTest` 通过 IPv4、IPv6、同次应答重试、双邀请并行及越权拒绝。独立进程各承担一个角色，接收端提交一次邀请码，完成 Device Session 认证和 1 MiB 文件 SHA-256 校验，签发端记录会话释放。 | 此次独立进程的 ICE 选中路径未知。 |
| Mac mini arm64，Mac JVM 与 iOS 模拟器 | `FolderSpan-direct-verify.jviqJs` 中的 `DirectInviteFileTransferJvmTest` 四例通过。独立 Mac JVM 与 iOS 分别交换签发和接收角色，入口、认证、文件与关闭结果见 iOS 行。 | Mac JVM 的 ICE 选中路径未知。 |
| Windows 10 x86_64，隔离副本 `FolderSpan-direct-verify-517b8e36/direct-jvm` | Gradle 配置遇到本机原生内存不足。使用在 macOS 编译的测试类和 Windows x86_64 原生 JAR，在 Windows Temurin 17 执行 JUnit，四例通过。另用两个独立 JVM 进程从 `127.0.0.1:12086` 完成签发、一次提交邀请码、设备认证、1 MiB 文件 SHA-256 校验和对端会话释放。 | Windows 本机构建和桌面应用界面待验证，ICE 选中路径未知。 |
| Fedora，Android 15 独立模拟器（接收端 `FolderSpanDirectFresh`） | Android 签发经本机端口转发给 JS。无可用媒体路径时，JS 在 TLS 和应答完成后报告 ICE 失败。配置局域网 STUN 后，JS 一次粘贴完成认证，本地统计选中 UDP `srflx ↔ srflx`，49 字节合成文件的 SHA-256 与源文件一致。接收方向在 `2c9f8e2a` 运行 `./gradlew --no-daemon :app:androidApp:assembleDebug` 并安装，使用 `adb reverse` 的 `127.0.0.1:12043` 一次粘贴连接独立 JVM 签发端。签发端确认 Device Session 认证。将下载目录设为 `Download/FolderSpanDirectTest` 后，实际下载 1,048,576 字节，两端的 SHA-256 均为 `042d84d3772b8cc9080a8f388c428c11d88f8566e5a38fda322fc8ea33492cfc`。验证后停止签发进程，模拟器退出后转发释放。 | Android 接收时的 ICE 选中路径未知。默认应用缓存目录仍会拦截远端文件下载。 |
| Mac mini arm64，iOS 27.2 隔离模拟器 | `:core:compileKotlinIosSimulatorArm64` 以及 `xcodebuild -workspace app/iosApp/iosApp.xcworkspace -scheme iosApp` 成功。iOS 从 `127.0.0.1:12040` 签发，码内指纹与监听证书一致。连续两次 TLS 对端断开后仍保持监听，Mac JVM 一次提交完成设备认证，读取 1 MiB 合成文件并核对 SHA-256。反向用 `127.0.0.1:12044` 的 Mac JVM 签发，iOS 一次提交，签发端记录到设备协议的 `Connect status=0` 和会话认证。信令通道关闭后，iOS 仍可访问该会话。主动断开后签发端记录到会话释放。 | iOS 接收方向无文件哈希，两个方向的 ICE 选中路径未知。 |
| Fedora，Chrome 中的 Wasm A 和 JS B，各自的 FolderSpanHeadless | `12040` 回环设备入口完成一次粘贴、设备会话认证、选中 UDP `host ↔ host`。两端应用日志确认同一合成文件的 49 字节读流结束。重载签发页后，对端 PeerConnection 关闭，旧监听端口释放。 | 此方向未记录文件哈希。反向的文件哈希见 JS A 与 Wasm B 的配对。 |
| Fedora，Chromium 156 与独立 JVM 对端 | JS 和 Wasm 分别接收原生端邀请，原生侧确认设备会话认证，两个浏览器均实测选中 UDP `host ↔ host`。JS 和 Wasm 分别以自己的 FolderSpanHeadless 的 `127.0.0.1:12040` 发码，原生接收端完成设备认证，分别读取 1 MiB 与 49 字节合成文件并核对 SHA-256。 | 与移动端配对的验证范围见对应平台行。 |
| Fedora，Chromium 156 中的 JS A 与 Wasm B，各自的 FolderSpanHeadless | 一次粘贴完成设备认证，Wasm 本地统计选中 UDP `host ↔ host`。打开真实远端文件并确认下载，Wasm 的 DataChannel 收到 56 字节合成正文，SHA-256 与源文件相同。同期接收方的管理 WebSocket 帧中无该文件正文。 | 本次文件正文观察来自接收端。 |

iOS 首次接收在认证完成后因读线程与关闭线程同时使用 OpenSSL 对象崩溃。关闭现在先终止套接字上的阻塞读写，并在最后一个操作退出后释放 OpenSSL 对象。`IosDeviceSessionByteChannelTest` 在 iOS 27.2 模拟器以实际 OpenSSL 和套接字复现阻塞读，关停及重复关闭通过。重装后的证书复测观察到应用容器路径变化，且模拟器包的 Keychain 访问返回 `-34018`。该包回退到进程内设备 ID，随后证书存储验证失败。重新生成测试证书后通过双角色握手。正常签名的 iOS 真机重启和升级后的证书持久性尚未验证。

浏览器文件打开初次失败，原因是文件列表回传对端原始标识。将 WebRTC 文件元数据绑定到当前已认证会话后，私有与公开客户端的 JVM 回归通过，浏览器重新读出了合成文件。公开客户端使用 `-PincludeProMain=false` 独立验证。

实际断开触发的 `RTCErrorEvent` 曾被 WebRTC 依赖误转成 `ErrorEvent`，导致 Wasm 崩溃。修复后分别通过私有和公开客户端的 JS、Wasm 编译。本机在 `2c9f8e2a` 运行 `./gradlew --no-daemon :app:webApp:wasmJsBrowserDevelopmentWebpack`。经 SHA-256 确认 Rust Runtime 提供的是该次构建的 JS 与 Wasm 制品。Chromium 中一次粘贴连接 JVM 签发端，Device Session 认证后向已打开的 DataChannel 派发 `RTCErrorEvent`。通道关闭，JVM 签发端记录会话释放，页面仍可操作，未观察到未处理的异常。

本机独立 Linux 网络命名空间运行现有 `scripts/verify_webrtc_network_lab.py`。`turn-udp`、`turn-udp-cancel` 验证仅可用 TURN 时，房间传输选中 UDP relay 且设备 RPC 与文件 SHA-256 通过。`no-path` 按预期终止，三组均清理了测试进程。

另用两个独立 JVM 进程运行正式的直连协调器和设备协议。入口关闭与固定证书指纹错误均返回接触阶段失败，无设备会话。两端先完成文件读取并校验 1 MiB 合成文件的 SHA-256，随后在独立 Linux 网络命名空间切断媒体路径，两端会话均释放。在 `turn-udp` 的同一隔离网段和 coturn 进程里，直连邀请在设备 TLS 可达的情况下返回 ICE 阶段失败，未建立设备会话。随后原有房间用例实测选中 IPv4 UDP relay，设备 RPC 与相同文件的 SHA-256 通过。测试进程退出。直连外部对端夹具通过临时 Gradle 初始化脚本注入，房间对照使用 `-PwebrtcInterop`。

本机对 JVM Headless 与 FolderSpanHeadless `9ba7fe8` 运行同一份管理 WebSocket 和设备 TLS 夹具。两宿主均宣告直连邀请版本 1，证书提取结果匹配公钥，固定指纹协商 `folderspan/1`，错误指纹被拒绝。另一登录会话不能关闭原会话的握手连接。登出会关闭已拨通的连接，管理连接关闭时正在等待 TLS 响应的拨号也会释放，新管理会话可正常请求。JVM 桥回归还验证了不受信网关拒绝、旧页面轮询拒绝和取消后的资源释放。Wasm 页面通过切换目标登出 JVM 并登录旧版 Rust 预览宿主，跨网管理明确提示更新 Runtime。

## 官方房间

- 后端开发机的隔离 MySQL 通过个人房间迁移与并发首登、成员审批代次、注销写入屏障验证。两个 WebRTC 实例和隔离 Redis 通过跨实例席位、复合设备身份、漏通知撤权、房间删除及旧信令协议拒绝验证。执行过变更 Go 模块的 `go vet ./...` 和 `go test ./... -race -cover`。
- 后台注销相关 PHPUnit 通过 38 项。私有客户端和 Pro 的 MockEngine 回归覆盖房主导出、当前成员配置、凭据原值、过期会话与网关检查。公开客户端完成公共模型、界面与协议资源同步，文档站完成类型检查、双语构建及 i18n 检查。
- 在专用后端开发机的 `/tmp/folderspan-roomlab-Ckzw7Pbu` 启动独立 MySQL、Redis、用户登录、WebRTC RPC、两个 WebRTC API 和 Traefik。网关仅监听 `127.0.0.1:18437`，经 SSH 转发和独立测试证书访问。三账号四设备用真实登录及签名请求通过 ForwardAuth，未登录请求返回 401。可在该目录查看脱敏的 `backend-signed-receipt.json` 和 `pause-expiry-receipt.json`。
- 从旧库数据开始迁移。测试账号的三个自建房间满额后仍取得唯一的个人房间，原自建房间 ID 保留，TURN 原值仅从房主详情和获批连接配置返回。待审、重复申请、未经授权的审批、协议 v1 拒绝、获批账号的两设备加入、全局满员、三个账号使用同一设备号的定向信令与撤权均通过实际 HTTPS/WSS。第三账号用同一房间标识另行申请，经房主批准并有空位后加入。
- 客户端补充 `OfficialWebRtcDeviceSessionJvmTest`，在真实 DTLS/SCTP DataChannel 上用相同设备号、不同账号的两个复合身份执行设备认证。另一账号首次出现时拿不到第一个账号的令牌或文件授权，且不会消费原批准。独立审批后，两端只能读取各自授权的文件，撤销其中一台的权限时另一台仍能读取。私有和公开客户端分别运行该用例、`OfficialWebRtcIdentityTest` 和 `DeviceSessionBootstrapAuthorizationRegistryTest`，各通过 10 项。定向转发和房间成员资格由前述真实网关回归覆盖。
- 本机 Fedora 的 Pro JVM 客户端通过同一个独立 TLS 网关，使用实际登录服务、请求签名插件和官方房间适配器完成登录、列房、读取房主详情、房间码编码与解码、Ktor WebSocket v2 入房。解码结果不含登录令牌或请求签名头。隔离测试命令为 `./gradlew --no-daemon :proMain:jvmTest --tests '*RoomlabGatewayNativeTest'`，测试源码通过临时 Gradle 初始化脚本注入。
- 本机 Fedora 的 JS 与 Wasm 开发制品通过 Chromium 156 和两个独立的 JVM Runtime 管理会话连接隔离网关。JS 房主用真实账号登录、进入历史自建房间并导出房间码。对页面复制的实际房间码解码，未发现登录令牌或签名字段。Wasm 使用另一账号真实登录，一次粘贴查到上次移除的状态，重新申请后进入待审。JS 房主批准请求返回 200，Wasm 刷新为已批准并通过受保护的 Runtime 桥入房。同账号另一个 JVM 客户端使用不同设备号登录，v2 入房响应同时列出已在线的 Wasm 设备。对应定向命令为 `./gradlew --no-daemon :proMain:jvmTest --tests '*RoomlabGatewaySecondDeviceTest'`，测试通过临时 Gradle 初始化脚本注入。
- JS 房主可切换自建房间与个人房间，个人房间只提供编辑。Wasm 成员主动退出后，自建房间从列表移除，重新导入显示已退出。重新申请并被拒绝后，申请状态显示房主拒绝，房主待办恢复空态。核对了两套语言资源与主要操作的可访问名称。联调发现关闭申请弹窗会取消官方列表刷新并留下进度指示，修正后在 Wasm 人为延迟列表请求，确认关窗后列表仍刷新成功。私有和公开客户端 `WebRtcRoomStateTest` 各通过 14 项，公开客户端共享 UI 编译通过。
- 演练在隔离网关暂停导出、申请和审批。存续的 WSS 和连接配置仍可用，个人房间仍受保护。随后使用隔离库的生命周期夹具设置冷静期截止，写入在冷静期被拒绝，截止后在线账号被清退。后台使用实际 WebRTC 域清理代码及 MySQL 事务清理七条记录，重复执行结果一致，其他房间与成员数据保留。迟到审批返回 `401 user.account_deletion.expired`。完整的真实申请、交接与后台清理见下两项。
- 在同一独立网关接入实际用户 API、用户 RPC 和九域协调服务，使用独立 MySQL、Redis、MongoDB 和 PostgreSQL。头像 OSS 的启动检查使用只读桶元数据夹具。已参与房间联调的测试成员用本人密码确认和签名请求提交注销，MySQL 记录了九域同代受理。默认冷静期的截止时间按原值保留，脱敏结果见 `deletion/gateway-apply-receipt.json`。
- 另建一个合成账号，通过隔离用户 RPC 的 Go overlay 仅把该账号的冷静期设为 18 秒。该账号实际登录、获批入房、经本人密码复核提交注销。九域确认受理，冷静期写入返回拒绝，到期从 WSS 清退。九域确认终止后，MySQL 进入 `pending_deletion` 并设置 `handoff_ready_at`，其他房主与其连接仍可用。脱敏结果见隔离环境的 `deletion/short-fixture/gateway-receipt.json`。验收结束后恢复原用户 RPC。
- 本机在 PHP 8.4 容器运行 FolderSpanAdmin 的实际后台执行类，以临时 SQLite 保存管理员和队列，使用本地对象存储夹具，并经 SSH 连接前述隔离数据库和 Redis。后台领取九域交接，执行 16 个 Laravel 队列作业，写入 11 条完成记录，申请进入 `completed`，账号生命周期进入 `deleted`。校验本人账号、本人房间及相关申请、本人在他人房间的成员关系均已移除，其他房主的房间及成员关系保留。脱敏结果为 `admin-receipt.json`。


## 无入站端口的邀请和 TURN

- Fedora 使用 Corretto 17 启动两个独立 JVM 客户端，各处于不同网络命名空间及出站 NAT 后面。两侧没有入站端口映射，外侧防火墙阻断两侧的直接转发。两端通过 SSH 回环接入专用后端开发机的真实 Go 握手处理器与独立 Redis。发码端把设备地址留空，接收端提交一次邀请。未配置 TURN 的对照组完成握手后返回 ICE 失败，未建立设备会话。
- 同一拓扑配置可达的 coturn 4.18.0，未配置 STUN。双方完成 Device Session 认证，实际传输 1,048,576 字节，SHA-256 两端均为 `042d84d3772b8cc9080a8f388c428c11d88f8566e5a38fda322fc8ea33492cfc`。直连转发被阻断，coturn 记录双端分配及中继转发 1,111,264 字节。接收端断开后签发端确认会话已退出，TURN 分配回落到零。转发统计来自 coturn，此次未采集两端 ICE 选中对统计。
- 后端在专用开发机使用临时 Redis 运行 `go test ./... -race -cover` 及 `go vet ./...`。两个实例通过一次性认领、错误令牌拒绝、重复登记拒绝、双向密文转交及对端退出后的清理。本次变更的 WebRTC API 业务包覆盖率为 83.2%。注销规则登记静态校验通过，匿名握手无新增账号数据。
- 另在后端开发机启用隔离 Traefik、用户 API 和新版 WebRTC API。使用独立 TLS 证书验证公开邀请的 WSS 升级、ForwardAuth、网关内部身份检查及双向密文转发。官方房间匿名访问返回 401，绕过网关的请求被拒绝。脱敏结果位于 `/tmp/invite-gateway-proof.RI1rYUhb/receipt.json`。
- 普通版在私有客户端与 FolderSpanPublic 验证直连邀请、房间码及协议相关 JVM 测试，并编译共享 JS 与 Wasm。中英文教程与软件功能协议同步，文档站双语检查通过。


## 自托管信令与临时设备 ID

- 在专用后端开发机运行 WebRTC API 的 `go vet ./...` 和 `go test ./... -race -cover`。自托管复用包覆盖率 88.9%，独立命令覆盖率 87%，官方 WebRTC 包 83.1%。实测无 Redis 的独立信令有并发配对、交错密文转发、错误与重复认领拒绝以及一组关闭不影响另一组。过期检查与断开后内存表删除的回归测试通过。原有两个实例的 Redis 配对回归继续通过。
- 在后端开发机运行真正的 `invite-signal` TLS 二进制。本机用自建证书信任，仅经专用 SSH 转发接入该 WSS，两个 JVM 端点处于无入站端口的独立 NAT 后。发码方生成 48 字符临时 ID，接收方以该 ID 找到签名验证通过的设备名称。确认前没有建立 Device Session。点击动作放行后，经 TURN 成功传输了 1 MiB，SHA-256 为 `042d84d3772b8cc9080a8f388c428c11d88f8566e5a38fda322fc8ea33492cfc`，双方释放会话。另一轮在确认前关闭签发端，接收端撤销预览并退出，没有建立文件会话。
- 实测服务启动后未生成数据库或连接数据文件，应用日志文件为 0 字节。独立命令不使用账号、Redis 或日志服务。官方网关分支未部署。两仓普通版 JVM 定向回归、共享 UI JS 与 Wasm 编译通过。产品说明、中英软件功能告知及文档站双语校验通过。
