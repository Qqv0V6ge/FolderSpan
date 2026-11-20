# unified-storage/nfs Specification

## Purpose

定义桌面与 Headless 的 NFSv3、NFSv4 文件访问，以及导出根、分块传输、取消和错误反馈约束。

## Requirements

### Requirement: NFSv3 与 NFSv4 文件访问

系统 SHALL 在桌面与 Headless 上提供 NFSv3 和 NFSv4 客户端，通过 TCP 访问配置的主机、导出目录及身份信息；Web SHALL 委托所选 Runtime。客户端 SHALL 明确报告协议不兼容、权限拒绝及失效句柄。

#### Scenario: 两种协议访问

- **WHEN** 用户分别连接可用的 NFSv3 和 NFSv4 导出
- **THEN** 系统分别完成目录浏览、下载、上传、建目录、重命名及删除，保留文件内容和空文件语义。

#### Scenario: 失败不转为成功

- **WHEN** 服务器拒绝身份、协议版本或文件访问
- **THEN** 系统返回相应失败，不降级为本地读写或返回空列表成功。

### Requirement: NFS 路径与传输边界

NFS 操作 SHALL 限定在配置导出根内，拒绝路径逃逸及不受支持的符号链接访问。读写 SHALL 有界分块，保留取消与进度，处理服务端短读和短写。

#### Scenario: 拒绝逃逸

- **WHEN** 输入路径含越出导出根的父级跳转
- **THEN** 系统在远端变更前拒绝。

#### Scenario: 短写与取消

- **WHEN** 服务端只接受部分写入或传输被取消
- **THEN** 客户端根据已完成字节处理后续写入或停止，不能把未写完文件报告为成功。
