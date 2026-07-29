## ADDED Requirements

### Requirement: Remote storage endpoints are authenticated
SFTP and FTPS clients on Android, iOS, and JVM SHALL authenticate the configured remote endpoint before sending credentials or file data. Missing, malformed, unsupported, or nonmatching trust data SHALL fail closed.

#### Scenario: SFTP known-host entry is missing
- **WHEN** the effective host and port have no matching known-host key or explicitly enrolled fingerprint
- **THEN** the client rejects the SFTP connection
- **AND** does not substitute an accept-all verifier

#### Scenario: Known-host data is malformed
- **WHEN** configured known-host data cannot be parsed completely and safely
- **THEN** the client reports an actionable trust error
- **AND** does not open the authenticated SFTP session

#### Scenario: FTPS certificate is valid for another hostname
- **WHEN** the server certificate chain is trusted but the certificate identity does not match the configured FTPS hostname
- **THEN** the client rejects the connection

### Requirement: Remote names cannot escape local download destinations
FTP, SFTP, SMB, S3, WebDAV, and ShareNetwork entry names SHALL be parsed as validated protocol-relative segments and SHALL pass sink-time local destination containment before a file is created or opened.

#### Scenario: Remote listing supplies an absolute or parent path
- **WHEN** a remote listing contains an absolute path, drive prefix, UNC root, or parent segment
- **THEN** the client rejects that entry
- **AND** no local path outside the selected destination is touched

### Requirement: Remote enumeration and parsing are bounded
Remote storage clients SHALL cap response bytes, parsed items, directory depth, visited entries, aggregate path bytes, and pagination calls. Pagination SHALL terminate when a continuation token or marker is missing, repeated, or non-advancing.

#### Scenario: S3 repeats a continuation token
- **WHEN** an S3 list or multipart response returns the same continuation value twice
- **THEN** the client stops pagination with a bounded protocol error

#### Scenario: WebDAV response exceeds metadata budget
- **WHEN** a PROPFIND body or parsed item count exceeds the configured budget
- **THEN** the client cancels parsing without retaining the complete oversized response

#### Scenario: Remote directory graph contains a cycle
- **WHEN** recursive enumeration revisits a stable remote identity or normalized path
- **THEN** the client stops that branch
- **AND** reports the cycle without unbounded traversal

### Requirement: FTP control commands are injection safe
FTP rename, file-delete, directory-delete, and other quote operations SHALL reject CR, LF, NUL, or additional-command delimiters before sending any command to the server.

#### Scenario: Rename target contains a line break
- **WHEN** an FTP rename source or target contains CR or LF
- **THEN** the client rejects the operation before sending either rename command

### Requirement: Native filename interop is length safe
Native remote-storage adapters SHALL construct strings from explicit bounded lengths and SHALL NOT rely on out-of-bounds NUL termination for maximum-length protocol filenames.

#### Scenario: SFTP returns a maximum-length filename
- **WHEN** the native SFTP API returns a filename that fills its complete buffer
- **THEN** the adapter decodes only the returned byte length
- **AND** performs no read beyond the buffer
