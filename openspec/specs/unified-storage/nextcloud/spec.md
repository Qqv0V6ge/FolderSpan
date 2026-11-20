# unified-storage/nextcloud Specification

## Purpose

定义 Nextcloud Login Flow v2 授权和 WebDAV 文件访问，以及应用密码、账号权限和授权移除行为。

## Requirements

### Requirement: Nextcloud 内置接入

系统 SHALL 通过配置实例的 Login Flow v2 获取该客户端的应用密码，使用返回的实例和用户名配置已有 WebDAV 文件客户端，并支持连接验证及移除授权。

#### Scenario: 连接与访问

- **WHEN** 用户在实例浏览器中确认授权
- **THEN** 系统轮询取得应用密码并安全保存，WebDAV 文件操作可用。

### Requirement: Nextcloud 错误与能力反馈

系统 SHALL 按账号权限及后端能力开放文件操作，区分授权失效、权限拒绝、目标不存在与不支持的操作；流式传输 SHALL 报告进度并响应取消。

#### Scenario: 授权或权限失效

- **WHEN** 远端拒绝当前账号的文件操作
- **THEN** 系统报告可理解的失败，保留源数据与既有成功成果，不返回假成功。
