# 浏览器跨网连接

## ADDED Requirements

### Requirement: 浏览器端点持有跨网设备会话

Web JS 与 Wasm SHALL 在原生设备互联、浏览器互联中使用浏览器自身的 WebRTC DataChannel。两端均可创建或接收直连邀请。浏览器 MUST 通过已认证的自有 Runtime 取得所需的网络监听或出站能力；原生设备端口只接受固定证书的 `folderspan/1`，网页不直接拨该端口。对已发现设备的连接入口继续提供 WebRTC 设备路径。

#### Scenario: Native app hosts browser WebRTC automatically

- **WHEN** 原生设备启动设备监听器
- **THEN** 设备端口不开放通用 HTTP 信令路由；仅在用户签发有效直连邀请时接受与该邀请匹配的握手，无需新增抽屉小部件

#### Scenario: WASM or JS connects from discovered device list

- **WHEN** JS 或 Wasm 用户从已有设备列表发起连接
- **THEN** 客户端继续使用适用的 WebRTC 设备路径，不从网页发起原生 TLS 握手

#### Scenario: 浏览器使用新版官方房间

- **WHEN** Web 用户打开既有官方房间页面
- **THEN** 房间使用官方网关 WebSocket、房间 ID 校验和复合设备身份，在线成员按账号审批规则显示
- **AND** 「其他」使用一次粘贴流程，Web 与原生端对同一邀请码或房间码的用途判断一致

#### Scenario: 浏览器作为 B

- **WHEN** JS 或 Wasm 用户已连接自己的 Runtime，粘贴原生 A 的有效直连邀请码，B 的 Runtime 可以访问 A
- **THEN** Runtime 代表本次管理会话建立受限握手连接并校验 A 的证书，B 浏览器创建 Offer、接收 Answer，在自己的 DataChannel 上完成设备认证与文件传输

#### Scenario: 浏览器作为 A 和浏览器互连

- **WHEN** JS 或 Wasm 浏览器 A 保持页面与自己的 Runtime 在线，以该 Runtime 对 B 可达的设备端口发码，由原生 B 或另一已配对 Runtime 的浏览器 B 导入
- **THEN** A 的 Runtime 把握手回送签发邀请的页面，A 浏览器应答并提供获准的设备会话
- **AND** 两个浏览器互连时，双方的 WebRTC 端点都在各自浏览器；Runtime 不接管 WebRTC 文件流

#### Scenario: 浏览器使用匿名握手服务

- **WHEN** JS 或 Wasm 通过已认证的 Runtime 取得设备身份，签发端将可达地址留空
- **THEN** 两端浏览器主动出站，经短期 WSS 服务交换端到端加密的握手，Runtime 持有设备私钥并提供签名操作
- **AND** 浏览器沿用同一设备认证及数据通道，传输路径按本次邀请的 ICE 配置选取

#### Scenario: 宿主失联、切换或不兼容

- **WHEN** 页面没有有效管理会话、宿主不支持本次握手、宿主入口不可达，或签发页已关闭
- **THEN** 受影响的一端显示对应原因并释放该页拥有的待处理邀请和连接资源
- **AND** 新页面、新 Runtime 和同一宿主上的另一管理会话均不能继承旧邀请或重放迟到应答

## REMOVED Requirements

### Requirement: Browser device connect uses WebRTC
**Reason**: 浏览器的直连邀请和官方房间统一采用新版设备会话合同。
**Migration**: 浏览器与 Runtime 按新版合同配对，已发现设备的连接入口继续使用 WebRTC。
