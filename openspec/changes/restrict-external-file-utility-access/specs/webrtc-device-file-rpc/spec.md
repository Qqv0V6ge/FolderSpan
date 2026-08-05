## MODIFIED Requirements

### Requirement: WebRTC-connected devices SHALL support file operations
The system SHALL retain the WebRTC file RPC method and response contracts for compatibility, but the receiving service MUST reject file lookup, metadata, content, create, append, write, rename, delete, and same-device copy operations before local filesystem access. Batch requests SHALL preserve request order while returning authority failures for every filesystem operation.

#### Scenario: Reject remote file metadata and content
- **WHEN** an approved WebRTC-connected device requests file lookup, metadata, lines, or byte ranges
- **THEN** the request returns an authority failure with the existing RPC error envelope
- **AND** no local file metadata or content is read

#### Scenario: Reject remote file mutation
- **WHEN** an approved WebRTC-connected device requests create, append, write, rename, delete, or copy
- **THEN** the request returns an authority failure before mutation or copy task creation

#### Scenario: Batch operations preserve result order
- **WHEN** a device sends a batch file or folder mutation request
- **THEN** the response list keeps the same order as the requested paths
- **AND** every denied item reports an authority failure

### Requirement: WebRTC file RPC SHALL reuse HTTP file permissions
The system SHALL validate WebRTC file RPC requests through the same authentication and role-based permission model used by HTTP file routes and SHALL additionally enforce the mandatory common filesystem permission. Authentication or role permission success MUST NOT override `Denied`.

#### Scenario: Missing or invalid token
- **WHEN** a WebRTC file RPC request does not provide a valid approval-scoped token
- **THEN** the request is rejected
- **AND** no file operation is executed

#### Scenario: Valid token and role still encounter utility denial
- **WHEN** the peer token is valid and its role grants the requested file operation
- **THEN** the WebRTC file RPC request fails with an authority error before local filesystem access
