# Proposal

## Why

现有「从链接下载」一次只处理一个 URL，完成文件进入临时来源，应用退出后缺少可恢复的断点。用户需要像使用下载管理器一样管理大文件和下载队列，并在新建任务时直接选定本机、其他设备或网络位置作为最终保存地。

## What Changes

- 将工具箱入口升级为「下载管理」，覆盖 Windows、macOS、Linux、Android、iOS 和 Web（JS/Wasm，连接 Headless）。支持新建、稍后启动、排队、暂停、继续、重试、取消和历史记录。
- 每个链接可选择一个可写的 FolderSpan 数据源目录。目标包括运行端本机、已授权的其他设备和已配置的可写网络位置。任务展示目标归属、下载与写入进度，只有目标写入确认后才算完成。
- 支持 HTTP/HTTPS 自动并发分段、断网及重启后续传、文件变化检测和链接失效后的重新授权。根据服务器实际能力显示续传状态。
- 覆盖移动系统分享入口、浏览器主动发送链接和平台可用的后台传输。Web 所在页面关闭后，Headless 继续已授权的下载工作；目标需要会话或用户授权时，任务可停在可恢复状态。
- 保持单任务、单目标语义。执行端接收 URL 内容，在同一任务中交付到所选目标；远程目录通过现有受权文件传输能力写入。

## Capabilities

### New Capabilities

- `manage-url-downloads` — 全平台 HTTP/HTTPS 下载管理、可写数据源目标、动态分段与恢复、目标交付、平台接入和凭据边界。

### Modified Capabilities

- `headless-runtime` — 建立独立于 Web 会话的 URL 下载执行和检查点生命周期。
- `headless-management-api` — 公开受能力发现、所有权和目录权限约束的下载操作。
- `headless-gui-feature-parity` — 明确 URL 下载在 Web 与 Rust 宿主之间的执行归属和契约验证。
- `web-management-client` — 展示与控制所选宿主拥有的下载记录，准确区分宿主路径和浏览器文件。

## Impact

涉及客户端共享下载与文件任务、桌面和移动端平台接入、Web JS/Wasm、Rust Headless 管理协议与文件写入。需要同步开源客户端、适用的 Headless 公开版和 Pro 集成、配套契约测试以及中英文用户文档和相关数据处理说明。
