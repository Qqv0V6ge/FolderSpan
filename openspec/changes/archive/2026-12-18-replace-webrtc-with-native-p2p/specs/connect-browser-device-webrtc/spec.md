## ADDED Requirements

### Requirement: 浏览器通过 Headless 连接设备
系统 SHALL 由当前配套 Rust Runtime 建立跨网连接，禁止浏览器自行创建对等连接。

#### Scenario: 宿主不支持新协议
- **WHEN** 宿主不支持新协议
- **THEN** 结束连接，不回退 WebRTC

#### Scenario: 在浏览器中加入官方房间
- **WHEN** 已登录的 JS 或 Wasm 管理页面选择获准访问的房间
- **THEN** 当前 Rust 宿主使用受保护的官方信令建立连接，页面与宿主共用一个设备身份及房间席位
- **AND** 设备审批继续由目标端判断，浏览器既不监听设备端口也不创建对等连接

## REMOVED Requirements

### Requirement: Browser device connect uses WebRTC
**Reason**: 设备网络连接统一归属受信宿主。
**Migration**: 无。关闭旧传输路径。
