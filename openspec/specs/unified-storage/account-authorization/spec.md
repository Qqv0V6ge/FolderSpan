# unified-storage/account-authorization Specification

## Purpose

定义云盘账号授权、凭据安全存储、令牌刷新与移除，以及桌面和 Runtime 之间隔离账号引用的契约。

## Requirements

按用户 2026-11-01 指示，Microsoft（OneDrive/SharePoint）从本次统一存储功能中彻底移除，包括入口、实现、授权与配置。 Google Drive、Dropbox 的真实授权仍属本次验收。以下产品授权契约保留。

### Requirement: 官方应用授权与运行端归属

系统 SHALL 使用 FolderSpan 官方 Web 应用和已注册服务端回调配置发起授权，桌面端与 Headless SHALL 以执行端 S256 证明及浏览器确认绑定授权结果。Web 的授权交换、刷新与长期凭据 SHALL 由已选择的 Headless Runtime 管理；桌面端 SHALL 使用平台及服务商支持的授权方式，保密客户端凭据 SHALL 仅存在服务端。

#### Scenario: 配置未就绪

- **WHEN** 某服务商缺少当前平台的官方应用配置
- **THEN** 系统明确显示配置未就绪，不发起无效授权、不伪造连接成功。

#### Scenario: Web 授权

- **WHEN** 已登录 Runtime 的 Web 用户发起云盘连接
- **THEN** 所选 Runtime 创建并持有授权会话，Web 仅接收授权入口、非敏感账号引用和状态。

### Requirement: 授权会话校验与取消

每个授权会话 SHALL 绑定提供商、调用端、回调 URI、一次性 state 和有效期；支持 PKCE 的公共客户端流程 SHALL 使用 S256 PKCE。系统 SHALL 拒绝错误 state、重复回调、已取消或过期会话，并允许用户取消。

#### Scenario: 错误或重复回调

- **WHEN** 回调 state 不匹配或已被消费
- **THEN** 系统拒绝回调且不写入凭据。

#### Scenario: 取消授权

- **WHEN** 用户取消尚未完成的授权
- **THEN** 会话终止，后续回调不能将其恢复为已连接状态。

### Requirement: 凭据刷新及账号隔离

提供商 OAuth 刷新凭据 SHALL 使用受信任服务端的加密存储，执行端的短期访问令牌、不透明授权引用、应用密码和实例 Token SHALL 使用执行端已有安全存储；同一账号的并发刷新 SHALL 协调为一次刷新并可靠保存新凭据。刷新失败或撤销授权 SHALL 显示需要重新授权；账号移除 SHALL 清理该账号凭据与连接资源，SHALL NOT 泄露令牌到日志、URL或业务快照。

#### Scenario: 并发刷新

- **WHEN** 同一账号的多个请求遇到过期访问令牌
- **THEN** 请求共享一次刷新结果，刷新后的凭据先保存再用于后续请求。

#### Scenario: 撤销或移除账号

- **WHEN** 服务商撤销授权或用户移除账号
- **THEN** 该账号变为不可访问且不会影响其他账号。
