# webrtc-device-path-rpc Specification

## Purpose
TBD - created by archiving change add-webrtc-path-rpc. Update Purpose after archive.
## Requirements
### Requirement: WebRTC-connected devices SHALL support remote path browsing
The system SHALL allow a WebRTC-connected device to browse a remote device's paths using the same path operations available through HTTP device connections.

#### Scenario: List remote path over WebRTC
- **WHEN** a device has an approved WebRTC connection to another device
- **THEN** it can request `list` for a remote path
- **AND** it receives the same grouped path result semantics as the HTTP path route client

#### Scenario: Get remote root paths over WebRTC
- **WHEN** a device has an approved WebRTC connection to another device
- **THEN** it can request `rootPaths`
- **AND** it receives the remote root path list without requiring HTTP

#### Scenario: Create or delete remote directory over WebRTC
- **WHEN** a device has an approved WebRTC connection to another device
- **THEN** it can request `create-directory` and `delete-directory`
- **AND** the remote side applies the same permission checks as HTTP

### Requirement: WebRTC path RPC SHALL reuse the existing permission model
The system SHALL validate WebRTC path RPC requests through the same role-based device permission model used by HTTP device routes.

#### Scenario: Approved peer receives scoped access token
- **WHEN** a target device approves a WebRTC connect request
- **THEN** it issues a scoped access token for that peer session
- **AND** later WebRTC path RPC calls must present that token

#### Scenario: Missing or invalid token
- **WHEN** a WebRTC path RPC request does not provide a valid approval-scoped token
- **THEN** the request is rejected
- **AND** no path operation is executed

#### Scenario: Permission denied for target path
- **WHEN** the peer token maps to a role that lacks the required permission for the target path
- **THEN** the WebRTC path RPC request fails
- **AND** the error semantics match the HTTP path route behavior

### Requirement: 设备路径 RPC 必须在解析链接后执行角色权限

HTTP 与 WebRTC 设备路径操作 MUST 在实际 IO 前使用相同的规范路径和符号链接边界规则执行角色权限校验。权限判断不得仅比较未经解析的路径字符串，也不得允许授权根内的链接把读写范围扩展到根外。

#### Scenario: 通过授权根内链接列举根外目录

- **WHEN** 角色只获授权访问一个目录，且该目录内的链接指向根外
- **THEN** HTTP 和 WebRTC 的列举请求均在读取根外目录前被拒绝

#### Scenario: 通过链接读取或写入根外文件

- **WHEN** 设备路径请求尝试经由授权根内链接读取、上传或创建根外文件
- **THEN** HTTP 和 WebRTC 均返回权限失败
- **AND** 根外文件不被读取、创建或修改

#### Scenario: 通过链接删除或重命名根外目标

- **WHEN** 删除、移动或重命名请求的源或目标路径经过符号链接离开授权根
- **THEN** 请求在任何修改发生前失败

#### Scenario: 两种传输使用一致策略

- **WHEN** 相同角色对相同设备路径分别发起 HTTP 与 WebRTC 请求
- **THEN** 两种传输对符号链接、路径组件边界和权限结果保持一致
