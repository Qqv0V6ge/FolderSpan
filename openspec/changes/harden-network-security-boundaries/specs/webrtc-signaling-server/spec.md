## MODIFIED Requirements

### Requirement: App-hosted HTTP signaling for browser clients
The system SHALL expose HTTPS signaling endpoints on the app HTTP service so browser WASM/JS clients can exchange WebRTC signaling with the native app without using the standalone WebSocket server. Sensitive signaling operations SHALL require TLS and an authenticated per-join session.

#### Scenario: Browser sends connect request over HTTPS
- **WHEN** a browser client joins the HTTPS signaling endpoint and sends a correlated `connect-request`
- **THEN** the native app receives the request through the existing WebRTC approval flow
- **AND** the browser can poll over HTTPS for the correlated `connect-approved` or `connect-rejected`

#### Scenario: Multiple browser clients connect to one app
- **WHEN** multiple browser clients are registered with the app HTTPS signaling endpoint
- **THEN** each browser exchanges signaling only with the app and its own session
- **AND** browser clients do not receive each other as peers or receive each other's retained events

#### Scenario: Existing secure WebSocket signaling remains available
- **WHEN** a client uses a `wss://` signaling URL
- **THEN** the existing secure WebSocket signaling client and room behavior remain available

#### Scenario: Plaintext signaling is attempted
- **WHEN** a client uses `http://` or `ws://` for credential- or bearer-bearing signaling
- **THEN** the system rejects the signaling operation without protocol downgrade

## ADDED Requirements

### Requirement: Signaling routing enforces role and pending state
The signaling service SHALL validate sender session, sender role, recipient session, message type, request correlation, and permitted state transition before routing approval or WebRTC negotiation messages.

#### Scenario: Browser routes approval to host
- **WHEN** a browser session sends an unsolicited `connect-approved` message to the host
- **THEN** the signaling service rejects the message
- **AND** the host controller receives no approval transition

### Requirement: Retained signaling events are session scoped
Retained signaling events SHALL be keyed to the recipient's current opaque session, SHALL be unavailable before that session's event boundary, and SHALL be deleted after delivery or session termination.

#### Scenario: Client polls from cursor zero
- **WHEN** a newly joined client chooses a cursor earlier than its session boundary
- **THEN** the service clamps or rejects the cursor
- **AND** returns no event from a previous session

### Requirement: App-hosted signaling has admission and lifetime limits
The app-hosted signaling service SHALL enforce finite limits for browser joins, pending peers, message size and rate, retained events, idle time, and total session lifetime before allocating peer resources.

#### Scenario: Anonymous join quota is full
- **WHEN** another anonymous browser attempts to join after the host's join quota is full
- **THEN** the service rejects the join without consuming a peer slot
- **AND** expired or departed sessions are eligible for deterministic cleanup
