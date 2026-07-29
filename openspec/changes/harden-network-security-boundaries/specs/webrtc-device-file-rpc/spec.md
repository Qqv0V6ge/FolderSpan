## ADDED Requirements

### Requirement: WebRTC copy controls are owner bound
The WebRTC device file RPC service SHALL bind every active copy request to the authenticated peer session that created it. Pause, resume, cancel, status, and progress operations SHALL require the same owner session in addition to the request ID.

#### Scenario: Peer controls another peer's copy
- **WHEN** an authenticated peer submits the request ID of a copy owned by a different peer
- **THEN** the service rejects pause, resume, cancel, status, and progress access
- **AND** leaves the target copy unchanged

#### Scenario: Owning peer resumes its copy
- **WHEN** the current authenticated owner submits a valid active request ID
- **THEN** the service applies the requested control transition

### Requirement: Copy ownership ends with the session
Active copy ownership and control registrations SHALL expire or transition to a safe terminal policy when the authenticated owner session leaves, is replaced, or times out.

#### Scenario: Owner session disconnects
- **WHEN** the peer session owning an active copy terminates
- **THEN** the registry prevents a replacement session with the same device ID from inheriting control
- **AND** applies the configured cancel-or-orphan cleanup policy
