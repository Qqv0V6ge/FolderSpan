# WebRTC 信令服务器（WS/WSS）

> 当前仓库仅保留 `server` 模块骨架、文档与配置，源码实现已移除。

本模块定义基于 Ktor 的 WebRTC 信令服务协议，只使用 WSS 作为信令通道，客户端通过 `wss://<host>:<port>/ws` 连接。服务端只做房间管理、权威会话身份盖章、消息路由与轻量状态维护，不保存 SDP/ICE。当前仓库没有服务端源码，部署方必须实现下述权威身份语义；不提供该语义的旧服务器会被客户端 fail closed 拒绝。

## 快速开始

### 1) 准备 TLS 证书
WSS 必须配置 TLS 证书。以下示例生成本地自签名证书（PKCS12）：

```bash
keytool -genkeypair \
  -alias folderspan \
  -keyalg RSA -keysize 2048 -validity 3650 \
  -storetype PKCS12 \
  -keystore server/keystore.p12 \
  -storepass changeit -keypass changeit \
  -dname "CN=localhost, OU=FolderSpan, O=FolderSpan, L=Local, S=Local, C=US" \
  -noprompt
```

> `server/keystore.p12` 已加入 `.gitignore`，不会提交到仓库。

### 2) 配置 `server/config.json`
服务启动时从 `server/config.json` 读取配置（运行目录在 `server/` 时也可使用 `config.json`）。  
```json
{
  "host": "0.0.0.0",
  "port": 8443,
  "tls": {
    "enabled": true,
    "keystorePath": "keystore.p12",
    "keystorePassword": "changeit",
    "privateKeyPassword": "changeit"
  },
  "limits": {
    "roomMaxMembers": 16,
    "roomIdleTimeoutMs": 600000,
    "messageMaxBytes": 65536,
    "rateLimitPerSecond": 30
  },
  "heartbeat": {
    "pingIntervalMs": 20000,
    "timeoutMs": 60000
  }
}
```

- `tls.keystorePath` 支持 JKS/PKCS12；路径相对于 `server/config.json` 所在目录。
- `tls.enabled` 必须为 `true`；客户端不接受 `ws://` 降级。

### 3) 启动

```bash
./gradlew :server:run
```

服务启动后，使用 `wss://<host>:<port>/ws` 连接。

## 协议总览

- 传输层：WebSocket over TLS（WSS）。
- 路径：固定 `/ws`。
- 消息格式：JSON。
- 身份标识：使用 `SocketDevice.id` 作为唯一标识；不再使用 `userId`。
- 房间号：**base64url 256-bit**（32 字节）随机字符串。
- 服务器只做：房间管理、消息路由、轻量状态；不保存 SDP/ICE。

## TURN 临时凭据接口

官方房间客户端会在连接前以及凭据临近过期时调用：

```http
POST /api/v1/webrtc/turn-credentials
Authorization: Bearer <account-token>
Content-Type: application/json

{"roomId":"<base64url-256-bit-room-id>","ttlSeconds":600}
```

服务端必须验证账号、设备和房间访问权限，将请求有效期限制为最多 24 小时（建议 10 分钟），然后使用仅保存在服务端的 coturn `static-auth-secret` 生成临时用户名和密码。主密钥不得返回客户端、写入响应日志或放入同步数据。

成功响应：

```json
{
  "code": 0,
  "data": {
    "scope": "<与请求相同的 roomId>",
    "urls": ["turn:turn.example.com:3478", "turns:turn.example.com:5349"],
    "username": "<expiry-unix-seconds>:<account-id>:<room-id>",
    "credential": "<base64-hmac-sha1>",
    "expiresAtEpochSeconds": 1710000600
  }
}
```

客户端会拒绝房间范围不匹配、少于 60 秒即过期、超过 24 小时、包含控制字符、内嵌 URL 凭据或不是 `turn:`/`turns:` 的响应。临时凭据仅在内存中使用，不写入 WebRTC 房间数据库或账号同步快照。

## 消息字段（通用）

所有消息均为 JSON，对应字段含义如下：

- `type`: 消息类型（字符串）
- `roomId`: 房间号（base64url 256-bit）
- `senderSessionId`: 服务端为当前 WebSocket 连接生成的 opaque 会话 ID；客户端发送时必须省略，服务端转发或广播前必须覆盖
- `from`: 发送者 `SocketDevice`
- `to`: 接收者 `SocketDevice`（点对点路由，仅 `offer/answer/ice` 必填）
- `ts`: 客户端发送时间戳（毫秒）

### SocketDevice 结构
服务端只依赖 `id` 做路由，`name/type` 用于展示。其它字段可空。示例：

```json
{
  "id": "device-1",
  "name": "My Laptop",
  "pathSeparator": "/",
  "host": "192.168.1.2",
  "port": 0,
  "type": "JVM",
  "connectType": "New"
}
```

## 加入与成员同步

客户端加入房间。客户端不得填写 `senderSessionId`：

```json
{ "type": "join", "roomId": "<roomId>", "from": { ...SocketDevice }, "ts": 1710000000000 }
```

服务端为每次 WebSocket 加入生成新的、至少 128 bit 随机 `senderSessionId`，并在 `joined` 中返回：

```json
{ "type": "joined", "roomId": "<roomId>", "senderSessionId": "<serverSessionId>", "from": { ...SocketDevice }, "peers": [ ... ], "ts": 1710000000000 }
```

客户端在收到带合法 `senderSessionId` 的 `joined` 前不得进入审批、offer、answer 或 ICE 流程；缺失、过短、过长或同一连接内变更的会话 ID 都会导致客户端关闭房间连接。

其它成员收到新成员加入：

```json
{ "type": "peer-joined", "roomId": "<roomId>", "senderSessionId": "<joiningServerSessionId>", "from": { ...SocketDevice }, "ts": 1710000000000 }
```

成员离开（主动发送或断线）：

```json
{ "type": "leave", "roomId": "<roomId>", "ts": 1710000000000 }
```

其它成员收到离开通知：

```json
{ "type": "peer-left", "roomId": "<roomId>", "senderSessionId": "<departingServerSessionId>", "from": { ...SocketDevice }, "ts": 1710000000000 }
```

`peer-left.senderSessionId` 必须是被清理连接的服务端会话 ID。接收方仅清理当前 `remoteSignalingSessionId` 完全匹配的 peer；缺失、非法或旧会话的离线通知均被忽略。

## WebRTC 交换（点对点）

```json
{ "type": "offer", "roomId": "<roomId>", "from": { ... }, "to": { ... }, "sdp": "...", "ts": 1710000000000 }
{ "type": "answer", "roomId": "<roomId>", "from": { ... }, "to": { ... }, "sdp": "...", "ts": 1710000000000 }
{ "type": "ice", "roomId": "<roomId>", "from": { ... }, "to": { ... }, "candidate": { /* RTCIceCandidate */ }, "ts": 1710000000000 }
```

- 服务器只按规范化后的 `to.id` 转发，不解析 SDP/ICE。
- 服务端必须用已认证 WebSocket 会话保存的设备覆盖 `from`，用目标会话保存的设备规范化 `to`，并用发送连接的服务端会话 ID 覆盖 `senderSessionId`。
- 客户端提供的 `from`、`to` 展示字段或 `senderSessionId` 不是身份依据；空白/带首尾空格的 ID 别名必须拒绝。

## 控制与心跳

客户端可发送：

```json
{ "type": "ping" }
```

服务端响应：

```json
{ "type": "pong", "roomId": "<roomId>", "ts": 1710000000000 }
```

同时服务端还会使用 WebSocket 级别的 `ping/pong` 进行心跳；超时断开并广播 `peer-left`。

## 错误消息

```json
{ "type": "error", "roomId": "<roomId>", "code": "SOME_CODE", "message": "...", "ts": 1710000000000 }
```

当前错误码：
- `INVALID_MESSAGE`：消息格式不正确或字段缺失。
- `INVALID_ROOM_ID`：房间号不符合 base64url 256-bit。
- `ALREADY_JOINED`：重复 join。
- `NOT_JOINED`：未 join 就发送其它消息。
- `ROOM_FULL`：房间已满（`roomMaxMembers`）。
- `ROOM_NOT_FOUND`：房间不匹配。
- `PEER_NOT_FOUND`：目标 peer 不存在。
- `RATE_LIMIT`：超出速率限制。
- `MESSAGE_TOO_LARGE`：超出消息大小限制。
- `SESSION_IDENTITY_REQUIRED`：服务端无法生成或盖章权威会话 ID。

> 对于 `RATE_LIMIT` / `INVALID_MESSAGE` / `INVALID_ROOM_ID` / `ALREADY_JOINED` 等严重违规，服务端会发送 `error` 后关闭连接。

### 错误码对照表

| code | 说明 | 触发场景 | 是否断开连接 |
| --- | --- | --- | --- |
| INVALID_MESSAGE | 消息格式错误或字段缺失 | JSON 解析失败、必填字段缺失、`from.id` 不匹配 | 是 |
| INVALID_ROOM_ID | 房间号非法 | `roomId` 不是 base64url 256-bit | 是 |
| ALREADY_JOINED | 重复加入 | 已加入房间后再次 `join` | 是 |
| NOT_JOINED | 未加入 | 未 `join` 就发送 `offer/answer/ice/leave` | 是 |
| ROOM_FULL | 房间已满 | 超过 `roomMaxMembers` | 是 |
| ROOM_NOT_FOUND | 房间不匹配 | 发送消息的 `roomId` 与已加入房间不一致 | 是 |
| PEER_NOT_FOUND | 目标不存在 | `to.id` 不在房间成员中 | 否 |
| RATE_LIMIT | 触发限流 | 超过 `rateLimitPerSecond` | 是 |
| MESSAGE_TOO_LARGE | 消息过大 | 超过 `messageMaxBytes` | 是 |
| SESSION_IDENTITY_REQUIRED | 权威会话身份不可用 | 无法生成、覆盖或验证 `senderSessionId` | 是 |

## 房间与连接策略

- **加入规则**：首次 `join` 会创建房间。
- **重复 id**：同一房间内 `SocketDevice.id` 重复，旧连接被踢下线；先广播带旧连接权威 `senderSessionId` 的 `peer-left`，再广播带新连接权威 ID 的 `peer-joined`。
- **成员同步**：新成员加入后收到 `joined`（含 peers），旧成员收到 `peer-joined`。
- **离开/断线**：广播 `peer-left`。
- **空房间清理**：空房间超过 `roomIdleTimeoutMs` 会被移除。

## 客户端连接流程（建议）

1. 连接 `wss://<host>:<port>/ws`
2. 发送 `join`
3. 收到带服务端 `senderSessionId` 的 `joined`，保存本地信令会话身份并遍历 `peers`
4. 选定 offerer：`if (myDeviceId < peerId) I am offerer`
5. offerer 发送 `offer`，对端回 `answer`
6. 双方 `onicecandidate` 发送 `ice`
7. 收到 `peer-left` 或 WS 断开 → 关闭对应 `PeerConnection`

### 示例客户端握手时序图

```mermaid
sequenceDiagram
    participant A as Client A
    participant S as Signaling Server
    participant B as Client B

    A->>S: WebSocket Connect (wss://host:port/ws)
    A->>S: join(roomId, from=A)
    S-->>A: joined(session=A1, peers=[])

    B->>S: WebSocket Connect
    B->>S: join(roomId, from=B)
    S-->>B: joined(session=B1, peers=[A])
    S-->>A: peer-joined(session=B1, from=B)

    Note over A,B: Offerer rule: lower device id offers
    A->>S: offer(to=B)
    S-->>B: offer(from=A)
    B->>S: answer(to=A)
    S-->>A: answer(from=B)

    A->>S: ice(to=B)
    S-->>B: ice(from=A)
    B->>S: ice(to=A)
    S-->>A: ice(from=B)

    B->>S: leave
    S-->>A: peer-left(session=B1, from=B)
```

## 安全与限制

- 仅支持 WSS（TLS 必须正确配置）
- 每次连接使用新生成的服务端会话 ID；服务端覆盖所有客户端自声明的 `senderSessionId/from/to`
- 未实现权威会话盖章的旧 WSS 服务端不兼容，客户端会在 `joined` 阶段 fail closed
- 房间号必须为 base64url 256-bit 随机串
- 限制项：
  - `roomMaxMembers`
  - `roomIdleTimeoutMs`
  - `messageMaxBytes`
  - `rateLimitPerSecond`
  - `pingIntervalMs` / `timeoutMs`

> 房间号泄露即意味着可加入；当前无鉴权。

## 备注

- 服务端不存储 SDP/ICE。
- 所有状态仅保存在内存，服务重启后消失。
