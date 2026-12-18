# FolderSpan 原生 P2P 文件传输

## Why

FolderSpan 已有统一设备会话，文件传输只需要一条可靠、有序、加密的字节流。Web 与 Headless 配套使用时，浏览器再建立一条 WebRTC 连接会增加原生 SDK 依赖，并使宿主之间的文件传输依赖管理页面。

## What Changes

- **BREAKING** 所有跨网设备连接只接受 `p2p-quic-v1`。移除 WebRTC SDK、PeerConnection、DataChannel、SDP 协商和浏览器专用中转通道。协议不匹配即结束尝试。
- Windows、macOS、Linux、Android、iOS 和 Rust Headless 共用原生网络库。官方房间继续负责身份、发现和定向信令，客户端用 ICE 选择路径，QUIC 承载统一设备会话。优先直连，直连受阻时允许使用房间配置的 TURN 中继密文。
- **Web 和 Headless 作为一个设备端点**。Web 负责审批、文件选择和任务交互，Headless 负责设备连接和文件流。浏览器本机作为文件来源或目标时，Web 与宿主之间进行有界分块传输。
- 保留局域网 TCP/TLS、官方个人与共享房间、现有授权及 Pro 功能边界。无旧版兼容、备份、升级或数据迁移工作。不给普通文件任务增加关页后台运行能力。

## Capabilities

### New Capabilities

- `native-p2p-transport` 规定原生连接、证书校验、可靠传输、关闭及发布包要求。

### Modified Capabilities

- `webrtc-signaling-server`、`webrtc-ice-connectivity` 规定官方定向信令、双栈直连、TURN、网络恢复及链路证据。
- `device-session-over-webrtc`、`webrtc-data-channel-file-transfer`、`webrtc-device-file-transfer-performance` 撤销针对 WebRTC 载体和测试页的要求。有效的流控、授权和完成语义归入原生会话。
- `webrtc-device-rpc`、`webrtc-device-path-rpc`、`webrtc-device-bookmark-rpc`、`webrtc-device-file-rpc` 和 `connected-device-messaging` 保留设备操作、权限和消息语义。
- `connect-browser-device-webrtc`、`web-management-client`、`headless-management-api`、`headless-runtime`、`host-device-file-streams` 明确 Web 与宿主的分工以及文件正文的路径。
- `device-tls-session-transport` 和 `refresh-device-scan` 明确设备监听、发现和实时传输反馈的边界。
- `manage-file-operation-tasks`、`streaming-small-file-archive-transfer`、`share-to-device-device-copy`、`handle-device-share-requests` 和 `http-file-transfer-status` 统一设备复制、归档、暂停、取消和完成规则。
- `account-lifecycle-client-access`、`file-utility-access-control` 和 `mcp-automation-tools` 保持账号撤权、路径权限和自动化工具的访问边界。

## Impact

涉及客户端公共设备会话、Pro 房间控制器、宿主及其 Web 制品、官方信令字段校验、各端构建和许可证。复用现有官方服务，不新增文件服务。原生库引入的体积和性能变化需按平台测量。

**评审重点**是浏览器本地文件会经过已登录的可信宿主，受浏览器到宿主和宿主到对端两段带宽限制。宿主本地文件与对端之间的正文不经过浏览器。配套告知须说明这一区别。
