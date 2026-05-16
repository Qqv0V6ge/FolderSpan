# Change: Align HTTP File Bytes With Raw Transfer Bodies

## Why
普通设备 HTTP 文件读写仍把文件字节塞进加密 protobuf，和 Share 端点的原始字节流数据面不一致。大文件复制会为热路径支付额外序列化和内存拷贝成本；同时文件内容不能以明文字节流在普通 HTTP 上传输，避免抓包直接看到文件数据。

## What Changes
- **BREAKING** `/api/files/read-bytes` 与 `/api/share/read-bytes` 成功响应改为 `application/octet-stream` 加密帧流，失败响应继续使用 protobuf failure。
- **BREAKING** `/api/files/write-bytes` 请求体改为 `application/octet-stream` 加密帧流，写入元数据放入加密 protobuf Base64 header。
- 普通设备文件复制复用 Share 的 4MB-8MB 自适应 range、最多 16 并发、64MB in-flight 和 1MB 流缓冲策略。
- 文件内容 body 使用现有 `SymmetricCrypto` 按 4MB 明文帧加密，降低高速传输时的加解密调用次数；请求/响应 metadata 继续使用 `CryptoProtoBuf`。
- 设备 HTTP API 与设备间 Share API 的业务参数必须放入加密 protobuf request body；不再把书签 id 等业务参数放在 URL path/query 中，空参数请求也发送加密空请求体。
- WebRTC RPC 继续使用现有 `WriteBytesRequest` / `ReadBytesRequest` 字节数组接口。

## Impact
- Affected specs: `http-file-transfer-status`
- Affected code: `FileRoutes`, `DeviceFileService`, `FileRouteClient`, `PathRouteClient`, `BookmarkRoutes`, `BookmarkRouteClient`, `ShareRoutes`, HTTP protobuf request plugin, request DTOs
