# Proposal

## Why

FolderSpan 已接入 STUN/TURN 与 ICE 信令，但尚未把跨 NAT 的 IPv4 UDP 打洞、IPv6 P2P、UDP 受限网络中的中继及网络变化后的恢复定义为可验证的连接能力。远端 ICE 候选早到时可能提交失败，现有连接成功测试也不能区分实际直连与中继，需要补齐建连可靠性与链路验收。

## What Changes

- 支持 IPv4 UDP 打洞及 IPv6 UDP 直连，保留双栈候选，由原生 ICE 探测并优先选择可用直连；直连不可用时允许使用已配置且通过认证的 TURN 中继。
- 支持 TURN over UDP、TCP 和 TLS-over-TCP，允许通过既有配置提供多个接入 URI；将可配置的 TLS 443 端点纳入 UDP 被阻断时的验收。
- 在当前连接尝试内暂存早于远端 SDP 就绪的 ICE 候选，按序提交，并限制缓存、清理旧连接候选及拒绝未经批准的输入。
- 在信令可用、原连接及已认证会话仍有效时，通过有界 ICE 重启恢复网络变化后的短暂失联；永久失败、通道关闭或授权失效仍结束会话。
- 使用既有 STUN/TURN 配置传递域名、IPv4 与带方括号的 IPv6 地址，明确双栈与纯 IPv6 网络所需的服务可达条件。
- 从实际选中的候选对提取直连/中继、观测方向、IP 地址族及协议摘要。浏览器优先验证“原生对端读取统计，经已认证 Session RPC 回报”的最小原型，明确标注对端观测；未知字段不猜测。
- 覆盖候选时序、实际 IPv4/IPv6 UDP 直连、TURN UDP/TCP/TLS 兜底、ICE 恢复、失败与资源释放，并通过统一 Device Session 执行 RPC 和文件传输验证。
- 按用户要求，不安排旧实现兼容、数据迁移、版本或依赖升级、备份工作。

## Capabilities

### New Capabilities

- `webrtc-ice-connectivity`：WebRTC 的双栈 ICE 连通性、UDP 打洞、直连优先与 TURN UDP/TCP/TLS 兜底、ICE 恢复、候选生命周期及有来源标识的链路诊断。

### Modified Capabilities

无。现有 `device-session-over-webrtc` 的会话认证与业务行为、`webrtc-signaling-server` 的信令转发行为继续适用；本次新增连接层契约。

## Impact

- 共享连接层：`core` 中的 `WebRtcPeer`、`WebRtcIceConfig`、`MultiPeerWebRtcControllerFacade` 和 `WebRtcPeerSessionSummary`，以及全部摘要构造点和相邻测试。
- 平台适配：JVM、Android、iOS、JS、Wasm 的 PeerConnection 配置及 ICE 重启，原生端的实际候选对读取。当前 `webrtc-kmp 0.125.11` 的浏览器统计为空，本次优先验证对端回报并保留现有浏览器适配；继续使用固定依赖版本。
- 会话诊断：为当前已认证且权限允许的 WebRTC 会话增加最小诊断 RPC，绑定实际对端和当前连接，只返回分类信息；不得查询其他设备或绕过受限分享权限。
- 验证与文档：复用真实 Session/跨平台互通测试和 `scripts/verify_webrtc_interop.py`，增加受控网络用例并更新网络说明及 Markdown 索引。
- 网络前提：跨 NAT 测试需要独立网络端点；纯 IPv6、TCP/TLS 中继与恢复验收需要可达的信令、对应 STUN/TURN 服务及可控网络变化。公网服务部署、DNS 修改、端口映射及新增 Windows ARM64 原生 WebRTC 支持不在本次范围；浏览器本地统计适配替换不作为本次默认方案。
