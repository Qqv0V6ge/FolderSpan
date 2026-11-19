# Device Session over WebRTC

## 目标

WebRTC 只承担 Device Session 的字节载体职责。文件、路径、书签、消息、复制与 FSAR 不再拥有 WebRTC 专用 RPC、分块或重传协议；认证完成后，它们与 TLS 连接使用同一组 Session 客户端和服务端分发器。

这是开发阶段的一次性协议切换，不提供旧 `control`、`payload`、`file:*` DataChannel 或 token-per-call RPC 的兼容回退。

## 建连与认证

1. 发起方通过 WebSocket 或 HTTP 信令发送带 `connectionAttemptId` 的连接请求。
2. 目标端完成手动、自动、账号设备或受限分享审批后，在内存中签发短时一次性启动授权。授权绑定发起设备、目标设备、连接尝试、角色和可选分享路径范围。
3. Offer 发起方创建唯一的 `folderspan-device-session-v1` DataChannel。通道固定为可靠、有序且不设置最大重传次数；应答方拒绝其他标签或重复通道。
4. 发起设备使用信令返回的启动授权执行普通 Session Connect。目标端原子消费授权，验证全部绑定字段后才签发正常 Session token 并建立身份上下文。
5. Connect 成功后才发布 `Connected`，安装公共文件、路径、书签、FSAR 和消息客户端。启动授权不会进入持久化、日志或后续业务 RPC。

同一设备的 TLS 与 WebRTC 会话分别登记 token，关闭单条会话只撤销该会话；设备权限变更、设备撤销仍作用于该设备的全部会话。局域网发现和手动连接复用已连接或正在建立的 TLS 会话；替换连接时，旧连接和心跳的迟到收尾不能清理新连接。

认证失效与操作权限不足分别传播；单个目录的权限拒绝不会退出整个分享。会话关闭按连接错误处理，根目录读取失败保留错误状态，不再当作空目录继续导航。此调整不改变 protobuf 字段、数据库格式或受限分享的路径权限。

## ICE 候选与期限

只接收已批准且 `connectionAttemptId` 匹配的候选。每个 PeerConnection 独立串行应用远端 SDP 和候选；SDP 完成前的候选暂存，描述失败或候选提交终止错误会释放该 peer。入队至提交期间最多保留 64 条、128 KiB，单条候选最多 4 KiB；关闭、替换或取消时取消消费者并清空缓存。旧对象及旧 generation 的异步结果不能修改新连接。

本地候选订阅在设置本地 SDP 前生效。审批等待不启动 ICE 期限；创建 PeerConnection 后最多等待 30 秒打开可靠通道，打开后另有 15 秒完成 Session 认证。ICE 连通或 DataChannel 打开均不能替代认证。

## 一次粘贴的直连邀请

邀请方在「其他」选择访问角色和可选 STUN、TURN 设置。指定设备地址时，接收端通过 TLS 访问设备端口并固定证书。地址留空时，两端主动出站到所选 WSS 信令服务器，可使用自托管的 invite-signal。临时 ID 把随机秘密和发码设备的证书摘要前缀交给对方，客户端在加密握手中验证设备证书及签名并显示设备，点击连接后才开始设备会话。官方账号及房间均非前置条件。

两种握手路径都交换挑战、签名、Offer、Answer 和 ICE 候选。服务端按签发会话、设备身份及 Offer 原子认领。文件通过已经认证的 WebRTC 数据通道传输，直连受阻时允许使用本次邀请码配置的 TURN。信令服务只转交握手密文。通过邀请码分享 TURN 配置时，持码者可解码凭据。

官方房间使用协议版本 2。信令目标在网络上仍以账号 UUID 与原设备标识寻址，客户端用账号和设备派生的内部标识跟踪会话及授权。切换或退出房间只清理该房间的连接。

## 双栈与 TURN 配置

正常 ICE 策略允许全部候选，使用原生优先级选择直连和中继。保留 UDP、IPv4 与 IPv6 候选；IPv6 不通时仍允许 IPv4 检查。服务访问失败不能直接跳过可互达的本地候选。创建 PeerConnection 时的配置降级只代表对象创建成功，不能证明 TURN 可达或认证成功。

既有 TURN 地址字段支持分号分隔的多个 URI，共享既有用户名和密码，密码不裁剪。示例：

```text
turn:relay.example:3478?transport=udp;turn:relay.example:3478?transport=tcp;turns:relay.example:443?transport=tcp
```

IPv6 服务地址写作 `stun:[2001:db8::2]:3478` 或 `turns:[2001:db8::1]:443?transport=tcp`。这些示例使用文档域名/地址，需要替换成实际部署的服务。端口范围为 1—65535，TLS 端点保留证书验证。纯 IPv6 环境需要可通过 IPv6 到达的信令及所需 ICE 服务；默认 STUN 使用 IPv4 字面量，不能作为纯 IPv6 服务保证。未配置 TURN 时只有直连路径，不能声称已启用中继兜底。

JVM/Android 只保留最近一次原生 ICE 服务错误的数字码，最终没有可用路径时附加提示：701 表示服务访问失败，401/403/441 表示认证或访问被拒绝；不保存该事件的地址、URL 或错误原文，也不由 701 推断具体的 TLS 证书根因。历史服务错误不会终止已建立的直连。固定 KMP/iOS/浏览器绑定没有暴露该回调，继续使用通用失败提示，不伪造原生错误。

原生 STUN Binding 错误路径可能只报告 ERROR-CODE 的 Number 部分；本机已观察到响应 401 被回报为 1。缺少 Class 时无法区分 401/501 等错误，保留通用诊断，不能给它补上猜测的百位数。该边界不影响完整错误码的分类，也不改变选中 pair 统计。

## 实际路径与观测方向

链路分类只读取 `transport.selectedCandidatePairId` 指向的候选对，任一侧候选为 relay 即标为中继。缺少明确选择或字段时保留未知，不根据收集到的候选、信令地址或连接成功推测。公开快照只含直连/中继、观测设备及其所见本地/远端地址族、候选协议和观测端 TURN 接入协议，不包含原始地址、SDP 或凭据。

`WebRtcIce` 诊断 RPC 仅查询当前绑定连接，沿用 Session token 校验；受限分享白名单不允许诊断。连接尝试或协商序号不匹配、快照暂缺时返回不可用，不影响合法业务。浏览器本地统计在固定版本绑定中尚未实现；对端回报必须标为 `Remote`，字段方向仍以原生观测端为准。对端的 TURN TCP/TLS 接入不能证明浏览器自身的接入方式。浏览器原型、平台实现与网络测试的实际进度见变更验证记录。

认证前不采样；认证后每代只有一个采样任务，每次本地读取和对端 RPC 各有 2 秒上限，完成后间隔 2 秒再采样。读取失败或权限不足保留未知，不改变认证结果；关闭或开始恢复会取消任务并清空结果，单次 RPC 被取消时同步移除其等待项。

## 短暂失联恢复

仅在会话已经认证、审批仍有效、信令可用、原 PeerConnection 未永久失败且可靠通道仍打开时恢复。首次 offer 发起方创建带 `iceRestart` 的 offer；应答方可通过已有 `ice` 消息的 `ice-restart` code 通知发起方，通知绑定当前 attempt 和原生 ICE ufrag，不新增消息类型。重复通知合并为同一个在途窗口。

恢复保留原授权、Session 运行时和 DataChannel，不再发送 Connect、消费启动授权或创建第二条业务通道。恢复期间状态为 `Connecting`，不作为可用业务连接。远端新 SDP 串行应用后，通过当前已认证 Session 的 PING/PONG 确认可用，再恢复 `Connected` 并重新采样；原生状态可能一直保持 Connected，不要求它再次发送相同事件。服务端探测绑定当前 Session，在探测前后校验授权，授权撤销会关闭载体。开始恢复时清空旧统计，迟到的统计按对象、attempt、generation 和协商序号丢弃。候选依据 SDP 的 ufrag 区分协商轮次，新轮候选可有界暂存，已退役的候选和重启后缺少 ufrag 的候选不混入新轮。

每个窗口最迟 30 秒结束。信令丢失、授权撤销、用户取消、原生 Failed/Closed 或 DataChannel 关闭走终止收尾；之后的新连接重新审批和认证，不复用已经消费的启动授权。既有 Session 或通道自身的终止错误也会结束恢复。本次不增加跨关闭的文件续传或自动重放。

## 字节通道与资源上限

`WebRtcDeviceSessionByteChannel` 隐藏 DataChannel 消息边界，为 Session 提供连续读写：

- 出站每条 DataChannel 消息最多 16 KiB；Session 帧可跨任意消息边界。
- 入站单消息最多 16 KiB，最多排队 512 条、累计 8 MiB；任何超限都会关闭载体。
- `bufferedAmount` 达 4 MiB 后暂停发送，降到 1 MiB 后恢复，30 秒未排空则失败。
- 每个 peer 使用独立 `SupervisorJob`、字节通道和 Session 运行时；DataChannel、PeerConnection、Session 任一关闭都会沿关闭链唤醒挂起读写并释放资源。

Session 自身继续负责全局与单流信用量、并发文件流、RPC 复用、RST/GOAWAY、暂停/恢复/取消终态和不完整目标清理。适配器不再实现第二套确认或缺失区间重传。

## 可选传输负载反馈

同步能力优化在既有认证 Session 上增加可选反馈，TLS 与 WebRTC 共用控制处理。`DeviceSessionConnectResponse` 第 5 个 Proto 字段 `supportsTransferFeedback` 默认 `false`，保留已发布四字段响应；没有该能力的端点不发送新方法，不改变 `folderspan/1` 或帧编码。

新客户端在认证后请求 `SubscribeTransferFeedback`，请求与响应分别明确双方接收意愿，随后通过 `TransferFeedback` 发送会话内递增序号和共用传输状态。状态包含建议并发、块大小、硬上限、活跃请求、繁忙和退避，不携带凭据或文件路径。原分发器先校验授权；受限分享仅增加这两个负载方法，文件访问范围不变。状态方法本身不计为传输活跃，避免反馈引起持续自采样。

每个方向只有一个未完成更新和一个合并信号，发送间隔至少 100 毫秒；活跃时至迟每 2 秒重采样，空闲仅发一次状态变化后等待。缓存按本机实际接收时间保留 5 秒，读取不会重置时间；重复或乱序序号、非法版本和未订阅更新不会成为实时状态，数值受本机及协商上限约束。退避时间随接收后的经过时间递减。关闭连接取消在途更新、采样和接收状态。

普通复制与同步从同一文件客户端读取反馈；缺少实时样本时采用保守并发，既有信用量流控继续生效。原生帧在完整读取时记录本机接收时间，控制帧分片与请求派发沿用该时间。Web 宿主通过既有帧事件附带原接收时间；开帧响应的可选时间头用于保守换算时钟差，包含请求往返延迟，缓存转发不会重新起算 5 秒有效期。旧宿主缺少时间能力时不订阅实时反馈，文件传输继续使用保守策略。会话拥有一个文件预算，普通文件、检查点继续传输、FSAR 批次和宿主中转共同取得许可；两设备先按固定顺序取得双方预算，内部连续流复用已取得的许可。新文件受最新有效建议、繁忙与退避约束，已运行字节仍完全由原有总会话及单流 credit 限制。暂停不消耗信用等待时限，取消与断连释放等待；状态反馈不改变字节停滞时间。实现和真实协议验收范围见验证记录。

## 平台装配

- JVM、Android 与 iOS 可作为 Session 客户端或目标端服务端。
- JS/Wasm 浏览器通过 HTTP 信令作为连接发起方，并使用公共 Session 客户端；浏览器不启动本地设备服务端。
- TLS 仍使用相同的公共 Session 运行时，只在建连阶段选择 TLS 字节通道或 WebRTC 字节通道。

## 验证

核心契约由以下测试覆盖：

- `WebRtcDeviceSessionByteChannelTest`：分片/重组、帧头跨消息、背压、超时、关闭、容量上限和并发读写。
- `DeviceSessionBootstrapAuthorizationRegistryTest`：绑定不匹配、过期、重放和并发原子消费。
- `WebRtcDeviceSessionIntegrationTest`：单 Session DataChannel 上的多文件流与 RPC 并发，以及单流取消不影响会话。
- 既有 Device Session 测试：文件、路径、书签、消息、FSAR、信用量、RST/GOAWAY 与权限错误语义。

常用验证命令：

```bash
./gradlew --no-daemon :core:jvmTest
./gradlew --no-daemon :app:shared:jvmTest
./gradlew --no-daemon :core:compileAndroidMain :core:compileKotlinJs :core:compileKotlinWasmJs
```

iOS 完整构建仍需在 macOS 上通过 Xcode 执行。

### 真实互通入口

复用现有依赖和已安装的 Chrome/Chromium，JVM 测试目标端与浏览器客户端建立真实 DataChannel，完成一次性授权、诊断 RPC、1 MiB 文件 SHA-256 比对，再验证 ICE 重启后同 Session 的 RPC 与文件内容。输出位于 `build/webrtc-interop/`；快照的 `pathSamplePhase=before-restart` 明确表示重启前采样，不能作为切网后的新路径证据。

```bash
python3 -m unittest discover -s scripts -p test_verify_webrtc_interop.py
python3 scripts/verify_webrtc_interop.py --browser-target js --expected-path Direct --expected-protocol Udp
python3 scripts/verify_webrtc_interop.py --browser-target wasmJs --expected-path Direct --expected-protocol Udp
```

若已有 `kotlin-js-store` 锁与项目当前声明不一致，可对本次验证添加 `--keep-existing-lockfiles`。它只排除两个 Yarn 锁写回任务，仍按当前声明编译并运行测试，结束时检查既有锁的 SHA-256 未变；结果记录 `lockStorageSkipped=true`。它不更新依赖或锁文件，也不代表无该参数的构建已经通过。

跨网络测试在两个独立端点运行同一脚本。原生目标端开放测试桥的监听地址/端口，浏览器端使用实际可达 URL；桥只提供隔离测试夹具，不连接生产数据。两端提供一致的环境变量 `FOLDERSPAN_WEBRTC_TEST_STUN_URL`、`FOLDERSPAN_WEBRTC_TEST_TURN_URL`、`FOLDERSPAN_WEBRTC_TEST_TURN_USERNAME`、`FOLDERSPAN_WEBRTC_TEST_TURN_PASSWORD`，不把凭据写进命令参数或证据。以 IPv4 NAT 为例：

```bash
# 原生目标端：替换示例域名，保证另一端能够访问该端口。
python3 scripts/verify_webrtc_interop.py --role native --bind 0.0.0.0 --port 18390 --bridge-url http://test-host.example:18390 --network-scenario ipv4-nat --expected-path Direct --expected-family IPv4 --expected-protocol Udp
# 另一网络的浏览器客户端：
python3 scripts/verify_webrtc_interop.py --role browser --bridge-url http://test-host.example:18390 --network-scenario ipv4-nat --expected-path Direct --expected-family IPv4 --expected-protocol Udp
```

需要两端均使用原生统计时，可将另一端改为 `--role jvm-client`，其余桥地址、场景与路径断言参数保持一致。该入口复用同一认证、RPC、文件和重启校验，不编译浏览器目标。

IPv6 直连时两端改用 `--expected-family IPv6`、IPv6 可达桥（原生监听可用 `--bind ::`），并用防火墙限制为所需路径。中继用 `--expected-path Relay`，同时受控阻断直连；验证 TCP/TLS 接入还须阻断客户端 UDP，并保留该客户端的 TURN 服务接入记录或其他直接证据。`verify_webrtc_interop.py` 不设置正常连接为 relay-only，也不修改网络规则。

默认 `local` 冒烟只能证明本机互通。独立 NAT、局域网 STUN 不可达、跨网络 IPv6、IPv6 黑洞/纯 IPv6、TURN UDP/TCP/TLS、无效 TLS 证书及真实网络切换分别需要对应环境。验收状态与复验条件统一记录在 [范围与限制](../../openspec/changes/archive/2026-10-22-add-webrtc-udp-ipv6-p2p/design.md)，没有对应实际证据的项目保持未验证。

### Linux 隔离网络复验

`scripts/verify_webrtc_network_lab.py` 在新的用户和网络命名空间中创建端点、路由器、NAT、丢包规则及临时 coturn 服务，运行两个真实 JVM PeerConnection 与生产 Session。启动前检查内部网络只有 `lo`，不会改动宿主接口或防火墙；每个场景结束后停止本次创建的进程，才写入成功结果。它需要 Linux 用户命名空间以及已有的 JDK、`ip`、`nft`、`nsenter`、`unshare`、`sysctl`、`openssl`、`tcpdump` 和 coturn 可执行文件，不安装依赖或部署公网服务。

```bash
python3 scripts/verify_webrtc_network_lab.py --turnserver "$TURN_SERVER_BIN" \
  ipv4-nat direct-with-turn lan-stun-unreachable ipv6-only ipv6-blackhole \
  turn-udp turn-udp-cancel turn-tcp turn-invalid-tls turn-invalid-credentials turn-unreachable no-path network-switch
```

`TURN_SERVER_BIN` 指向已有或独立解包的 coturn 可执行文件。输出位于 `build/webrtc-ice-lab/<场景>/`，包含实际 Local/Remote 快照、RPC/文件哈希、两个端点与路由器的接口及防火墙记录、阻断计数和退出状态。临时 TURN 凭据只通过环境及权限为 `0600` 的测试配置传递，不输出到结果。

IPv4 正向场景使用两个独立、由出站流量建立端点无关 UDP 映射的 NAT；它不代表所有 NAT 类型都能打洞。纯 IPv6 场景的端点、信令和 STUN 均走 IPv6；黑洞场景要求两端确有 IPv6 候选且 IPv6 丢弃计数增加。TURN TCP 场景同时检查客户端 UDP 丢弃计数、实际中继快照和 TCP 接入记录，候选对本身仍可报告 UDP。

`turn-udp-cancel` 在已有认证 TURN 会话运行时创建第二个真实原生 Peer，待它取得中继候选后取消并关闭；随后验证原会话 RPC、额外文件哈希及重启。该用例覆盖原生取消/关闭对另一条真实会话的影响，控制器的审批和代际隔离仍由对应回归验证。

`network-switch` 在独立且只允许测试 HTTP 的信令接口保持可达时，实际删除并更换媒体 IPv4 地址，阻断原直连，并短暂阻断 TURN UDP。两个生产控制器收到真实原生失联事件后自动执行一轮 ICE 恢复；允许 TURN 后要求原授权、PeerConnection、DataChannel 与 Session 不变，恢复期统计清空，新协商实际从 Direct 变为 Relay，RPC 与文件哈希通过。然后永久关闭原通道，重新签发授权并创建新通道，再验证业务和取消清理。结果含两个观测端的前后 Local 快照、恢复中状态、协商/offer/认证计数和网络规则；房间审批及信令传输是夹具，未手动注入原生失联事件。

上述 13 个场景证明指定 Linux 网络条件下的真实协议栈行为，不代替运营商网络、其他平台或物理 Wi-Fi 切换样本。TLS 443 的补充入口见下节。自签名证书场景会先确认服务可达且默认信任链拒绝该证书，再要求 WebRTC 无中继候选并有界失败；701 仍只作为通用服务访问错误。初次统计会在 5 秒内等待所要求的字段齐备，缺失字段不会被猜测为期望值。

### 本机 TURN TLS 443 复验

`scripts/verify_webrtc_turn_tls.py` 使用已有的可 root Android 调试模拟器、Linux 隔离 coturn 及生产 Session，额外需要已安装的 `adb`、`/usr/bin/ncat` 和 Python `cryptography`。本轮使用 `emulator-5554`；`5556` 是不能 root 的生产镜像。入口会自动编译测试目标，所有 Gradle 命令均带 `--no-daemon`。

```bash
python3 scripts/verify_webrtc_turn_tls.py --serial emulator-5554 --turnserver "$TURN_SERVER_BIN"
python3 scripts/verify_webrtc_turn_tls.py --serial emulator-5554 --turnserver "$TURN_SERVER_BIN" --invalid-certificate
```

测试包只允许 HTTP 信令与 `turns:localhost:443?transport=tcp`；按该包 UID 阻断全部 UDP 和其他 TCP，并保存丢弃计数。ADB/ncat 透传 TLS 字节，实际服务仍在隔离网络的 443 上。已有私有测试配置或 443 reverse 会导致明确失败，避免覆盖。结束后仅删除本次规则、转发、私有配置和测试私钥，停止测试包及本次进程树，将 adbd 恢复原状态；不修改宿主防火墙、系统 CA 或主应用。

短期测试 CA 仅通过固定 SDK 的公开证书验证回调进入 opt-in 测试工厂；独立 KeyStore / `X509TrustManager` 检查链、有效期及 localhost DNS / 127.0.0.1 IP SAN，原生主机名检查继续生效。有效、错误主机名、过期及不受信证书均有检查；不使用 insecure/no-check。它证明严格受信测试 CA 的本机 TLS 链路，未验证公网 CA 内置根或其他平台的 TLS 组合，生产默认信任库及依赖版本不变。

证据为 `build/webrtc-ice-lab/turn-tls/android-result.json` 与 `turn-tls-invalid/android-result.json`，包含 Android 重启后独立 Local Tls、UDP 阻断、443 分配会话及服务端 TLS 1.3 记录、RPC/文件哈希和清理状态。JVM 端使用 TCP 接入，其 Local/Remote 回报不冒充 Android TLS。负向用例的互通 JUnit 失败是预期拒绝结果，由矩阵明确标注 `expectedSuccess=false`，不会记作连接成功。

### Android 跨端诊断

Android 模拟器可运行同一互通客户端用例；只安装独立测试包，不启动主应用。在一个终端构建并启动 JVM 端：

```bash
./gradlew --no-daemon -PincludeProMain=false -PwebrtcInterop :core:assembleAndroidDeviceTest
python3 scripts/verify_webrtc_interop.py --role native --bridge-url http://127.0.0.1:18419 --bind 127.0.0.1 --port 18419 --expected-path Direct --expected-protocol Udp --keep-existing-lockfiles
```

另一个终端选择实际模拟器序列号，确认端口转发尚未占用后运行。`adb` 需在 PATH；无论测试成功或失败，均执行最后两条收尾命令，只移除本次建立的转发：

```bash
adb -s emulator-5554 install -r -t core/build/outputs/apk/androidTest/core-androidTest.apk
adb -s emulator-5554 reverse --no-rebind tcp:18419 tcp:18419
adb -s emulator-5554 shell am instrument -w -e class com.folderspan.service.webrtc.WebRtcInteropBrowserTest -e webrtcInteropUrl http://127.0.0.1:18419 com.folderspan.core.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5554 shell am force-stop com.folderspan.core.test
adb -s emulator-5554 reverse --remove tcp:18419
```

该测试同时要求 Android 本地统计可用及收到来源为 Remote 的 JVM 回报。默认只使用无 ICE 服务的本地 Direct/UDP 配置；测试包私有目录若存在 `webrtc-interop-config.json`，则读取其中的测试配置，外部网络复验时应与 JVM 端保持一致。测试清单允许 HTTP 夹具桥的明文访问，生产清单及 TURN TLS 证书策略不受影响。

验证 Android 作为诊断服务端时，在第一个终端为 JVM 设置测试专用角色：

```bash
FOLDERSPAN_WEBRTC_INTEROP_NATIVE_CLIENT=1 python3 scripts/verify_webrtc_interop.py --role native --bridge-url http://127.0.0.1:18419 --bind 127.0.0.1 --port 18419 --expected-path Direct --expected-protocol Udp
```

第二个终端沿用上面的安装、转发和收尾命令，将 instrumentation 的 `class` 改为 `com.folderspan.service.webrtc.WebRtcInteropAndroidServerTest`。Android 与 JVM 服务端共用内存数据库、一次性授权及文件夹具；该模式要求 Android 的 Local 快照与 JVM 收到的 Remote 回报一致，只认证一次，ICE 重启后 RPC 和文件哈希仍通过。结果中的 `nativeEndpointRole=client` 指 JVM 的业务角色，快照的观测端仍是 Android。

### 两个 Android 端点

使用已连接且网络互达的两个 Android 端点，脚本构建并安装独立测试 APK，启动本机 HTTP 信令桥并设置各自的临时 reverse。两个 WebRTC 对端均为 Android，RPC/文件不经过宿主桥。模拟器需具有互达的虚拟 Wi-Fi 地址；[Android 模拟器网络说明](https://developer.android.com/studio/run/emulator-networking-interconnect)解释了共享虚拟 Wi-Fi 的连接方式。仅有相同 `10.0.2.15` 以太网地址不能证明跨模拟器互通。

```bash
python3 scripts/verify_webrtc_android_pair.py --server emulator-5554 --client emulator-5556 --expected-path Direct --expected-family IPv4
python3 scripts/verify_webrtc_android_pair.py --server emulator-5556 --client emulator-5554 --expected-path Direct --expected-family IPv4
```

脚本默认没有 STUN/TURN，沿用 `FOLDERSPAN_WEBRTC_TEST_STUN_URL`、`FOLDERSPAN_WEBRTC_TEST_TURN_URL`、`FOLDERSPAN_WEBRTC_TEST_TURN_USERNAME` 和 `FOLDERSPAN_WEBRTC_TEST_TURN_PASSWORD` 环境输入；中继配置使用 `--expected-path Relay`，实际可达条件仍须自行准备。输出位于 `build/webrtc-ice-evidence/android-pair/`，每次覆盖本次日志，包含服务端 Local/客户端 Remote 回报，以及客户端独立读取的重启后本地快照。没有真实切网时不得将该重启结果记为网络切换验收。

成功或失败都会停止本次测试包/instrumentation/logcat，移除本次 reverse 和临时私有配置，确认本次 Gradle 进程树退出。检测到已有 `webrtc-interop-config.json` 时明确失败，不覆盖它。脚本不改 Wi-Fi 设置、不停止模拟器或主应用，也不修改宿主网络。

### SSH Mac 与 iOS 模拟器

macOS 可复用固定版本的原生库与 `app/iosApp/Pods`，在独立工作区构建当前源码。`-PwebrtcInterop` 会额外接入 `webrtcInteropIosTest`；默认独立测试套件不包含需要另一个端点的互通用例。测试沿用 Darwin 主线程事件循环，iOS 本地实际统计与收到的 Remote 回报分别验证。

先创建本次专用模拟器，将其 UDID 放入 `IOS_SIMULATOR_UDID`，并用测试 init 脚本固定目标：

```bash
mkdir -p build
cat > build/webrtc-ios.init.gradle <<'EOF'
gradle.projectsEvaluated {
    rootProject.project(":core").tasks.named("iosSimulatorArm64Test") {
        device.set(System.getenv("IOS_SIMULATOR_UDID"))
        [
            "FOLDERSPAN_WEBRTC_INTEROP_URL": "http://127.0.0.1:18417",
            "FOLDERSPAN_WEBRTC_INTEROP_CONFIG": '{"expectedPath":"Direct","expectedProtocol":"Udp"}'
        ].each { key, value ->
            environment(key, value)
            environment("SIMCTL_CHILD_" + key, value)
        }
    }
}
EOF
./gradlew --no-daemon -PincludeProMain=false -PwebrtcInterop -I build/webrtc-ios.init.gradle :core:compileKotlinIosArm64 :core:iosSimulatorArm64Test --tests com.folderspan.service.webrtc.WebRtcIceNativeIosTest
```

跨机器互通时，先在 Linux 启动服务端，再在另一个 Linux 终端建立到 Mac 的本次 SSH reverse。`MAC_SSH_HOST` 指已授权的 Mac SSH 目标，转发只监听 Mac 的回环地址：

```bash
python3 scripts/verify_webrtc_interop.py --role native --bridge-url http://127.0.0.1:18417 --port 18417 --expected-path Direct --expected-protocol Udp
ssh -N -o ExitOnForwardFailure=yes -R 18417:127.0.0.1:18417 "$MAC_SSH_HOST"
```

然后在 Mac 的同一工作区运行：

```bash
./gradlew --no-daemon -PincludeProMain=false -PwebrtcInterop -I build/webrtc-ios.init.gradle :core:iosSimulatorArm64Test --tests com.folderspan.service.webrtc.WebRtcInteropBrowserTest
```

两台主机的 ICE UDP 路径仍须实际可达；SSH 只转发测试桥，不承载业务文件。两端分别保留 JUnit、Local/Remote 分类、iOS 重启后本地快照及 RPC/哈希证据。结束后停止本次 SSH reverse、确认本次 Gradle/测试进程退出，并只回收本次创建的模拟器和临时工作区。设备目标编译通过不等同于物理 iPhone 验收。
