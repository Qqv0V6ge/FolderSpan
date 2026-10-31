# unified-storage/http-directory Specification

## Purpose

定义 HTTP 与 HTTPS 目录的只读浏览和流式下载能力，约束目录链接、重定向和跨来源凭据边界。

## Requirements

### Requirement: 只读 HTTP 目录

系统 SHALL 将 HTTP 和 HTTPS 目录作为一种只读存储来源，提供可列目录页面的浏览和流式下载，并保留合法 Unicode、空格及文件名。写入、重命名、删除和建目录 SHALL 明确不可用。

#### Scenario: 列出目录

- **WHEN** 用户连接包含相对文件链接的 HTTP/HTTPS 目录
- **THEN** 系统返回根内的文件和目录，保持名称并支持下载。

#### Scenario: 拒绝写操作

- **WHEN** 任务尝试向 HTTP 目录上传或删除文件
- **THEN** 界面和底层均拒绝写操作，不发送变更请求。

### Requirement: 目录链接与凭据边界

客户端 SHALL 拒绝非 HTTP 链接、站外链接、根外路径及未验证重定向；解析目录链接 SHALL 不执行页面脚本，不将凭据转发到其他来源。

#### Scenario: 忽略不安全链接

- **WHEN** 页面包含父目录逃逸、外部链接或脚本链接
- **THEN** 这些链接不会成为可操作的目录条目。

#### Scenario: 跨源重定向

- **WHEN** 下载响应指向另一来源
- **THEN** 客户端按明确的安全规则拒绝或使用不携带原凭据的授权下载路径。
