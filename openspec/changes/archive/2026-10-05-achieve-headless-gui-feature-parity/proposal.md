## Why

现有管理通路复制任务、同步、设备和设置业务，还让 Web 与 Desktop 共享宿主业务数据。改为共享业务逻辑 → JS/Wasm actual → HTTP → JVM 平台实现，使 Runtime 只提供平台能力。

## What Changes

- **BREAKING**：移除管理业务命令、快照、状态绑定和 WebSocket；升级管理协议，Web 与 Runtime 配套发布。
- Web 执行业务判断、任务编排和同步调度；关闭浏览器后不保证继续执行。
- 设置、书签、网盘配置、任务及同步记录在浏览器持久化，按规范化 Runtime 地址隔离，不与 Desktop 共用。
- JS/Wasm 共用 HTTP 平台代理；文件和目录、网盘协议、设备连接/发现、分享监听及宿主服务委托 JVM。浏览器交互仍使用浏览器 API。
- 网络 I/O 接口使用 suspend 或 Flow；纯路径运算同步，登录返回宿主路径元数据。
- 采用显式平台请求、二进制范围传输、分批目录及 HTTP 长轮询。会话拥有资源句柄；回调在 Web 执行，以事件编号关联回复。
- 保留鉴权、路径安全、取消、进度和失败语义；写失败不自动重放，不假报本地成功。
- Headless 不依赖共享 UI，不启动业务 State 或调度器；Desktop 保留本地生命周期。

## Capabilities

### New Capabilities
- `headless-gui-feature-parity`：平台能力覆盖及验收清单。

### Modified Capabilities
- `headless-runtime`：平台 HTTP 服务生命周期。
- `headless-management-api`：显式平台操作与会话资源。
- `web-management-client`：浏览器业务执行及目标隔离。

## Impact

影响 core 平台接口及调用方、JS/Wasm actual、Headless 入口、共享状态与登录生命周期；不重新实现业务算法，不引入反射 RPC。全量平台能力补齐后不承诺总代码行数下降。
