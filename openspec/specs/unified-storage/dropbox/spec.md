# unified-storage/dropbox Specification

## Purpose

定义 Dropbox 存储接入、游标分页与稳定条目身份，约束上传、下载、目录和文件变更，以及授权失效、权限拒绝、取消和传输失败时的反馈行为。

## Requirements

### Requirement: Dropbox 内置接入

系统 SHALL 使用官方应用授权访问 Dropbox，消费 list_folder 的全部游标页，并提供上传、下载、重命名、删除及建目录；文件传输 SHALL 遵守服务商请求大小限制。

#### Scenario: 连接与访问

- **WHEN** 目录结果包含 has_more 和 cursor
- **THEN** 客户端继续读取后续页，显示全部条目，并可执行相应文件操作。

### Requirement: Dropbox 错误与能力反馈

系统 SHALL 按账号权限及后端能力开放文件操作，区分授权失效、权限拒绝、目标不存在与不支持的操作；流式传输 SHALL 报告进度并响应取消。

#### Scenario: 授权或权限失效

- **WHEN** 远端拒绝当前账号的文件操作
- **THEN** 系统报告可理解的失败，保留源数据与既有成功成果，不返回假成功。
