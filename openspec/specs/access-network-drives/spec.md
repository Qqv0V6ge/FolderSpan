# access-network-drives Specification

## Purpose
TBD - created by archiving change add-ftp-sftp-smb-io. Update Purpose after archive.
## Requirements
### Requirement: Protocol availability
The system SHALL support FTP, SFTP, and SMB network entries on Android, iOS, JVM desktop, and the headless runtime. When a JS/WASM UI is attached to a headless runtime, FTP/SFTP/SMB operations SHALL execute on that runtime and SHALL succeed under the same protocol conditions as JVM desktop. Standalone JS/WASM platforms that are not attached to a headless runtime SHALL return a not-supported error that can be surfaced by the UI.

#### Scenario: Web operation unsupported
- **WHEN** a standalone JS/WASM user that is not attached to a headless runtime attempts to connect to an FTP entry
- **THEN** the operation fails with a not-supported error

#### Scenario: Attached web uses runtime FTP
- **WHEN** an attached web user connects to an FTP entry stored on the runtime
- **THEN** the runtime JVM FTP client performs the connection
- **AND** a successful connection lists the remote directory

### Requirement: Apply protocol settings
The system SHALL apply stored protocol settings for FTP (port, passive mode, FTPS), SFTP (port, private key, known_hosts), and SMB (port, share name, domain/workgroup) when establishing connections and requests.

#### Scenario: Use custom FTP port
- **WHEN** a user connects to an FTP entry with port 2121
- **THEN** the FTP client uses port 2121

### Requirement: List and read network files
When the current desk is an FTP/SFTP/SMB entry, the system SHALL list directory contents via the corresponding protocol client.
When a user opens or downloads a non-directory file from an FTP/SFTP/SMB entry, the system SHALL download the file bytes via that protocol client.

#### Scenario: List FTP root
- **WHEN** the user opens the root path of an FTP entry
- **THEN** the system requests the FTP directory listing for that path

#### Scenario: Download SMB file
- **WHEN** the user opens a file from an SMB entry
- **THEN** the file bytes are fetched from the SMB server

### Requirement: Write and move network files
When a user pastes copied items into an FTP/SFTP/SMB entry, the system SHALL upload the items to the target path.
When a user pastes moved items into an FTP/SFTP/SMB entry, the system SHALL upload the items and delete the source after a successful upload.

#### Scenario: Paste copy to SFTP
- **WHEN** the user pastes copied files into an SFTP directory
- **THEN** the files are uploaded to that directory

#### Scenario: Paste move to FTP
- **WHEN** the user pastes moved files into an FTP directory
- **THEN** the files are uploaded and the source entries are removed after success

### Requirement: Rename and delete network files
The system SHALL support renaming and deleting files/folders on FTP/SFTP/SMB entries using the protocol clients.

#### Scenario: Rename SMB folder
- **WHEN** the user renames a folder on an SMB entry
- **THEN** the SMB rename operation is executed

#### Scenario: Delete SFTP file
- **WHEN** the user deletes a file on an SFTP entry
- **THEN** the file is removed from the SFTP server

### Requirement: MVP 平台范围

本变更的存储交付与验收范围 SHALL 为桌面和 Headless，Web SHALL 通过所选 Runtime 使用存储。Android、iOS 的新增适配、授权、原生构建、设备测试与移动交互验收 SHALL 不作为本次 MVP 的完成条件。

#### Scenario: 按本次平台范围验收

- **WHEN** 汇总本次 MVP 的实现和验收结果
- **THEN** 依据桌面、Headless 和 Web 的结果判定，移动端未验收事项不阻塞本次完成，也不被标记为已经通过。

### Requirement: 统一存储契约与稳定条目身份

所有新旧后端 SHALL 通过统一 StorageProvider 契约参与文件操作，保留进度、取消、错误和已有分片/续传行为。元数据 SHALL 区分显示路径、稳定远端 ID 与连接标识，分页 SHALL 完整消费且循环游标须失败。

#### Scenario: 旧协议回归

- **WHEN** 用户使用已有 FTP/SFTP/SMB/WebDAV/S3 连接进行原有操作
- **THEN** 操作、连接引用和已保存配置仍可用。

#### Scenario: 同名文件复制

- **WHEN** 云盘中同目录两个文件拥有相同名称但不同 ID
- **THEN** 所选源条目的读取、复制、重命名和删除按其稳定身份执行，不按首个同名项猜测。

### Requirement: 只读与权限约束

界面及底层 SHALL 共同执行存储能力和账号权限判断；不支持的写操作 SHALL 在变更前失败。

#### Scenario: 只读源参与复制

- **WHEN** 用户从只读 HTTP 目录复制文件到可写后端
- **THEN** 文件可读取并写入目标，而反向上传到只读来源被拒绝。

