## ADDED Requirements

### Requirement: Browser WebRTC approval is correlated
The browser-device WebRTC flow SHALL bind each approval or rejection to an authenticated signaling session and a unique, unexpired pending request. A received approval SHALL complete only the receiver's matching outbound request and SHALL NOT grant the sender authorization on the receiver.

#### Scenario: Peer sends unsolicited approval
- **WHEN** a room peer sends `connect-approved` without a matching local outbound request
- **THEN** the receiver rejects the message
- **AND** does not add the peer to its approved peer set
- **AND** rejects a later offer from that peer

#### Scenario: User approves a pending browser request
- **GIVEN** the browser request ID and authenticated session match an extant inbound request
- **WHEN** the host user approves the request
- **THEN** the host records local authorization for that exact session and request
- **AND** the browser receives a one-time correlated approval

### Requirement: Browser signaling sessions are isolated
Each browser join SHALL create a fresh opaque signaling session, client token, and event start boundary. Device IDs SHALL NOT authorize access to events or bearer material retained for a prior session.

#### Scenario: Departed device ID is reused
- **WHEN** a browser leaves and another browser joins with the same device ID
- **THEN** the new browser receives a new session and client token
- **AND** cannot poll any event or device access token created for the departed session

### Requirement: Browser WebRTC signaling is TLS protected
Browser WebRTC signaling requests carrying client tokens, approval state, bearer material, SDP, or ICE SHALL use authenticated HTTPS and SHALL NOT fall back to plaintext HTTP.

#### Scenario: Browser attempts sensitive signaling over HTTP
- **WHEN** a browser submits a join, send, poll, or leave operation over plaintext HTTP
- **THEN** the server rejects the sensitive operation without reading or echoing credentials
- **AND** returns only secret-free HTTPS upgrade guidance

### Requirement: Pre-approval WebRTC resources are bounded
The system SHALL cap unapproved peers, pending approval records, retained ICE candidates, peer connections, data-channel queue frames, and their lifetimes per host and principal.

#### Scenario: Unapproved peers exhaust the configured quota
- **WHEN** additional unapproved peers or ICE messages would exceed the configured quota
- **THEN** the system rejects or evicts the unauthenticated state according to a deterministic policy
- **AND** approved peer capacity remains available
