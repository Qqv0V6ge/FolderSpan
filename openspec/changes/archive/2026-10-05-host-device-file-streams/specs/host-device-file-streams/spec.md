## Purpose

设备访问宿主文件时直接使用宿主文件流，避免正文经过浏览器管理连接；同时保留客户端的审批、任务交互以及会话隔离、文件完整性和资源回收约束。

## ADDED Requirements

### Requirement: Host file bodies bypass the management browser
Runtime SHALL 直接执行已授权设备会话的宿主文件读取、写入和小文件归档；宿主与设备之间复制的正文 SHALL NOT 经浏览器管理 HTTP 中转。设备 wire 协议 SHALL 保持不变。

#### Scenario: Another device pulls a host file
- **WHEN** 浏览器批准设备访问且设备读取宿主文件
- **THEN** Runtime 直接从宿主文件流发送正文，浏览器只接收控制信息

#### Scenario: Web copies a host file to a device
- **WHEN** 用户在网页创建宿主文件到设备的复制任务
- **THEN** 浏览器编排任务并接收进度，Runtime 直接发送正文

#### Scenario: A device writes an archive to the host
- **WHEN** 已批准设备上传小文件归档
- **THEN** Runtime 直接解码并写入宿主，逐条目权限判断仍在浏览器执行

#### Scenario: Web copies between two host-owned device connections
- **WHEN** 网页发起宿主持有的两个设备连接之间的普通文件或 FSAR 复制
- **THEN** Runtime 直接转发正文，网页接收目标完成结果

### Requirement: Direct streams preserve task and resource semantics
直接流 SHALL 保留流量控制、暂停、取消、范围长度验证、目标完成确认和失败清理；所有句柄 SHALL 归当前管理会话所有。权限拒绝、符号链接和敏感路径 SHALL 在宿主文件访问前被拒绝。

#### Scenario: Pause then cancel
- **WHEN** 网页暂停并取消正在执行的直接复制
- **THEN** Runtime 停止搬运、重置设备流并清理未完成的新目标

#### Scenario: Another management session uses a handle
- **WHEN** 另一登录会话使用直接传输句柄
- **THEN** 请求失败且无法读取或写入正文

#### Scenario: An archive entry is denied
- **WHEN** 浏览器拒绝归档中的后续条目
- **THEN** 未授权条目不落盘，错误结果保留此前已完成的路径与字节数

#### Scenario: An archive is cancelled while writing an entry
- **WHEN** 网页取消正在写入的归档
- **THEN** Runtime 清理当前未完成文件并保留此前已完成条目

### Requirement: Host share downloads use direct response bodies
已批准的宿主文件分享下载 SHALL 由宿主监听器直接发送，保留范围响应、正文长度和失败语义。

#### Scenario: Range download
- **WHEN** 分享访问者请求宿主文件的有效字节范围
- **THEN** 监听器返回相应范围正文且不将正文发送给管理浏览器
