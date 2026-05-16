## Context
设备直连文件复制已经完成 raw byte 与 Raw TLS 改造，热路径主要由 `PathRouteClient`、`FileRouteClient`、`HttpFileTransferStatusProvider` 和通用 `DeviceTransportPipeline` 承担。当前瓶颈更像是客户端调度、in-flight 上限和读写耦合，而不是 wire format。

## Goals
- 在不改变现有 HTTP API 与 TLS 信任语义的前提下提升设备直连复制吞吐。
- 通过更深流水线、较大的读缓冲和更积极的 status 推荐值提高链路利用率。
- 保留明确内存预算、busy + retry backoff、暂停/取消和断连检查。

## Non-Goals
- 不改变 `/api/files/read-bytes`、`/api/files/write-bytes`、`/api/share/read-bytes` 的路径、请求体或响应体协议。
- 不调整 WebRTC/RPC data channel 传输策略。
- 不继续放大 8MB 单块上限。

## Approach
- `DeviceTransportPipelineConfig` 从单一 `pipelineDepth` 扩展为 `readParallelism`、`writeParallelism` 和 `queueDepth`，并保留 `pipelineDepth` 作为兼容构造参数。
- HTTP 设备复制使用 128MB in-flight 预算，但客户端默认并发上限收敛为 12 路。8MB chunk 下实际约 96MB in-flight，保留余量给 TLS、文件 IO 和队列预取，避免 16 路并发在低端设备上触发 CPU/GC 反压。
- `HttpFileTransferStatusProvider` 在低压力时推荐 `MAX_CONCURRENT_FILE_CHUNKS=64`，压力达到最大并发附近才逐步降级并设置 busy/retry。
- raw byte 读取缓冲提升到 2MB，并让 `FileRouteClient` 与 `HttpShareRouteClientManager` 使用同一策略。
- 大文件下载使用 `readBytesRangeChunks + writeByteRanges` 流式落盘；8MB 以内的小文件保留单 range 快路径，避免为很小的省拷贝收益引入额外 flow 调度。
