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

