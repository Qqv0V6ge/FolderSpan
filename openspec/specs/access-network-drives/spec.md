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

### Requirement: Writable network protocols share content encryption
FTP、SFTP、SMB、NFS、WebDAV、S3、Google Drive、Dropbox、Nextcloud、Seafile SHALL 在执行端已有相应基础读写和安全密钥能力时使用相同的用户主动启用内容加密流程，不以云盘名单、原生加密、版本、分享或共享清单 CAS 作为前提。各协议 SHALL 分别验收，不能以仅有入口或通用封装替代已完成支持。

#### Scenario: Use existing path-based protocols
- **WHEN** 用户在具备相应基础能力的执行端为 FTP、SFTP、SMB、WebDAV 或 S3 位置启用内容加密
- **THEN** 每种协议均可设置密码、上传密文，并在新连接或新设备输入同密码后列举和解密下载
- **AND** 原 FTP 主动/被动和 FTPS、SFTP 密钥与主机校验、SMB 共享与域、WebDAV 认证及 S3 端点/区域等设置仍按原配置生效

#### Scenario: Use newly added writable protocols
- **WHEN** 用户在具备相应基础能力的执行端为 NFS、Google Drive、Dropbox、Nextcloud 或 Seafile 位置启用内容加密
- **THEN** 每种协议均可设置密码、上传密文，并在新连接或新设备输入同密码后列举和解密下载
- **AND** 缺少原生历史版本、分享或可靠共享清单条件写的服务不因此被排除

#### Scenario: Verify through desktop and Runtime
- **WHEN** 汇总桌面、Headless 和 Web 经所选 Runtime 的加密交付结果
- **THEN** 十种目标协议分别记录自动化及真实服务结果和未验证项，不将环境缺失或显示入口标记为验证通过
- **AND** 移动端沿用已有基础协议支持边界，缺少能力时明确拒绝，已有支持组合不因本次接入退化

#### Scenario: Keep read-only sources read-only
- **WHEN** 用户使用 HTTP/HTTPS 目录或 LinkShare
- **THEN** 保留其原有读取及复制到可写目标的能力，不提供加密上传或绕过只读限制

### Requirement: Managed entries retain stable logical identities
受管加密文件 SHALL 通过认证的稳定条目身份参与列举、读取、复制、移动、重命名和删除，身份不得仅取决于显示名、当前路径或密文魔数。文件界面、同步和任务 SHALL 使用相同逻辑视图；内部密文对象、位置材料及未完成提交 SHALL NOT 作为普通用户文件或同步内容暴露。

#### Scenario: Rename or move a managed entry
- **WHEN** 用户重命名受管文件或将其移动到同位置另一逻辑目录
- **THEN** 文件继续可按稳定身份定位并解密，旧名称不再冒充最新位置
- **AND** 操作使用认证提交；并发修改产生可见冲突而不静默丢弃分支

#### Scenario: Copy or move between encrypted positions
- **WHEN** 用户在两个使用不同主密钥的加密位置之间复制或移动文件
- **THEN** 源执行端验证并解密，目标使用自己的位置密钥加密和提交
- **AND** 移动仅在目标完整提交确认后删除源；目标失败时保留源

#### Scenario: Perform work outside the foreground upload screen
- **WHEN** 打开/下载、共享文件任务或同步任务访问同一受管条目
- **THEN** 使用与前台相同的密码锁定、认证、完整性验证和提交判断，不能绕过为明文或直接发布密文

#### Scenario: Enumerate a partially uploaded or damaged location
- **WHEN** 位置存在未提交对象、正在发布的记录、损坏认证记录或分页失败
- **THEN** 内部对象不作为普通文件列出，系统明确报告处理中、损坏或不完整状态
- **AND** 同步不把缺项或失败解释为源文件已删除

### Requirement: Ordinary network operations remain compatible
未启用加密的连接及历史普通文件 SHALL 保持原有读取、写入、权限、协议设置和稳定连接引用行为。新格式 SHALL NOT 因名称碰撞、未知加密格式或初始化而静默覆盖普通文件；只读、未授权、密钥锁定、损坏及不确定结果 SHALL 可区分且不得回退为另一目标的成功。

#### Scenario: Load an existing ordinary connection
- **WHEN** 升级后加载原有 FTP、SFTP、SMB、WebDAV、S3 或其他已保存普通连接
- **THEN** 原配置与引用继续有效，加密默认关闭，不要求用户设置内容密码才能执行原操作

#### Scenario: Read historical plaintext after enabling encryption
- **WHEN** 用户在已有普通文件的目录启用加密并随后访问原文件
- **THEN** 原文件保持普通格式且仍按原权限读取，不被批量重写或混同为损坏密文

#### Scenario: Destination authorization expires or the key locks
- **WHEN** 目标失去授权、写权限或有效解锁状态
- **THEN** 操作报告对应原因并在写入前停止，不静默改写另一账号、根目录或本地位置

