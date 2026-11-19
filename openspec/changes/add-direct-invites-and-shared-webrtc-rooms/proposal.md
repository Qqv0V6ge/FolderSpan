# 跨网设备的一次粘贴直连与官方房间

## Why

目前「其他」要求两台设备先加入同一个信令房间，官方房间又只接受创建者账号的设备。用户需要把一次连接邀请直接发给对方，也需要在官方服务中区分自己的设备和经房主批准的其他账号。

## What Changes

- **BREAKING** 「其他」改为 A 生成一段 Base64 邀请码，B 粘贴一次。两端可通过短期握手服务自动交换加密消息，也可指定可达设备入口。文件通过 WebRTC 数据通道传输，优先直连，配置 TURN 时可中继。失败时区分握手和 WebRTC 传输阶段。「其他」的旧房间入口退出使用。
- 桌面（Windows、macOS、Linux）、Android、iOS、Web JS 和 Wasm 均可发码和收码。Web 利用已配对的自有 Runtime 收发握手，浏览器持有 WebRTC 连接。双方均无需登录、创建房间或手动回传应答。
- 「其他」的信令地址可由用户选择。提供无持久化的自托管服务。两台设备选择同一 WSS 地址后，接收方输入临时设备 ID，确认设备并连接。
- 官方为每个有效账号单独保留一个本人设备专用的个人房间，日常不可删除。既有房间保留为用户创建的房间，现有自建配额和每房设备上限分别维持。
- 房主可导出自建官方房间的完整配置，包含配置过的 TURN 密码。其他用户使用自己的账号导入并申请，房主批准一次后，该账号所有有效登录设备均可加入。待批账号无法查看在线设备。入房和访问具体设备分别授权。
- 官方房间采用统一的账号与设备身份协议。MySQL 管理成员资格，Redis 协调跨实例在线席位、信令和撤权。客户端按类型处理一次性直连邀请与可转发的官方房间配置。

## Capabilities

### New Capabilities

- `webrtc-direct-invitations` 定义一次粘贴、可达入口、临时邀请、免登录握手与可选中继。
- `official-webrtc-rooms` 定义个人房间、完整配置分享、账号级入房审批及权限生命周期。

### Modified Capabilities

- `view-webrtc-settings` 将「其他」的服务器、房间表单改为生成与粘贴邀请。
- `drawer-webrtc-server-connections` 按入口显示直连设备、官方房间及其成员和连接状态。
- `connect-browser-device-webrtc` 定义 JS/Wasm 双角色和自有 Runtime 的握手职责。
- `device-tls-session-transport` 为证书固定的设备连接增加限于当前邀请的握手交换。
- `webrtc-ice-connectivity` 将邀请与官方房间的直连优先及按各自配置启用 TURN 分别约束。

## Impact

客户端涉及 `:core`、共享界面、Web 平台桥和 `:proMain` 的官方服务适配。公开直连能力在 `FolderSpanPublic` 现有范围内同步。产品合同同时涉及 JVM/Rust Web 宿主、`folder-span/services/webrtc` 的 REST、RPC、WS、一次性邀请转交和持久化，以及 `FolderSpanAdmin` 的注销清理。后端实施与构建在后端开发机进行。上线时更新中英文产品文档、软件功能与账号在线服务的相应告知。
