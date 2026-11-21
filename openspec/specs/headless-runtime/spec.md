# headless-runtime Specification

## Purpose
提供由 FolderSpanHeadless 提供的无窗口 Rust 平台能力服务，托管 Web 资源并管理受鉴权会话所属的原生资源；共享业务运行在客户端。

## Requirements
### Requirement: Headless process starts only platform infrastructure
Headless Runtime SHALL 仅启动日志、鉴权、静态资源与平台 HTTP 监听，不依赖共享 UI 模块，不创建业务数据库、TaskState、SyncState、DeviceState、FileShareState 或账号业务调度器。宿主 SHALL 提供管理协议约定的文件、网络、TLS 和监听能力。Desktop SHALL 保留本地业务生命周期。

#### Scenario: Start without a browser
- **WHEN** Headless Runtime 完成启动且没有浏览器登录
- **THEN** Web HTTP 服务可接受登录
- **AND** 不运行任务、同步或分享业务调度器，不出现窗口或托盘

### Requirement: Runtime serves the matching Web distribution
Runtime SHALL 在默认端口 `12043` 提供 HTTP/HTTPS、静态 Web 资源和平台 API，打印可访问的 HTTP 和 HTTPS 地址。内置界面的发行包 SHALL 携带配套 Web 分发；未知资源 SHALL 返回 404，不解释为宿主文件路径。

Web UI 管理监听和 `12043` SHALL 仅属于 Headless Runtime；Desktop、Android、iOS SHALL NOT 启动该管理服务，各客户端共享 DI SHALL NOT 注册宿主 Web UI 服务。原有设备、分享和 MCP 服务 SHALL 保持各自端口。浏览器 SHALL 作为客户端连接 Runtime，不绑定管理端口。

#### Scenario: Open the distribution
- **WHEN** 浏览器访问 Runtime 根路径
- **THEN** 返回配套 Compose Web 登录界面，缺失资源返回 404

#### Scenario: Desktop starts while the Runtime port is occupied
- **WHEN** `12043` 已被占用，Desktop 取得实例锁并启动
- **THEN** Desktop 不尝试绑定 Web UI 管理端口，本地任务、同步和原有业务服务按既有设置启动

### Requirement: Single-instance lock prevents conflicting native listeners
Runtime 与 Desktop SHALL 保留排他实例锁；启动失败或关闭后 SHALL 释放本次取得的锁。后启动实例 SHALL 明确失败，不替换正在运行的实例。

#### Scenario: Another instance owns the lock
- **WHEN** 已有 Desktop 或 Runtime 持有锁
- **THEN** 新进程在绑定端口前失败，现有实例继续运行

### Requirement: Native resources belong to authenticated sessions
每个连接、目录游标、临时目录及监听器 SHALL 归属创建它的会话。登出、租约超时、会话过期、队列溢出和 Runtime 关闭 SHALL 取消关联工作并关闭资源。Runtime SHALL NOT 承诺浏览器关闭后继续业务任务或调度。

#### Scenario: Browser stops polling
- **WHEN** 页面关闭或失联超过平台资源租约
- **THEN** Runtime 释放该会话连接、监听器和临时资源，不继续其业务执行

#### Scenario: Graceful shutdown
- **WHEN** Runtime 收到 SIGINT 或 SIGTERM
- **THEN** 停止接入、撤销会话、释放资源及锁后退出
