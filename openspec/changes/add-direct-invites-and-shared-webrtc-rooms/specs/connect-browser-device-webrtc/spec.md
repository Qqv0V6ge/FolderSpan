## ADDED Requirements

### Requirement: 浏览器通过 Runtime 使用官方 WebRTC 房间

Pro Web SHALL 通过已配对的 JVM Runtime 建立受保护的官方信令，校验官方网关后，由 JS 或 Wasm 运行时持有 WebRTC PeerConnection 和传输通道。设备会话权限由目标设备处理。

#### Scenario: Connect through an authenticated Runtime

- **WHEN** Pro Web 用户登录并尝试连接官方房间中的设备
- **THEN** Runtime 只向预期网关转发官方信令认证信息，文件通过浏览器的已认证设备会话传输

#### Scenario: Preserve the device listener boundary

- **WHEN** 原生应用启动设备会话监听器，或浏览器发起设备连接
- **THEN** 设备会话端口只接收现有 `folderspan/1` 会话，浏览器通过 Runtime 与官方网关连接并使用数据通道

## REMOVED Requirements

### Requirement: Browser device connect uses WebRTC

**Reason:** 房间发现和连接统一到 Pro 官方服务。
**Migration:** 使用官方房间和当前账号。
