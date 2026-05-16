## Context
Share 的 `/api/share/read-bytes` 已经在成功时直接返回 octet-stream，并通过 `respondBytesWriter` 分块写出。普通设备 `/api/files/read-bytes` 和 `/api/files/write-bytes` 仍把字节数组放进 protobuf，导致大块读写有额外编码和内存峰值。普通 HTTP 不提供 TLS 时，文件内容 body 还必须保留应用层加密，避免抓包看到明文。

## Goals / Non-Goals
- Goals: 普通 HTTP 文件读写成功数据面改为 octet-stream 承载的加密帧流；保留失败 protobuf 语义；复用现有鉴权、权限、范围校验与传输状态 header。
- Goals: 复制管线使用 bounded range 并发和单文件句柄偏移写入，降低请求数和内存占用。
- Goals: `/api/share/read-bytes` 使用相同加密帧流，确保设备间 Share 文件内容不以明文 HTTP body 传输。
- Goals: 设备 HTTP API 与设备间 Share API 的业务参数、请求 body 和响应 body 均使用应用层加密；没有业务参数的请求也发送加密空请求体，避免空 body 成为例外。
- Non-Goals: 不改变 WebRTC RPC wire format；不保留旧 protobuf `ByteArray` 成功响应兼容。
- Non-Goals: 不在本变更中改造浏览器直链下载为前端密钥解密流程；直链下载需要 HTTPS 或额外的浏览器端密钥协议。

## Decisions
- `/api/files/read-bytes` 请求体仍为 `CryptoProtoBuf.encode(ReadBytesRequest)`，成功响应为 `application/octet-stream` 加密帧流，服务端设置 `Cache-Control: no-cache`、`X-FileManager-Encrypted-Stream: v1`、`X-FileManager-Plain-Content-Length` 和 `X-FileManager-Transfer-*`。
- `/api/files/write-bytes` 请求体为 `application/octet-stream` 加密帧流，header `X-FileManager-Write-Bytes-Request` 携带 `Base64(CryptoProtoBuf.encode(WriteBytesStreamRequest))`，并要求 `X-FileManager-Encrypted-Stream: v1`。
- 加密帧格式为 `Int32 encryptedLength + SymmetricCrypto.encrypt(plainFrame)`，每个明文帧最大 4MB；接收端逐帧解密并校验累计明文长度等于声明长度。4MB 帧在 8MB range 内最多产生两个加密帧，减少高速局域网传输时的 AES 初始化和 IV 生成次数，同时保持内存受控。
- 业务 API 参数不得放在 URL path/query；`/api/bookmarks/list`、`/api/bookmarks/update`、`/api/bookmarks/delete`、`/api/paths/rootPaths` 和 `/api/share/disconnect` 使用 `CryptoProtoBuf` 请求体承载参数或 `EmptyRequest`。
- `DeviceFileService` 暴露 prepare helper，只做鉴权、权限和范围校验；HTTP raw route 使用 helper 后再直接流式读写文件。
- 客户端高频分片读写在没有 `requestId` / `batchId` 时不登记到 `HttpClientRequestRegistry`，避免热路径额外调度。

## Risks
- 这是 breaking wire format 变更，旧客户端不能再按 protobuf `ByteArray` 解码成功响应。
- 加密帧 write 如果请求体解密后的明文长度和声明长度不一致，服务端可能已经写入部分范围；该场景按失败返回并由上层重试/恢复处理。
- `Content-Length` 不再等于明文范围长度；客户端必须使用 `X-FileManager-Plain-Content-Length` 和解密后的累计长度校验。
