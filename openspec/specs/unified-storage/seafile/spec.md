# unified-storage/seafile Specification

## Purpose

定义 Seafile 账号或资料库 Token 接入、实例与资料库隔离，以及文件操作、进度、取消和错误反馈。

## Requirements

### Requirement: Seafile 内置接入

系统 SHALL 支持配置实例的账号 Token 或资料库 Token，选择或验证资料库后通过 Seafile REST API 执行目录与文件操作；不同实例和资料库 SHALL 隔离。

#### Scenario: 连接与访问

- **WHEN** 用户连接一个有权限的 Seafile 资料库
- **THEN** 系统列出目录，并在该资料库中完成基本文件操作，不使用其他资料库的身份。

### Requirement: Seafile 错误与能力反馈

系统 SHALL 按账号权限及后端能力开放文件操作，区分授权失效、权限拒绝、目标不存在与不支持的操作；流式传输 SHALL 报告进度并响应取消。

#### Scenario: 授权或权限失效

- **WHEN** 远端拒绝当前账号的文件操作
- **THEN** 系统报告可理解的失败，保留源数据与既有成功成果，不返回假成功。
