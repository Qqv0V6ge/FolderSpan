## Why

Headless 的设备复制正文在宿主与浏览器之间往返，逐块 HTTP 请求限制吞吐量。将文件流作为宿主平台能力直接执行，保留浏览器的审批、任务编排和交互。

## What Changes

- Runtime 执行设备帧收发、流量控制及宿主文件流；浏览器只代理控制操作、权限判断与进度。
- 宿主文件的设备读取、写入和小文件归档直接在 Runtime 传输，不进入管理 HTTP 正文。
- 网页发起的宿主与设备之间复制使用同一能力，并保留暂停、取消、完整性及失败清理。
- 分享下载的宿主文件响应直接由监听器发送。
- 会话资源仍按登录会话回收，不引入宿主任务数据库或同步调度器。

## Capabilities

### New Capabilities
- `host-device-file-streams`：宿主直接执行设备文件流及其生命周期。

### Modified Capabilities
- `web-management-client`：共享业务保留在 Web，设备传输和正文搬运由 Runtime 执行。
- `headless-management-api`：会话平台能力增加设备帧代理、直接文件流与直接分享响应。

## Impact

影响 core 的设备传输接口、JS/Wasm HTTP 平台代理、JVM 平台操作、设备文件复制和分享响应。复用当前设备 wire 协议与共享编解码，不修改持久化格式，不新增依赖。
