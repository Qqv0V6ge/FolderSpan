## MODIFIED Requirements

### Requirement: Protocol availability
The system SHALL support FTP, SFTP, and SMB network entries on Android, iOS, JVM desktop, and the headless runtime. When a JS/WASM UI is attached to a headless runtime, FTP/SFTP/SMB operations SHALL execute on that runtime and SHALL succeed under the same protocol conditions as JVM desktop. Standalone JS/WASM platforms that are not attached to a headless runtime SHALL return a not-supported error that can be surfaced by the UI.

#### Scenario: Web operation unsupported
- **WHEN** a standalone JS/WASM user that is not attached to a headless runtime attempts to connect to an FTP entry
- **THEN** the operation fails with a not-supported error

#### Scenario: Attached web uses runtime FTP
- **WHEN** an attached web user connects to an FTP entry stored on the runtime
- **THEN** the runtime JVM FTP client performs the connection
- **AND** a successful connection lists the remote directory
