## MODIFIED Requirements

### Requirement: WebRTC-connected devices SHALL support remote path browsing
The system SHALL retain the WebRTC path RPC method and response contracts for compatibility, but the receiving service MUST reject list, root-path discovery, existence probing, directory creation, and directory deletion before local filesystem access.

#### Scenario: Reject remote path listing
- **WHEN** an approved WebRTC-connected device requests `list` for a remote path
- **THEN** the request returns an authority failure
- **AND** the target directory is not enumerated

#### Scenario: Reject remote root paths
- **WHEN** an approved WebRTC-connected device requests `rootPaths`
- **THEN** the request returns an authority failure without returning filesystem roots

#### Scenario: Reject remote directory mutation
- **WHEN** an approved WebRTC-connected device requests `create-directory` or `delete-directory`
- **THEN** the request returns an authority failure before any mutation

### Requirement: WebRTC path RPC SHALL reuse the existing permission model
The system SHALL validate WebRTC path RPC requests through the same authentication and role-based device permission model used by HTTP device routes and SHALL additionally enforce the mandatory common filesystem permission. Authentication or role permission success MUST NOT override `Denied`.

#### Scenario: Approved peer receives scoped access token
- **WHEN** a target device approves a WebRTC connect request
- **THEN** it issues a scoped access token for that peer session
- **AND** later WebRTC path RPC calls must present that token

#### Scenario: Missing or invalid token
- **WHEN** a WebRTC path RPC request does not provide a valid approval-scoped token
- **THEN** the request is rejected
- **AND** no path operation is executed

#### Scenario: Valid role still encounters utility denial
- **WHEN** the peer token is valid and its role grants access to the target path
- **THEN** the WebRTC path RPC request fails with an authority error before local filesystem access
