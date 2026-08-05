## MODIFIED Requirements

### Requirement: File list and metadata tools
The system SHALL expose `folderspan_files_list` and `folderspan_file_info` for all four protocol locator shapes. Share and Network locators MAY return paginated child metadata and file metadata according to endpoint capability. Local locators and Device locators backed by a device filesystem utility denial SHALL return `permission_denied` before directory enumeration or metadata access.

#### Scenario: List a permitted remote directory
- **WHEN** an authorized caller lists an accessible Share or Network directory locator
- **THEN** the result contains only direct children in stable endpoint order with pagination metadata

#### Scenario: Reject Local metadata access
- **WHEN** an authorized MCP caller requests a Local list or file info operation
- **THEN** the tool returns `permission_denied`
- **AND** no local path is probed or enumerated

#### Scenario: Reject Device metadata access at the host
- **WHEN** an authorized MCP caller requests file metadata from a connected Device endpoint
- **THEN** the hosting device returns an authority failure before local filesystem access

### Requirement: Bounded file content reading
The system SHALL expose `folderspan_file_read` with `offset`, `length`, and `encoding`; offset defaults to 0, length defaults to 262144 bytes and MUST be between 1 and 4194304 bytes, and encoding SHALL be `utf8` or `base64`. Permitted Share and Network file reads that do not require denied local staging SHALL include total size, returned offset, returned length, `hasMore`, encoding, and data. Local and Device content reads, plus Network reads implemented through local staging, SHALL return `permission_denied` before reading any bytes or downloading a staged copy.

#### Scenario: Read a permitted remote file range
- **WHEN** a caller supplies an accessible Share or Network file locator, valid range, and supported encoding
- **THEN** the exact available bounded range is returned without loading the entire file

#### Scenario: Reject Local content reading
- **WHEN** an MCP caller requests any byte range from a Local file
- **THEN** the tool returns `permission_denied`
- **AND** no file content is read

#### Scenario: Reject staged Network content reading
- **WHEN** an MCP Network file read requires a local staging file
- **THEN** the tool returns `permission_denied`
- **AND** no remote download or local staging I/O starts

#### Scenario: Oversized range is rejected
- **WHEN** a caller requests more than 4194304 bytes in one call
- **THEN** the tool returns `invalid_argument` without reading content

### Requirement: File mutation tools and conflict policy
The system SHALL expose `folderspan_file_rename`, `folderspan_files_delete`, `folderspan_files_copy`, and `folderspan_files_move`. Permitted operations that do not require denied local filesystem utilities SHALL retain `error`, `skip`, `overwrite`, or `rename` conflict policy behavior. Any operation whose source, target, staging, or cleanup step requires a Local utility call with `Denied`, or a Device host utility call with `Denied`, MUST return `permission_denied` before creating a task or mutation.

#### Scenario: Reject Local rename
- **WHEN** an authorized MCP caller requests rename of a Local item
- **THEN** the tool returns `permission_denied`
- **AND** the item name remains unchanged

#### Scenario: Reject transfer before task creation
- **WHEN** a copy, move, or delete request requires a denied Local or Device filesystem step
- **THEN** the tool returns `permission_denied`
- **AND** no file-operation task is persisted or started

#### Scenario: Preserve permitted remote conflict handling
- **WHEN** a permitted Share-to-Network or Network-to-Share transfer is supported without denied local staging
- **THEN** its existing conflict policy and task semantics remain unchanged

### Requirement: File authorization and path safety
Every file tool SHALL validate the Token scope, endpoint capabilities, canonical path boundary, symbolic-link safety, and mandatory common filesystem permission before IO. `files.read` SHALL be required for list, info, and read; `files.write` SHALL be required for rename, copy, move, and delete; `files.share` SHALL be required for share tools. A valid scope MUST NOT override a denied filesystem permission. Tool errors and logs SHALL redact Tokens, credentials, file contents, and denied target paths.

#### Scenario: Write scope is absent
- **WHEN** a read-only Token calls a mutation tool directly
- **THEN** the request is rejected before endpoint resolution or task creation

#### Scenario: Scope exists but filesystem permission is denied
- **WHEN** a Token has the required file scope but the endpoint operation requires a denied local filesystem utility
- **THEN** the request returns `permission_denied` before IO or task creation

#### Scenario: Path escapes endpoint boundary
- **WHEN** a path uses traversal or a symbolic link to escape its authorized endpoint root
- **THEN** the operation is rejected without reading or mutating the escaped target
