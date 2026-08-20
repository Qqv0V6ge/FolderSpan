# WebRTC 信令服务器（WS/WSS）

> 当前仓库仅保留 `server` 模块骨架、文档与配置，源码实现已移除。

本模块提供基于 Ktor 的 WebRTC 信令服务，只使用 WebSocket 作为信令通道，客户端通过 `ws://<host>:<port>/ws` 或 `wss://<host>:<port>/ws` 连接。服务端只做房间管理、消息路由与轻量状态维护，不保存 SDP/ICE。

## 快速开始

### 1) 准备 TLS 证书（可选）
如需使用 WSS，准备 TLS 证书。以下示例生成本地自签名证书（PKCS12）：

```bash
# 自行选择口令，不要使用仓库示例或常见默认值；生成的 p12 不要提交。
KEYSTORE_PASSWORD="$(openssl rand -base64 24)"
keytool -genkeypair \
  -alias folderspan \
  -keyalg RSA -keysize 2048 -validity 3650 \
  -storetype PKCS12 \
  -keystore server/keystore.p12 \
  -storepass "$KEYSTORE_PASSWORD" -keypass "$KEYSTORE_PASSWORD" \
  -dname "CN=localhost, OU=FolderSpan, O=FolderSpan, L=Local, S=Local, C=US" \
  -noprompt
```

> `server/keystore.p12` 已加入 `.gitignore`，且不得再纳入版本库。口令只放本机配置或环境变量，不要写进已跟踪的 `config.json`。

### 2) 配置 `server/config.json`
服务启动时从 `server/config.json` 读取配置（运行目录在 `server/` 时也可使用 `config.json`）。  
如需 **关闭 TLS 使用 WS**，将 `tls.enabled` 设为 `false` 或移除 `tls` 配置块。

```json
{
  "host": "0.0.0.0",
  "port": 8443,
  "tls": {
    "enabled": true,
    "keystorePath": "keystore.p12",
    "keystorePassword": "<local-only>",
    "privateKeyPassword": "<local-only>"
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
- 关闭 TLS 时使用 `ws://` 连接，**不安全**，仅建议本地/内网测试。

### 3) 启动

```bash
./gradlew :server:run
```

服务启动后，使用：`ws://<host>:<port>/ws` 或 `wss://<host>:<port>/ws` 连接。

## 协议总览

- 传输层：WebSocket over TLS（WSS）。
- 路径：固定 `/ws`。
- 消息格式：JSON。
- 身份标识：使用 `SocketDevice.id` 作为唯一标识；不再使用 `userId`。
- 房间号：**base64url 256-bit**（32 字节）随机字符串。
- 服务器只做：房间管理、消息路由、轻量状态；不保存 SDP/ICE。

## 消息字段（通用）

所有消息均为 JSON，对应字段含义如下：

- `type`: 消息类型（字符串）
- `roomId`: 房间号（base64url 256-bit）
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

客户端加入房间：

```json
{ "type": "join", "roomId": "<roomId>", "from": { ...SocketDevice }, "ts": 1710000000000 }
```

服务端响应加入：

```json
{ "type": "joined", "roomId": "<roomId>", "from": { ...SocketDevice }, "peers": [ ... ], "ts": 1710000000000 }
```

其它成员收到新成员加入：

```json
{ "type": "peer-joined", "roomId": "<roomId>", "from": { ...SocketDevice }, "ts": 1710000000000 }
```

成员离开（主动发送或断线）：

```json
{ "type": "leave", "roomId": "<roomId>", "ts": 1710000000000 }
```

其它成员收到离开通知：

```json
{ "type": "peer-left", "roomId": "<roomId>", "from": { ...SocketDevice }, "ts": 1710000000000 }
```

## WebRTC 交换（点对点）

```json
{ "type": "offer", "roomId": "<roomId>", "from": { ... }, "to": { ... }, "sdp": "...", "ts": 1710000000000 }
{ "type": "answer", "roomId": "<roomId>", "from": { ... }, "to": { ... }, "sdp": "...", "ts": 1710000000000 }
{ "type": "ice", "roomId": "<roomId>", "from": { ... }, "to": { ... }, "candidate": { /* RTCIceCandidate */ }, "ts": 1710000000000 }
```

- 服务器只按 `to.id` 转发，不解析 SDP/ICE。
- `from.id` 必须与已加入的 `SocketDevice.id` 一致。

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

## 房间与连接策略

- **加入规则**：首次 `join` 会创建房间。
- **重复 id**：同一房间内 `SocketDevice.id` 重复，旧连接被踢下线，并广播 `peer-left` / `peer-joined`。
- **成员同步**：新成员加入后收到 `joined`（含 peers），旧成员收到 `peer-joined`。
- **离开/断线**：广播 `peer-left`。
- **空房间清理**：空房间超过 `roomIdleTimeoutMs` 会被移除。

## 客户端连接流程（建议）

1. 连接 `wss://<host>:<port>/ws`
2. 发送 `join`
3. 收到 `joined`，遍历 `peers`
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
    S-->>A: joined(peers=[])

    B->>S: WebSocket Connect
    B->>S: join(roomId, from=B)
    S-->>B: joined(peers=[A])
    S-->>A: peer-joined(from=B)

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
    S-->>A: peer-left(from=B)
```

## 安全与限制

- 仅支持 WSS（TLS 必须正确配置）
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
