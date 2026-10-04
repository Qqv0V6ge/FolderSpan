## Why

Web 与 Runtime 的平台命令、回调、设备控制事件和进度目前分散在 HTTP 请求及多组长轮询中。统一为一条有界双向管理连接，减少轮询续接并明确请求、回调、取消和会话失联的关联语义。

## What Changes

- **BREAKING**：WebSocket 承载平台命令、响应、事件、审批回复及设备控制事件；移除管理长轮询。
- HTTP 保留 bootstrap、登录、静态资源和文件/网络正文传输。宿主设备文件正文保持 Runtime 直传。
- 复用现有端口、TLS、显式平台操作、资源句柄和权限/路径检查；登录令牌在首条 WebSocket 消息显式认证。
- 请求编号关联结果和取消；连接关闭使旧请求失败并释放会话资源，写操作不自动重放。
- 宿主复制进度改为推送；暂停/恢复独立于常态进度报告，保留共享任务的暂停、取消和归档审批。
- Web UI 管理监听仅由 Headless Runtime 创建；移除 Desktop 生命周期和共享 DI 中的宿主 Web UI 服务，原有设备、分享与 MCP 端口保持不变。

## Capabilities

### New Capabilities

- `web-ui-websocket-transport`：有界管理消息、并发请求关联、回调、取消、认证与连接生命周期。

### Modified Capabilities

- `headless-management-api`：管理契约采用 WebSocket，正文仍使用有界 HTTP，事件不再长轮询。
- `web-management-client`：JS/Wasm 共用管理连接，切换和失联终止旧会话，不重放写操作。
- `headless-runtime`：Web UI 管理端口 12043 归属 Headless Runtime，其他客户端不启动该服务。

## Impact

影响 core 的 WebUI 会话、浏览器代理、JVM 管理服务、设备控制和宿主流；复用现有 Ktor WebSocket 依赖。共享业务位置、数据库、设备 wire 协议和外部文件服务协议保持现有契约。需要 JVM 回归、真实 WebSocket/TLS 接入验证及 JS/Wasm、Headless、Desktop 编译。
