## MODIFIED Requirements

### Requirement: Runtime serves the matching Web distribution
Runtime SHALL 在默认端口 `12043` 提供 HTTP/HTTPS、静态 Web 资源和平台 API，打印 HTTPS 优先的可访问地址。生产发行 SHALL 嵌入对应协议版本的 Web 分发；未知资源 SHALL 返回 404，不解释为宿主文件路径。

Web UI 管理监听和 `12043` SHALL 仅属于 Headless Runtime；Desktop、Android、iOS SHALL NOT 启动该管理服务，各客户端共享 DI SHALL NOT 注册宿主 Web UI 服务。原有设备、分享和 MCP 服务 SHALL 保持各自端口。浏览器 SHALL 作为客户端连接 Runtime，不绑定管理端口。

#### Scenario: Open the distribution
- **WHEN** 浏览器访问 Runtime 根路径
- **THEN** 返回配套 Compose Web 登录界面，缺失资源返回 404

#### Scenario: Desktop starts while the Runtime port is occupied
- **WHEN** `12043` 已被占用，Desktop 取得实例锁并启动
- **THEN** Desktop 不尝试绑定 Web UI 管理端口，本地任务、同步和原有业务服务按既有设置启动
