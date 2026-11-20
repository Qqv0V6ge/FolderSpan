# unified-storage/google-drive Specification

## Purpose

定义 Google Drive 存储接入、稳定条目身份、文件操作能力，以及授权和权限失效时的错误反馈。

## Requirements

### Requirement: Google Drive 内置接入

系统 SHALL 使用官方应用授权访问 Google Drive，基于远端文件 ID 与父 ID 执行目录和文件操作，并完整读取分页；同目录同名文件 SHALL 保持独立身份。

#### Scenario: 连接与访问

- **WHEN** 目录包含分页结果和两个同名文件
- **THEN** 系统列出全部结果，并能对选中的文件执行操作而不误操作另一个同名文件。

### Requirement: Google Drive 错误与能力反馈

系统 SHALL 按账号权限及后端能力开放文件操作，区分授权失效、权限拒绝、目标不存在与不支持的操作；流式传输 SHALL 报告进度并响应取消。

#### Scenario: 授权或权限失效

- **WHEN** 远端拒绝当前账号的文件操作
- **THEN** 系统报告可理解的失败，保留源数据与既有成功成果，不返回假成功。
