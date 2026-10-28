# Design

## Context

动机见 [proposal.md](proposal.md)，行为契约见 [ICE 连通性增量规范](specs/webrtc-ice-connectivity/spec.md)。本设计跨共享控制器与五个平台，涉及异步候选、连接隔离和原生资源生命周期，因此需要独立设计文档。

已核实的实现基础：

| 位置 | 当前行为与设计依据 |
| --- | --- |
| `core/.../models/WebRtcIceConfig.kt` | 已支持 STUN/TURN；默认仅配置 IPv4 地址的 STUN，TURN 默认空。创建 PeerConnection 的配置降级只处理创建失败，不等同于 ICE 网络兜底。 |
| `core/.../controller/MultiPeerWebRtcControllerFacade.kt` | 已按审批、`connectionAttemptId` 与 `generation` 隔离连接；`handleIce` 直接提交候选，远端 SDP 未就绪时的失败只记日志。 |
| `core/.../models/WebRtcPeer.kt` | 统一 PeerConnection 和 DataChannel 契约，尚未暴露选中候选对。 |
| `core/.../controller/core/WebRtcDeviceSessionModels.kt` | 每设备会话摘要已有连接阶段，适合附加最小链路摘要。 |
| JVM、Android、`kmpWebRtcMain` 的 PeerConnection 实现 | 当前主要传递 ICE 服务并沿用底层默认选路；不能仅凭缺少 IPv6 显式设置判定底层已禁用 IPv6。 |
| 当前依赖源码 | `webrtc-java 0.18.0` 有候选分配配置与统计回调；`webrtc-kmp 0.125.11` 的 iOS 统计有效，JS/Wasm 的统计报告固定为空，底层浏览器 PeerConnection 为私有字段。 |
| 重启与诊断接入点 | JVM `RTCOfferOptions` 和 KMP `OfferAnswerOptions` 已有 ICE 重启选项；当前控制器在短暂 `Disconnected` 时也直接关闭连接，需要增加有界恢复分支。Session 已有认证 RPC 分发，但尚无连接诊断方法。 |
| `RealWebRtcSessionPair.kt`、`RealWebRtcInterop.kt` | 已有真实 DataChannel、RPC、文件和跨端互通测试；没有实际链路分类断言，不能替代 NAT/IPv6 网络验收。 |

既有主规范约束统一 Device Session、一次性审批授权、可靠有序通道和认证后才发布业务成功。本次连接层设计服从这些约束，没有发现需要改写它们的冲突。

## Goals / Non-Goals

**Goals:**

- 使用已有 ICE 与 Session 架构达成双栈 UDP 直连及 TURN 兜底，避免另建穿透协议。
- 以每设备连接尝试为资源边界，让候选时序、超时和统计可确定地测试。
- 固定依赖版本，优先通过当前已认证原生对端回报统计，并以明确标注来源的实际候选对提供验收证据。

**Non-Goals:**

- 旧协议或旧实现兼容、数据迁移、版本/依赖升级、备份。
- 自定义 NAT 端口预测、PCP/NAT-PMP/UPnP 端口映射、额外自研 ICE-TCP 穿透、独立 UDP 业务传输、第二套文件或 RPC 协议。
- 强制 IPv6 胜过所有 IPv4 路径、连接后主动切换至后来出现的更优路径、额外的网络策略设置页面。
- 部署公网 STUN/TURN、修改 DNS 或获取服务凭据；增加现有依赖未支持的 Windows ARM64 原生 WebRTC。
- 为取得浏览器本地统计而重写完整 PeerConnection、依赖源码分叉或全局拦截；对端回报原型失败时先交付证据重新定方案，不自动扩大为这些工作。

## Decisions

### 1. 单次 ICE 探测保留双栈候选，按原生优先级选路

正常连接使用允许全部候选的策略，收集可用的 host、srflx 和已配置的 relay 候选，保留 IPv4/IPv6。JVM 核实并设置有效的 IPv6 候选分配选项；Android 核实 UDP、IPv6 及 Wi-Fi IPv6 设置；iOS 和浏览器采用各自原生 ICE 能力。不要根据默认 STUN 使用 IPv4 就过滤 IPv6 host 候选。

“直连优先”指保留原生 ICE 对可用直连候选的优先级与正常提名机会，正常模式不设为 relay-only；不增加应用层强制 IPv6 阶段或无限等待直连。TURN 候选可并行收集，直连检查受阻时由 ICE 选择可用中继，不重新审批，也不新建业务协议。在受控的直连及时可达场景中必须验证最终选择非 relay 路径；不承诺任何网络均可 P2P。

未配置 TURN 时只尝试直连；认证失败或所有路径不可达则明确失败。保留既有 PeerConnection 创建失败处理，但不能把移除 TURN 后成功创建对象记作中继可用。

备选方案：自写 UDP 打洞会复制 ICE 的 NAT、重传与身份工作；分阶段重建直连/中继 PeerConnection 会增加延迟和审批状态复杂度，因此均不采用。

### 2. 在现有 peer 生命周期内串行处理远端 SDP 与候选

在 `PeerSession` 内维护远端描述就绪状态、有界待处理候选和一个消费任务。信令入口先检查审批、连接尝试和当前连接；有界入队后由单一消费者处理，远端描述成功应用后按接收顺序提交待处理候选。设置 offer/answer 与 flush 共享该顺序边界，避免每个候选各自启动一个无界等待协程。

- 候选安全上限使用内部常量：单条候选 4 KiB、每设备最多 64 条待处理候选及累计 128 KiB；包含尚未提交和正在等待消费的输入，不增加用户选项。
- 同一代候选成功提交一次后立即移出待处理状态；新候选进入同一顺序队列，不跨代复用。
- `setRemoteDescription` 失败、候选提交终止错误、缓存超限走现有 peer 失败通道。取消继续作为取消传播，不能吞掉后继续提交。
- `closePeerConnection` 在释放底层对象前失效该代，取消消费任务、清空缓存并重置描述状态。所有异步完成操作再次校验对象、attempt 和 generation。
- 原生候选事件在设置本地 SDP 前订阅；检查 JVM 无 replay 的事件流订阅时机，保证候选不会因消费者尚未启动而消失。
- 同一 PeerConnection 内恢复时使用内部协商序号隔离异步 SDP 操作和统计结果，重置远端描述就绪状态；原生 ICE 依据新 SDP 凭据处理候选。恢复 offer/answer 继续通过原有有序信令发送并串行处理，不新建信令消息类型。

只共享与测试所需的最小状态逻辑，不增加新的传输框架。备选方案“依赖信令到达顺序”不足以覆盖异步 SDP 回调；“提交失败后仅记日志”不能保证连通性，因此不采用。

### 3. 原生端读取选中候选对，浏览器先验证认证对端回报

在 `WebRtcPeer` 上增加最小的异步链路快照读取契约，返回连接类型、观测端所见本地/远端地址族及候选协议；可取得时补充该观测端的 TURN 接入协议。JVM 对接 `RTCPeerConnection.getStats`，Android 对接 `org.webrtc` 统计，iOS 对接现有 KMP 统计。固定 KMP 版本的浏览器本地读取返回未知，保留现有浏览器 PeerConnection/DataChannel 实现及源码集归属。

先在已有真实 JVM—浏览器 Session 上做最小原型：由原生端读取实际候选对，经本会话的认证诊断 RPC 回报给 JS/Wasm。原型需证明摘要与原生本地快照一致、来源明确，并覆盖未认证拒绝、统计空缺及迟到结果；取得证据后扩展至其他原生端和正常会话状态。原型失败时保留对应任务未完成并交付具体失败证据，不把对端回报改称本地统计，也不直接转为大范围浏览器重写。

```text
Native selected pair --> authenticated Session RPC --> Browser peer observation
```

现有 `DeviceSessionClientRuntime.peer` 可以调用 Session RPC；`WebRtcDeviceSessionServerLauncher` 向服务器传入只绑定该 PeerConnection 的快照读取回调，`DeviceSessionServer` 在既有认证后分发中处理最小诊断方法。请求不接受任意设备 ID；响应绑定实际对端和当前连接尝试，只包含分类及观测来源。受限分享继续服从既有 RPC 白名单，不扩权；不具备诊断权限时浏览器标未知。TLS Session 或非当前 WebRTC 载体不提供该连接的诊断回报。

浏览器摘要必须携带“对端观测”来源和观测端身份，本地/远端字段保留相对观测端的含义，不能简单对调后声称是浏览器本地统计。会话认证前、连接失败前或浏览器对浏览器缺少有效原生观测端时保持未知；这些情况不影响已有业务能力。当前方案不实现浏览器本地精确统计。

选路识别规则：

1. 优先通过 transport 的 `selectedCandidatePairId` 找到实际 pair，再关联本地与远端候选；平台提供明确选中 pair 的等价 API 时可直接使用。
2. 任一选中候选为 relay 即归类为中继；双方均明确为非 relay 才归类为直连，缺失信息标未知。
3. 本地与远端地址族相对观测端分别记录。IPv6 UDP 直连证据要求该端选中 pair 的两侧均为 IPv6、协议为 UDP 且无 relay，并注明来源；不能据此宣称浏览器本地地址族也已独立测得。
4. 统计中有多个成功/提名 pair 却无法确认哪个被选中时报告未知；不随意挑选一个成功 pair，也不从信令 URL 或候选收集事件推断。
5. 候选对协议与客户端到 TURN 的接入协议分开记录；原生对端无法证明浏览器到 TURN 的接入方式时标未知，不拿观测端自己的接入协议代替。

依据 [W3C WebRTC 统计](https://www.w3.org/TR/webrtc-stats/)定义选中关系，依据 [RFC 8445](https://www.rfc-editor.org/rfc/rfc8445.html)复用双栈 ICE。备选方案为固定版本源码补丁或项目直接持有浏览器原生对象，均需更多构建或事件维护工作；本次先验证已有原生端及认证 RPC 的最小路径。

### 4. 链路摘要附着现有会话状态，统计不控制认证

在 `WebRtcPeerSessionSummary` 增加链路快照，更新控制器发布点及全部构造调用；普通状态只暴露分类，不暴露原始地址或完整统计报告。

每代 PeerConnection 最多运行一个可取消的统计任务，首次立即采样，此后最多每 2 秒采样一次，单次读取限定 2 秒。原生端连接后读取本地统计；浏览器仅在当前 Session 认证成功且非恢复中时调用对端诊断。未知、权限拒绝、读取失败和超时只更新诊断，不关闭已经可用的 Session。

关闭、替换或开始恢复时清空快照；已发出的统计/RPC 结果须同时通过连接对象、attempt、generation 与协商序号校验。恢复成功后重新采样，不把旧路径展示为新路径，也不输出原始地址或凭据。

ICE 连通、DataChannel 打开、设备 Session 认证分别保持原有阶段；只有认证成功才能发布业务 `Connected`。不新增诊断页面或高频指标采集。备选方案“发现 srflx 就显示打洞成功”或“发现 relay 就显示中继”均无法证明实际选路，因此不采用。

### 5. 沿用既有服务字段，支持多个 TURN 接入端点

`WebRtcRoomInput/Profile` 已有 STUN、TURN 和凭据字段。TURN 地址使用既有字符串字段，以分号分隔合法 URI；解析后形成 `WebRtcIceServerConfig.urls` 列表，共享原有用户名和密码，不新增持久化字段。沿 `buildWebRtcIceServers` 链路传递域名、IPv4、带方括号 IPv6、端口及传输参数，不按冒号或查询参数拆分；无效条目给出配置错误，不静默丢掉某一种接入方式。既有编辑字段补充分号说明即可，不增加策略页面。

受控配置至少覆盖 `turn:turn.example.test:3478?transport=udp`、`turn:turn.example.test:3478?transport=tcp` 和 `turns:turn.example.test:443?transport=tcp`。示例域名用于测试，不是新的默认公网服务；所有 URI 均按各绑定实际支持能力验证。TURN/TLS 保持证书校验，不能把 TLS 443 当作任意 HTTPS 代理均可透传的保证。

当前默认 STUN 为 IPv4 字面量。本变更使用既有配置支持可达的双栈/IPv6 服务，验收使用明确配置的受控端点，不猜测或硬编码未经验证的新公网域名。IPv6 host 直连本身不要求 IPv6 STUN；纯 IPv6 网络需要信令及所需 ICE 服务也能通过 IPv6 或该网络提供的转换能力到达。TURN 未配置、不可达、凭据无效是不同于 P2P 地址族的诊断条件。

中继客户端可以使用 TCP/TLS 接入 TURN，而选中 ICE 候选对仍报告 UDP。这符合 [TURN 传输定义](https://www.rfc-editor.org/rfc/rfc8656.html#section-3.1)，不能据此宣称 UDP 打洞成功或浏览器采用了哪种 TURN 接入。验收浏览器 TCP/TLS 接入时，使用受控 UDP 阻断与对应唯一端点，辅以可脱敏的 TURN 接入记录或浏览器本地诊断。

### 6. 短暂失联执行有界 ICE 重启，永久失败仍结束会话

初次审批并创建 PeerConnection 后，保留 30 秒 ICE/DataChannel 建连期限及通道打开后的既有 15 秒认证期限。认证完成前的失败不进入会话恢复。入房和等待人工审批不计入 ICE 超时。

认证后的 `Disconnected` 先判断：信令仍可用、当前 Session 授权仍有效、原 PeerConnection 尚未 `Failed/Closed` 且可靠通道未关闭，才进入最长 30 秒的恢复窗口。期间不报告业务可用，原有传输仍按背压和操作超时约束等待；不无限缓存或自动重放已完成/取消的文件操作。

保留首次连接的确定性 offer 发起方，由其通过各绑定的 offer 重启选项启动 ICE 重启；应答方等待并处理该 offer。恢复继续走已有 `offer/answer/ice` 消息，维持 `connectionAttemptId` 与同一 PeerConnection，只更新内部协商序号及原生 ICE 凭据。每个失联窗口只允许一轮在途协商，重复通知合并；恢复路径不再调用创建 DataChannel 的初始 offer 流程，也不重新签发或消费启动授权。

`handleOffer/handleAnswer` 需区分初次建连与当前会话的恢复协商，保留审批/attempt 检查和串行 SDP 边界。成功后恢复现有会话可用状态并重新采样；超时、信令不可用、授权失效、用户取消、原生永久失败或 DataChannel 关闭则走既有终止收尾。以后创建新连接时正常授权，不能复用一次性启动授权。关闭和认证失败的主规范保持适用。

备选方案“任何 Disconnected 立即销毁”会丢掉可恢复的通道；“对所有失败无限重试”会掩盖永久错误。采用原生 [ICE 重启](https://www.w3.org/TR/webrtc/#dom-rtcpeerconnection-restartice)及单窗口上限，不引入新的穿透协议或跨关闭的会话续传协议。

### 7. 复用现有测试，分开证明代码行为与网络结果

共享测试覆盖候选早到、描述失败、缓存边界、提交顺序、旧代迟到、多 TURN URI、恢复窗口、诊断权限与观测分类；控制器回归扩展现有失败/隔离测试。原生与浏览器真实 Session 测试继续校验可靠通道、RPC、文件字节、关闭及背压。

真实网络入口复用 `RealWebRtcInterop.kt` 和 `scripts/verify_webrtc_interop.py`，通过测试专用输入提供 ICE 服务、可达测试信令端点及期望路径；凭据由环境传入且不写进输出。端点可以分别运行在独立网络，不把当前 localhost 测试当作公网打洞证据。测试场景控制网络可达性，避免依靠生产 relay-only 开关制造结果。

| 场景 | 必需证据 |
| --- | --- |
| 独立 IPv4 NAT、允许 UDP 穿透 | 非 relay、UDP、两端 IPv4；RPC 与文件哈希一致 |
| 不同网络 IPv6，直连仅开放 IPv6 | 非 relay、UDP、两端 IPv6；RPC 与文件哈希一致 |
| 双栈但 IPv6 黑洞 | IPv4 连接成功；未被 IPv6 失败提前终止 |
| 两端直连被阻断、TURN UDP 有效 | 选中 pair 含 relay；RPC 与文件哈希一致 |
| 客户端 UDP 被阻断、仅 TURN TCP 可用 | relay；该客户端 TCP 接入的独立证据；RPC 与文件哈希一致 |
| 仅配置的 TURN TLS 443 可用 | relay；该客户端 TLS 接入的独立证据、有效证书及业务校验；无效证书另测失败 |
| 纯 IPv6、信令及所需服务可达 | IPv6 直连或配置允许的中继；明确记录实际分类 |
| Wi-Fi/地址切换后原通道可恢复 | 单轮 ICE 重启；同一授权和业务通道；恢复后 RPC/文件校验及新链路摘要 |
| 恢复超时、通道关闭、取消或授权撤销 | 有界终止；旧结果不复活会话；其他 peer 不受影响 |
| 所有路径失败、错误凭据且无其他路径、取消 | 有界失败；无业务成功；仅释放对应 peer 资源 |

矩阵覆盖当前具有原生 WebRTC 的 JVM、Android、iOS，以及 JS/Wasm；每个平台至少覆盖当前适配运行、ICE 重启及跨平台互通。每份统计证据记录本地/对端来源和观测方向，不把对端回报当作浏览器本地统计已实现。缺少设备、macOS、IPv6 路由或 TURN 服务时将对应组合记为未验证并列出复验条件。

## Risks / Trade-offs

- [严格 NAT、防火墙或运营商封锁阻止直连] → 自动尝试已配置中继，并按实际候选对记录结果；不承诺 P2P 必然成功。
- [原生 IPv6 默认值和字段含义随绑定实现不同] → 对照已固定版本源码核实有效设置，并以真实 IPv6 候选对验收，避免只凭开关名判断。
- [对端回报无法提供认证前或浏览器本地精确统计] → 标明来源和未知字段，先完成最小原型；浏览器 TCP/TLS 接入补充直接证据，不伪装成本地统计。
- [诊断 RPC 可能越过原有授权范围] → 回调仅绑定当前 WebRTC 连接，沿既有认证和受限分享规则检查，不支持任意目标设备查询。
- [网络切换后原通道已经永久关闭] → 立即终止会话，后续按正常流程建立新连接；ICE 重启不承担跨关闭的文件续传。
- [固定库的重启配置或 TURN TLS 在平台间有差异] → 分平台验证实际重启、TCP/TLS 接入和证书失败行为，不能以配置通过替代真实路径证据。
- [候选串行处理时产生隐藏无界等待] → 缓存上限覆盖入队至提交的整个生命周期，超限只终止对应 peer，并检查描述/候选并发和关闭竞争。
- [统计字段缺失或返回迟到] → 字段标未知，采样有超时及代际隔离，不把统计失败当作业务会话失败。
- [双栈服务和远端测试环境不受仓库控制] → 采用外部提供的受控配置，按矩阵保留真实证据与未验证项；不把服务部署混入代码变更。

## Migration Plan

按用户约束，本次不安排兼容、迁移、升级或备份流程。只直接修改当前连接实现与对应测试；没有新增持久化数据、数据库变更或待转换历史状态。
