## MODIFIED Requirements

### Requirement: Web clients do not use the device session port

JS and Wasm clients SHALL NOT listen on the device session port and SHALL NOT open `folderspan/1` sessions to it. The paired Headless host SHALL own device connections and carry cross-network transfers over ICE and QUIC.

#### Scenario: Browser connect does not use the session port

- **WHEN** a JS or Wasm user connects to a native device
- **THEN** the client does not perform a `folderspan/1` handshake on the device session port
- **AND** the authenticated host opens the appropriate LAN or cross-network device channel

### Requirement: 设备会话协商实时传输反馈
已认证设备会话 SHALL 支持可选的实时传输状态订阅。双方确认支持且完成订阅后，设备 SHALL 能主动更新并发建议、繁忙状态、退避时间和接收能力，供共用文件复制消费。该能力 SHALL 在 TLS 与 QUIC 承载的统一会话上保持一致，SHALL NOT 另建连接、退回设备 HTTP 传输或修改既有帧及信用规则。

#### Scenario: 新端点订阅反馈
- **WHEN** 两个支持实时传输反馈的端点完成认证、能力协商和订阅
- **THEN** 双方 SHALL 能在当前会话内主动更新传输状态，后续文件复制请求 SHALL 使用最新有效约束

#### Scenario: 对端尚未支持
- **WHEN** 对端未声明反馈能力或未完成订阅
- **THEN** 系统 SHALL NOT 向该端点发送新的反馈控制消息，文件复制 SHALL 沿用已协商能力、信用流控和本机自适应策略

#### Scenario: WebRTC 使用相同反馈
- **WHEN** 已认证会话通过 QUIC 承载文件复制
- **THEN** 实时反馈 SHALL 使用与 TLS 相同的状态和校验语义，并继续遵守载体缓冲水位
