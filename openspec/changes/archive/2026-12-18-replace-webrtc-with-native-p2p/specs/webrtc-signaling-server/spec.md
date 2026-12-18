## MODIFIED Requirements

### Requirement: WSS-only signaling endpoint
系统 SHALL 只通过受认证的官方 WSS 网关传递房间信令，校验账号、设备和当前成员资格。

#### Scenario: Client connects to WSS endpoint
- **WHEN** 已登录设备使用有效的账号凭证和设备签名接入
- **THEN** 网关验证身份和房间资格后才提供发现和定向信令

#### Scenario: TLS is not configured
- **WHEN** 网关无法建立经过验证的 TLS 连接
- **THEN** 客户端结束连接，不向明文地址发送凭据

### Requirement: Room ID validation
网关 SHALL 按官方目录校验房间 ID 和当前登录设备的访问资格。

#### Scenario: Join with invalid room ID
- **WHEN** 设备请求无效或无权访问的房间
- **THEN** 网关拒绝请求，不返回成员和连接参数

### Requirement: Message routing for WebRTC exchange
官方房间 SHALL 在同一房间内按目标账号和设备定向转发连接请求、审批结果和原生 P2P 协商消息。协商参数必须关联当前连接尝试。

#### Scenario: Route connect request to peer
- **WHEN** 获准成员选中某个在线设备发起连接请求
- **THEN** 网关生成经过认证的发送者身份，仅该目标设备收到请求

#### Scenario: Route connect approval to peer
- **WHEN** 目标设备批准或拒绝某次连接请求
- **THEN** 结果只交付给对应请求方，其他连接尝试不能使用该结果

#### Scenario: Route offer to peer
- **WHEN** 已审批的双方通过定向 offer 和 answer 交换原生协议描述
- **THEN** 双方收到完整的协议标识、尝试与代次、角色、ICE 参数和临时证书
- **AND** 非法、超限或归属不符的描述不能打开设备会话

#### Scenario: Route to missing peer
- **WHEN** 目标不在房间内或已被撤权
- **THEN** 网关拒绝本次转发，不将消息发送给同名设备

### Requirement: SocketDevice-based identity
设备身份 SHALL 绑定房间、账号和设备。服务端以登录身份确定发送者。

#### Scenario: Duplicate device ID
- **WHEN** 不同账号使用相同设备 ID
- **THEN** 二者独立寻址，不共享信令、授权或会话
- **AND** 同一账号的同一设备重新入房时，旧连接失效，迟到消息不能复用新连接

### Requirement: No SDP/ICE persistence
信令服务 MUST NOT 保存完整协商描述、ICE 凭据、候选、启动授权或文件正文。

#### Scenario: Server restarts
- **WHEN** 信令实例重启
- **THEN** 无法从历史记录恢复临时协商材料，设备不能依靠之前的启动授权重新打开会话

## REMOVED Requirements

### Requirement: App-hosted HTTP signaling for browser clients
**Reason**: 浏览器通过已配对的 Rust Headless 管理设备。
**Migration**: 无。取消独立浏览器信令和对等传输。
