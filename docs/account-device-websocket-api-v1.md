# 账号设备在线 WebSocket API v1

> 状态：Draft
>
> 协议版本：1
>
> 最后更新：2026-08-07

## 1. 目标

本文档定义 FolderSpan 账号下设备的在线状态 WebSocket 协议。客户端通过该通道获得由服务端确认的同账号在线设备列表，并据此执行：

- 同账号设备上线、更新和离线通知；
- 同账号设备自动发起连接；
- 同账号设备连接请求自动同意；
- 账号设备被移除或会话失效后的信任撤销。

该接口只提供在线成员证明和连接提示，不传输文件内容，也不替代现有 HTTPS、WebRTC 信令和 WebRTC DataChannel。

## 2. 非目标

v1 不包含以下能力：

- 任意用户创建或加入公共房间；
- 通过本接口交换 SDP、ICE Candidate 或文件数据；
- 将账号在线信任永久写入本地 `AUTO_CONNECT` 设备策略；
- 跨账号设备发现；
- 离线设备唤醒；
- 多账号同时在线。

## 3. 总体流程

```text
客户端 A                         账号服务                         客户端 B
   │                               │                                │
   │── WSS + Token + DeviceKey ───▶│                                │
   │── device.hello ──────────────▶│                                │
   │◀─ session.ready ──────────────│                                │
   │                               │◀── WSS + Token + DeviceKey ────│
   │◀─ device.online(B) ───────────│──── session.ready(peers=[A]) ─▶│
   │                               │                                │
   │── 按确定性规则发起 HTTPS/WebRTC 连接 ─────────────────────────▶│
   │                               │                                │
   │◀──────────── 自动批准并签发现有设备访问令牌 ───────────────────│
```

同一账号的设备是否自动连接、自动同意由客户端本地设置决定。WebSocket 成员资格只作为临时信任来源。

## 4. 建立连接

浏览器 WebSocket API 不能设置 `Authorization` 等自定义请求头。为保持 Android、Desktop、iOS、JS 和 Wasm 行为一致，v1 所有客户端必须先通过 HTTPS 获取一次性票据，再使用票据建立 WebSocket。

### 4.1 获取一次性票据

```text
POST https://{api-host}/api/v1/user/devices/ws-tickets
```

请求无 Body，请求头如下：

| 请求头 | 必填 | 说明 |
| --- | --- | --- |
| `Authorization` | 是 | `Bearer <access-token>`，账号访问令牌 |
| `X-Device-Key` | 是 | 当前设备的稳定设备标识，必须已登记在当前账号下 |
| `X-App-Key` | 是 | FolderSpan 应用标识 |
| `X-Timestamp` | 是 | 请求签名时间戳，Unix 秒 |
| `X-Nonce` | 是 | 单次请求随机值，不得重复使用 |
| `X-Signature` | 是 | 按 4.2 节生成的请求签名 |

成功响应：

```http
HTTP/1.1 201 Created
Cache-Control: no-store
Content-Type: application/json
```

```json
{
  "data": {
    "ticket": "Cj4KgB6F5Jj8dMGL4rYq8TgW0kkt50ohdmRK-tDukGI",
    "expiresAt": 1786032030000
  }
}
```

票据要求：

- 至少包含 256 bit 密码学随机数，使用 base64url 编码；
- 30 秒后过期；
- 只能成功使用一次，校验和消费必须是原子操作；
- 绑定签发时解析出的账号、设备和访问令牌会话；
- 服务端只保存票据哈希，不保存票据明文；
- 不得通过共享缓存、普通日志或错误详情泄露。

票据接口响应状态码：

| HTTP 状态码 | 含义 |
| --- | --- |
| `201 Created` | 票据创建成功 |
| `400 Bad Request` | 请求头缺失、时间戳或 Nonce 格式错误 |
| `401 Unauthorized` | Token 缺失、无效或过期 |
| `403 Forbidden` | 设备不属于当前账号、签名无效或账号已禁用 |
| `409 Conflict` | Nonce 已使用 |
| `429 Too Many Requests` | 当前账号、设备或 IP 的票据创建频率超限 |
| `503 Service Unavailable` | 在线服务暂时不可用 |

### 4.2 请求签名

签名与现有 FolderSpan Pro API 一致，使用以下规范文本：

```text
{UPPERCASE_METHOD}
{ENCODED_PATH}
{CANONICAL_QUERY}
{LOWERCASE_SHA256_BODY}
{UNIX_SECONDS}
{NONCE}
```

其中：

- Query 按参数名、参数值依次升序排列，再进行 URL 编码；
- 空 Query 使用空字符串；
- 票据请求 Body 为空，其 SHA-256 固定为 `e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855`；
- `X-Signature` 为 `HMAC-SHA256(appSecret, signingText)` 的小写十六进制结果；
- 服务端建议只接受与当前时间相差不超过 5 分钟的时间戳。

票据请求的签名文本示例：

```text
POST
/api/v1/user/devices/ws-tickets

e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855
1786032000
zMKVrP1vNvR2xY7z
```

### 4.3 WebSocket 端点

```text
GET wss://{api-host}/api/v1/user/devices/ws?ticket={one-time-ticket}
```

请求必须声明：

```http
Sec-WebSocket-Protocol: folderspan.account-devices.v1
```

生产环境必须使用 `wss://`。`ws://` 只允许本地开发环境使用。浏览器请求必须携带受信任的 `Origin`，原生客户端可以不发送 `Origin`。

服务端消费票据后，从票据恢复账号和设备身份。客户端提交的消息不得改变该身份。WebSocket 连接的有效期不得超过签发票据所关联的账号访问令牌会话；账号会话过期或撤销后关闭连接。

WebSocket 握手响应状态码：

| HTTP 状态码 | 含义 |
| --- | --- |
| `101 Switching Protocols` | 连接成功，票据已消费 |
| `400 Bad Request` | Ticket 缺失或格式错误 |
| `401 Unauthorized` | Ticket 无效、已过期或已使用 |
| `403 Forbidden` | Ticket 绑定的设备已移除、账号已禁用或 Origin 不受信任 |
| `426 Upgrade Required` | 未提供受支持的 WebSocket 子协议 |
| `429 Too Many Requests` | 当前账号或 IP 的连接频率超限 |
| `503 Service Unavailable` | 在线服务暂时不可用 |

## 5. 通用消息结构

WebSocket 文本帧使用 UTF-8 JSON。所有消息使用以下信封结构：

```json
{
  "version": 1,
  "type": "device.online",
  "messageId": "0198c15e-f220-7a7b-8424-112233445566",
  "requestId": null,
  "sentAt": 1786032000000,
  "revision": 12,
  "payload": {}
}
```

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `version` | `Int` | 是 | 固定为 `1` |
| `type` | `String` | 是 | 消息类型 |
| `messageId` | `String` | 是 | 消息唯一标识，建议使用 UUID v7 |
| `requestId` | `String?` | 否 | 服务端响应对应的客户端 `messageId` |
| `sentAt` | `Long` | 是 | 发送时间，Unix 毫秒 |
| `revision` | `Long?` | 服务端成员消息必填 | 当前账号在线成员状态版本 |
| `payload` | `Object` | 是 | 具体消息内容 |

客户端必须忽略未知字段。服务端收到未知字段时不得判定整个消息无效。

## 6. 设备模型

### 6.1 客户端设备声明

客户端在 `device.hello` 和 `device.update` 中发送：

```json
{
  "name": "Webb 的笔记本",
  "type": "JVM",
  "pathSeparator": "/",
  "appVersion": "1.0.0",
  "capabilities": ["https", "webrtc"],
  "httpsEndpoint": {
    "host": "192.168.1.20",
    "port": 12040,
    "tlsFingerprintSha256": "4e2f7b5c5a5b36f2d8c95c7bfb8d6fddf85bf28cb4f47094c3fd9fb45b1c7a21"
  }
}
```

字段约束：

| 字段 | 约束 |
| --- | --- |
| `name` | 1～128 个 Unicode 字符 |
| `type` | FolderSpan 已支持的 `DeviceType` 名称：`Android`、`IOS`、`JVM`、`JS` |
| `pathSeparator` | `/` 或 `\\` |
| `appVersion` | 最多 32 个字符 |
| `capabilities` | 最多 16 项；v1 已定义 `https`、`webrtc` |
| `httpsEndpoint.host` | IP 地址或主机名，最多 255 个字符 |
| `httpsEndpoint.port` | `1..65535` |
| `tlsFingerprintSha256` | 64 位小写十六进制 SHA-256 指纹 |

没有 HTTPS 服务能力的客户端必须省略 `httpsEndpoint`。服务端不得将客户端上报的 `host` 视为公网可达地址。

### 6.2 服务端在线设备

服务端向同账号其它设备发送以下规范化结构：

```json
{
  "deviceKey": "device-f9bc1a",
  "name": "Webb 的笔记本",
  "type": "JVM",
  "pathSeparator": "/",
  "appVersion": "1.0.0",
  "capabilities": ["https", "webrtc"],
  "httpsEndpoint": {
    "host": "192.168.1.20",
    "port": 12040,
    "tlsFingerprintSha256": "4e2f7b5c5a5b36f2d8c95c7bfb8d6fddf85bf28cb4f47094c3fd9fb45b1c7a21"
  },
  "sessionId": "0198c15e-f220-7f01-9b10-aabbccddeeff",
  "onlineAt": 1786032000000,
  "lastSeenAt": 1786032015000
}
```

`deviceKey` 和 `sessionId` 必须由服务端根据已认证会话填充。服务端不得直接转发客户端自行声明的发送者身份。

## 7. 客户端发送的消息

### 7.1 `device.hello`

WebSocket 升级成功后，客户端必须在 5 秒内发送。每条连接只能发送一次。

```json
{
  "version": 1,
  "type": "device.hello",
  "messageId": "0198c15e-f220-7331-bfe1-010203040506",
  "sentAt": 1786032000000,
  "payload": {
    "name": "Webb 的笔记本",
    "type": "JVM",
    "pathSeparator": "/",
    "appVersion": "1.0.0",
    "capabilities": ["https", "webrtc"],
    "httpsEndpoint": {
      "host": "192.168.1.20",
      "port": 12040,
      "tlsFingerprintSha256": "4e2f7b5c5a5b36f2d8c95c7bfb8d6fddf85bf28cb4f47094c3fd9fb45b1c7a21"
    }
  }
}
```

成功后服务端返回 `session.ready`。在收到 `session.ready` 前，客户端不得执行账号设备自动连接或自动同意。

### 7.2 `device.update`

设备名称、地址、端口、TLS 指纹或能力发生变化时发送。Payload 与 `device.hello` 相同，表示设备声明的完整替换，不是局部更新。

```json
{
  "version": 1,
  "type": "device.update",
  "messageId": "0198c15e-f220-7331-bfe1-010203040507",
  "sentAt": 1786032060000,
  "payload": {
    "name": "Webb 的笔记本",
    "type": "JVM",
    "pathSeparator": "/",
    "appVersion": "1.0.0",
    "capabilities": ["https", "webrtc"]
  }
}
```

服务端校验成功后向同账号其它在线设备广播 `device.updated`。

### 7.3 `presence.sync`

客户端检测到 `revision` 不连续，或需要主动刷新完整在线列表时发送：

```json
{
  "version": 1,
  "type": "presence.sync",
  "messageId": "0198c15e-f220-7331-bfe1-010203040508",
  "sentAt": 1786032070000,
  "payload": {}
}
```

服务端返回 `presence.snapshot`。

## 8. 服务端发送的消息

### 8.1 `session.ready`

确认 `device.hello` 成功，并返回当前账号的其它在线设备：

```json
{
  "version": 1,
  "type": "session.ready",
  "messageId": "0198c15e-f220-7444-8100-111111111111",
  "requestId": "0198c15e-f220-7331-bfe1-010203040506",
  "sentAt": 1786032000100,
  "revision": 8,
  "payload": {
    "sessionId": "0198c15e-f220-7f01-9b10-aabbccddeeff",
    "deviceKey": "device-f9bc1a",
    "heartbeatIntervalMs": 20000,
    "heartbeatTimeoutMs": 60000,
    "devices": []
  }
}
```

`devices` 不得包含当前设备自身。

### 8.2 `presence.snapshot`

返回当前完整在线设备列表：

```json
{
  "version": 1,
  "type": "presence.snapshot",
  "messageId": "0198c15e-f220-7444-8100-111111111112",
  "requestId": "0198c15e-f220-7331-bfe1-010203040508",
  "sentAt": 1786032070050,
  "revision": 15,
  "payload": {
    "devices": []
  }
}
```

客户端必须用该列表整体替换本地账号在线设备注册表。

### 8.3 `device.online`

同账号其它设备完成 `device.hello` 后广播：

```json
{
  "version": 1,
  "type": "device.online",
  "messageId": "0198c15e-f220-7444-8100-111111111113",
  "sentAt": 1786032100000,
  "revision": 16,
  "payload": {
    "device": {
      "deviceKey": "device-19ac02",
      "name": "Android 手机",
      "type": "Android",
      "pathSeparator": "/",
      "appVersion": "1.0.0",
      "capabilities": ["https", "webrtc"],
      "sessionId": "0198c15e-f220-7f01-9b10-123456789abc",
      "onlineAt": 1786032100000,
      "lastSeenAt": 1786032100000
    }
  }
}
```

### 8.4 `device.updated`

在线设备声明发生变化时广播，`payload.device` 使用完整服务端在线设备结构。客户端必须整体替换同 `deviceKey` 的旧数据。

### 8.5 `device.offline`

设备主动关闭、心跳超时或网络中断时广播：

```json
{
  "version": 1,
  "type": "device.offline",
  "messageId": "0198c15e-f220-7444-8100-111111111114",
  "sentAt": 1786032200000,
  "revision": 17,
  "payload": {
    "deviceKey": "device-19ac02",
    "sessionId": "0198c15e-f220-7f01-9b10-123456789abc",
    "reason": "heartbeat_timeout"
  }
}
```

收到后客户端必须移除临时账号信任，并停止新的自动连接和自动同意。普通离线不要求中断已经建立且仍健康的设备连接。

### 8.6 `device.revoked`

设备从账号中移除、账号会话被管理员撤销或设备凭证失效时发送：

```json
{
  "version": 1,
  "type": "device.revoked",
  "messageId": "0198c15e-f220-7444-8100-111111111115",
  "sentAt": 1786032300000,
  "revision": 18,
  "payload": {
    "deviceKey": "device-19ac02",
    "reason": "removed_from_account"
  }
}
```

客户端必须立即：

1. 移除该设备的临时账号信任；
2. 撤销由账号自动同意签发的设备访问令牌；
3. 关闭由账号自动信任建立的连接；
4. 保留用户手动配置的永久设备策略，不自动删除。

### 8.7 `error`

```json
{
  "version": 1,
  "type": "error",
  "messageId": "0198c15e-f220-7444-8100-111111111116",
  "requestId": "0198c15e-f220-7331-bfe1-010203040507",
  "sentAt": 1786032060050,
  "payload": {
    "code": "INVALID_DEVICE",
    "message": "设备信息不合法",
    "retryable": false,
    "details": {}
  }
}
```

`message` 用于日志和兜底展示，客户端逻辑必须依据稳定的 `code`，不得解析文案。

## 9. 自动连接规则

客户端只有在以下条件全部满足时才能自动连接：

1. 当前账号 WebSocket 已收到 `session.ready`；
2. 本地“同账号设备自动连接”开关已启用；
3. 目标设备存在于当前账号在线设备注册表；
4. 本机与目标设备至少存在一种共同支持的连接方式；
5. 目标设备没有被本地永久拒绝；
6. 当前没有可复用的活动连接或进行中的连接任务。

为避免双方同时连接，v1 使用以下确定性发起规则：

```text
localDeviceKey < remoteDeviceKey 的一方负责发起连接
```

比较方式为 UTF-8 字节字典序。单客户端同时自动连接任务不得超过 2 个；失败后建议使用 `1s、2s、5s、10s、30s` 退避，并加入 `0..500ms` 随机抖动。目标离线、被撤销或用户关闭自动连接后停止重试。

连接方式建议按以下顺序选择：

1. 同一局域网且 HTTPS Endpoint 可达时优先 HTTPS；
2. HTTPS 不可达且双方支持 WebRTC 时使用现有官方 WebRTC 信令；
3. 均不可用时只保留在线展示，不发起连接。

## 10. 自动同意规则

账号在线成员不能绕过永久拒绝、TLS 校验或本地权限角色。接收连接请求时按以下顺序判断：

```text
本地永久拒绝
→ 传输身份校验失败
→ 已验证账号在线成员且本地开关开启
→ 原有单设备策略
→ 原有全局自动授权策略
→ 人工确认
```

### 10.1 HTTPS 连接

HTTPS 自动同意必须同时满足：

- 请求中的设备 ID 等于在线成员的 `deviceKey`；
- 请求设备的 TLS 指纹等于在线成员的 `httpsEndpoint.tlsFingerprintSha256`；
- 实际连接过程中观察到的证书指纹符合现有证书校验规则；
- 在线成员 `sessionId` 仍有效。

只匹配设备 ID 不得自动同意。

### 10.2 WebRTC 连接

WebRTC 自动同意必须同时满足：

- 连接来自官方账号认证的 WebRTC 信令通道；
- 信令 Peer ID 等于在线成员的 `deviceKey`；
- 在线成员 `sessionId` 仍有效。

自建 WebRTC 房间或无账号鉴权的 `/ws` 房间即使使用相同设备 ID，也不得触发账号自动同意。

### 10.3 权限与令牌

- 自动同意后仍使用现有设备角色签发短期访问令牌；
- 使用本地“同账号自动授权角色”，不得接受远端声明的角色；
- 账号在线成员信息本身不是文件访问令牌；
- 账号自动信任产生的授权必须标记来源，以支持 `device.revoked` 后定向撤销。

## 11. 会话与成员一致性

### 11.1 重复设备连接

同一账号下同一个 `deviceKey` 只允许一个活动 WebSocket。新连接完成 `device.hello` 后：

1. 服务端关闭旧连接，关闭码为 `4001`；
2. 旧连接收到原因 `SESSION_REPLACED`；
3. 服务端保留同一成员并广播一次 `device.updated`，避免产生不必要的离线/上线抖动。

### 11.2 Revision

服务端对每个账号维护单调递增的在线成员 `revision`。以下消息必须携带 revision：

- `session.ready`
- `presence.snapshot`
- `device.online`
- `device.updated`
- `device.offline`
- `device.revoked`

客户端发现事件 revision 不是上一版本加一时，必须暂停新的自动动作并发送 `presence.sync`。收到完整快照后再恢复。

### 11.3 心跳

- 使用 WebSocket Ping/Pong 控制帧，不要求业务 JSON 心跳；
- 建议服务端每 20 秒发送 Ping；
- 60 秒未收到 Pong 时判定超时；
- 客户端自身账号 WebSocket 断开后必须立即清空在线成员注册表，并暂停新的账号自动连接和自动同意。

## 12. 错误码与关闭码

### 12.1 业务错误码

| code | 说明 | 是否建议重试 |
| --- | --- | --- |
| `INVALID_MESSAGE` | JSON 或通用字段不合法 | 否 |
| `UNSUPPORTED_PROTOCOL_VERSION` | 不支持消息中的协议版本 | 升级客户端后重试 |
| `UNSUPPORTED_MESSAGE_TYPE` | 不支持的消息类型 | 否 |
| `INVALID_DEVICE` | 设备声明字段不合法 | 修正后重试 |
| `DEVICE_KEY_MISMATCH` | 消息身份与握手设备不一致 | 否 |
| `HELLO_ALREADY_SENT` | 同一连接重复发送 hello | 否 |
| `HELLO_REQUIRED` | hello 前发送了其它业务消息 | 否 |
| `REVISION_CONFLICT` | 客户端状态版本不可用 | 发送 `presence.sync` |
| `RATE_LIMITED` | 发送频率超限 | 是 |
| `INTERNAL_ERROR` | 服务端内部错误 | 是 |

### 12.2 WebSocket 关闭码

| code | 名称 | 使用场景 |
| --- | --- | --- |
| `1000` | Normal Closure | 客户端正常退出 |
| `1003` | Unsupported Data | 二进制帧或不支持的数据格式 |
| `1007` | Invalid Payload | JSON 无法解析 |
| `1008` | Policy Violation | 鉴权状态、身份或速率策略违规 |
| `1009` | Message Too Big | 消息超过大小限制 |
| `1011` | Internal Error | 服务端内部异常 |
| `4001` | Session Replaced | 同设备的新连接替换旧连接 |
| `4002` | Account Session Expired | 账号 Token 过期且无法续期 |
| `4003` | Device Revoked | 当前设备已从账号移除 |

## 13. 限制

v1 建议服务端采用以下默认限制：

| 项目 | 默认值 |
| --- | --- |
| 单消息最大大小 | 16 KiB |
| 单账号在线设备数 | 16 |
| 单设备活动连接数 | 1 |
| hello 超时 | 5 秒 |
| 心跳间隔 | 20 秒 |
| 心跳超时 | 60 秒 |
| 单连接消息速率 | 每秒 10 条，突发 20 条 |

超过单账号在线设备数时，服务端握手返回 `429 Too Many Requests`，不得随机踢出已有设备。

## 14. 安全要求

1. 生产环境只允许 WSS，并验证完整证书链和主机名。
2. 服务端必须按 Token 解析账号，禁止相信客户端提交的账号 ID。
3. 服务端必须校验设备属于当前账号，并将发送者身份绑定到 WebSocket 会话。
4. 服务端生成 `device.online` 等成员事件，禁止客户端自行广播成员事件。
5. 账号、访问令牌和请求签名不得出现在业务消息、错误详情或普通日志中。
6. 浏览器客户端必须执行 Origin 白名单校验。
7. 必须限制消息大小、消息频率、账号连接数和字段长度。
8. `X-Nonce` 在允许的时间窗口内只能使用一次，防止握手重放。
9. HTTPS 自动同意必须绑定 TLS 指纹；仅有设备 ID 不构成可信身份。
10. 用户退出账号后，客户端必须关闭 WebSocket、清空在线注册表并撤销账号来源授权。

## 15. 版本兼容

- v1 客户端必须忽略 JSON 中的未知字段；
- v1 客户端必须忽略服务端发送的未知事件类型；服务端对客户端发送的未知消息类型返回 `UNSUPPORTED_MESSAGE_TYPE`；
- 新增可选字段和服务端事件类型属于兼容变更；
- 修改既有字段含义、类型或必填性属于破坏性变更；
- 破坏性变更使用新端点 `/api/v2/user/devices/ws` 和新子协议；
- 服务端遇到不支持的 `version` 时返回 `UNSUPPORTED_PROTOCOL_VERSION` 并关闭连接；
- v1 服务端至少保留一个稳定版本周期后才能停止支持。

## 16. 客户端落地建议

客户端建议新增临时 `AccountDevicePresenceRegistry`，并保持以下边界：

- `session.ready` / `presence.snapshot`：整体替换在线成员；
- `device.online` / `device.updated`：按 `deviceKey` 更新；
- `device.offline`：移除临时信任并停止重试；
- `device.revoked`：移除临时信任、撤销账号来源令牌并关闭连接；
- 账号在线成员不得直接写入数据库的永久 `AUTO_CONNECT`；
- 实际连接继续调用现有 `DeviceState.connect()`；
- 实际批准继续复用现有设备角色和访问令牌签发流程。

### 16.1 本机启用开关

客户端在文件共享设置中提供“同账号设备自动连接与授权”开关，设置键为
`settings.fileShare.accountDeviceAutoConnectEnabled`，默认值为 `false`。该开关是设备本机安全设置，
不加入 Pro 设置同步白名单；用户需要在每台可信设备上分别开启。未登录时可以预先开启，但客户端不得申请票据或建立 WebSocket，登录会话有效后才开始连接。

关闭开关、退出账号或切换账号时，客户端立即关闭账号设备 WebSocket、取消待处理的自动连接、清空在线注册表，并撤销依赖本次账号会话产生的临时授权。永久拒绝规则始终优先，账号设备在线状态不得写入永久允许或 `AUTO_CONNECT`。

设置页面至少区分以下状态：等待登录、申请票据/连接中、已在线、退避重试、需要重新登录、当前设备已撤销、协议版本不受支持。认证失败、设备撤销和协议不兼容属于阻断状态，同一凭据下不自动重试；网络瞬时错误使用有界退避重连，并在每次重连前申请新的单次票据。

### 16.2 自动连接与自动授权身份绑定

- 只有权威在线快照中的其它同账号设备才可进入自动连接或自动授权流程；Revision 断档后暂停自动操作，直到完整快照恢复权威状态。
- HTTPS 自动授权同时匹配已注册 `deviceKey` 与规范化后的 TLS SHA-256 指纹；仅匹配设备 ID 不足以自动授权。
- WebRTC 自动授权只接受官方账号信令控制器中已经验证的对等设备身份；普通房间和自定义信令继续沿用原手动流程。
- 设备离线时取消该设备的待处理自动动作；设备撤销时还要终止依赖临时账号信任的连接并撤销临时令牌。
- 自动连接按设备去重，双方以稳定设备键确定唯一发起方，并限制并发及单设备重试次数，避免双向连接和重连风暴。

建议至少覆盖以下测试：

1. 不同账号设备互不可见；
2. 伪造 `deviceKey` 无法建立会话；
3. 重复设备连接正确替换旧会话；
4. Revision 丢失后能通过快照恢复；
5. HTTPS 设备 ID 相同但 TLS 指纹不同不能自动批准；
6. 无鉴权 WebRTC 房间不能触发账号自动批准；
7. 永久拒绝优先于账号自动批准；
8. 设备被移除后及时撤销账号来源授权；
9. WebSocket 重连不会产生重复连接风暴；
10. 未知字段不会破坏 v1 客户端解析。
