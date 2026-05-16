## 1. Specification
- [x] 1.1 新增 raw byte transfer 变更文档与 `http-file-transfer-status` delta。
- [x] 1.2 运行 `openspec validate update-http-file-raw-byte-transfer --strict`。

## 2. Implementation
- [x] 2.1 增加 `WriteBytesStreamRequest` 和写入元数据 header 常量。
- [x] 2.2 将 `DeviceFileService` 拆出读写 prepare/validate helper，并保留 WebRTC 字节数组接口。
- [x] 2.3 将 `/api/files/read-bytes` 成功响应改为 raw octet-stream。
- [x] 2.4 将 `/api/files/write-bytes` 改为 header 元数据加 raw octet-stream 请求体。
- [x] 2.5 将 `FileRouteClient` read/write-bytes 改为 raw 数据面，并新增 range chunk 流式读取。
- [x] 2.6 将 `PathRouteClient` 普通设备复制管线改为 bounded range 并发和 `writeByteRanges()` 偏移写入。
- [x] 2.7 更新 Markdown 索引。
- [x] 2.8 将普通 HTTP 本地到远程、远程到本地、远程到远程补齐显式小文件单次读写分支。
- [x] 2.9 为普通 HTTP 与设备间 Share 的文件内容 body 增加加密帧流读写。
- [x] 2.10 将设备 HTTP 与设备间 Share 的剩余业务参数收敛到加密 request body，移除书签 URL 参数并为空参数请求补加密 body。
- [x] 2.11 将文件加密帧默认大小调至 4MB，减少大文件传输加解密调用次数。

## 3. Verification
- [x] 3.1 运行 `./gradlew :shared:jvmTest`。
- [x] 3.2 运行 `./gradlew :composeApp:jvmTest`。
- [x] 3.3 运行至少 `./gradlew :shared:compileKotlinJvm`，可用时运行 `./gradlew :composeApp:compileKotlinJvm`。
- [x] 3.4 重新运行 OpenSpec、shared JVM 测试和 JVM 编译验证加密帧流。
- [x] 3.5 重新运行 OpenSpec、shared JVM 测试和 Kotlin 编译验证业务参数加密 body 变更。
- [x] 3.6 重新运行 OpenSpec、加密帧测试和相关 Kotlin 编译验证帧大小优化。
