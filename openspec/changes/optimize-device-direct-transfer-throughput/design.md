## Context
设备直连文件复制已经完成 raw byte 与 Raw TLS 改造，热路径主要由 `PathRouteClient`、`FileRouteClient`、`HttpFileTransferStatusProvider` 和通用 `DeviceTransportPipeline` 承担。当前瓶颈更像是客户端调度、in-flight 上限和读写耦合，而不是 wire format。

## Goals
- 在不改变现有 HTTP API 与 TLS 信任语义的前提下提升设备直连复制吞吐。
- 通过更深流水线、较大的读缓冲和更积极的 status 推荐值提高链路利用率。
- 保留明确内存预算、busy + retry backoff、暂停/取消和断连检查。

## Non-Goals
- 不改变 `/api/files/read-bytes`、`/api/files/write-bytes`、`/api/share/read-bytes` 的路径、请求体或响应体协议。
- 不调整 WebRTC/RPC data channel 传输策略。
- 不放大 Share、WebRTC/RPC 或通用 HTTP/Share 分片上限；设备直连 HTTP byte-route 可在同一协议字段下使用更大的专用上限。

## Approach
- `DeviceTransportPipelineConfig` 从单一 `pipelineDepth` 扩展为 `readParallelism`、`writeParallelism` 和 `queueDepth`，并保留 `pipelineDepth` 作为兼容构造参数。
- HTTP 设备复制使用 128MB in-flight 预算，但客户端默认并发上限收敛为 12 路。进一步提速时，设备直连 byte-route 单块从 8MB 提高到 16MB，实际并发会被 128MB 预算自动压到约 8 路，减少请求数而不是继续堆高总 in-flight 内存。
- `HttpFileTransferStatusProvider` 在低压力时推荐 `MAX_CONCURRENT_FILE_CHUNKS=64`，压力达到最大并发附近才逐步降级并设置 busy/retry。
- raw byte 读取缓冲保持在 2MB；服务端文件响应块保持 1MB，避免上一轮 4MB 对齐带来的等待更久和内存峰值增大。
- Raw TLS 服务端从单请求连接改为 HTTP/1.1 keep-alive：每个 accepted TLS socket 在同一连接上循环解析后续请求，并按请求 `Connection` 语义决定是否关闭。
- keep-alive 只改变连接生命周期，不改变 `/api/files/read-bytes`、`/api/files/write-bytes` 或 `/api/share/read-bytes` 的请求/响应协议。
- `/api/files/read-bytes` 与 `/api/files/write-bytes` 服务端使用设备直连专用 16MB 校验和 status header；Share 路由仍默认发布 8MB，避免 Share 客户端被错误推荐到更大的 range。
- 写入偏移继续优先使用显式 `blockStartOffset`。旧客户端缺少该字段时，服务端仍按历史 8MB `blockIndex` 解释偏移，保证设备直连服务端接受 16MB 后不破坏老版本 8MB 分片写入。
- `FileState` 与 `Device` 中的跨实现传输管线同步使用设备直连 16MB 上限；只有 WebRTC/RPC 继续走较小的专用 data channel 配置，避免 UI/恢复流程把 HTTP 直连推荐值压回 8MB。
- 大文件下载使用 `readBytesRangeChunks + writeByteRanges` 流式落盘；8MB 以内的小文件保留单 range 快路径，避免为很小的省拷贝收益引入额外 flow 调度。
- 设备到设备的大文件复制使用 `DeviceTransportPipeline`，让源设备读取和目标设备写入在有界队列内重叠，避免每个 chunk 必须完整读完再开始写。
- 本地上传的大文件分片调度改为固定 worker queue，避免原先“达到并发上限后每 10ms 轮询 completed job”的调度空窗。
- 单个大文件设备到设备复制使用源读、目标写独立 semaphore，充分利用两条 HTTP 连接；目录复制仍使用共享任务级 semaphore，避免多文件并发时请求数失控。
