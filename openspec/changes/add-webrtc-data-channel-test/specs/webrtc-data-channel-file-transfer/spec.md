## ADDED Requirements
### Requirement: Data-channel-only WebRTC session
The WebRTC test page SHALL use a data channel for transfer and SHALL NOT create audio or video tracks.

#### Scenario: Start a data-channel session
- **WHEN** the user connects to a peer from the WebRTC test page
- **THEN** the session opens a data channel without audio/video tracks

### Requirement: Manual signaling inputs and WSS exchange
The WebRTC test page SHALL provide manual inputs for WSS URL, roomId, local device id, and remote peer id, and SHALL exchange SDP/ICE using the message formats described in `server/README.md`.

#### Scenario: Connect using manual inputs
- **WHEN** the user enters the WSS URL, roomId, local device id, and remote peer id and taps Connect
- **THEN** the client joins the room and performs `offer/answer/ice` exchange via WSS using `SocketDevice` identities

### Requirement: Send files over data channel with progress
The WebRTC test page SHALL allow the user to select files and send them over the data channel with visible transfer progress.

#### Scenario: Send selected files
- **WHEN** the user selects files and starts sending
- **THEN** the UI shows per-file progress until each transfer completes or fails

### Requirement: Receive files without persistence
The WebRTC test page SHALL discard incoming file data immediately after processing and SHALL keep only transfer progress state in memory.

#### Scenario: Receive incoming file
- **WHEN** the client receives file metadata and chunk data
- **THEN** the client updates transfer progress and discards the data without saving to disk

### Requirement: Real-time transfer speed display
The WebRTC test page SHALL display real-time transfer speed for active send and receive operations.

#### Scenario: Show transfer speed
- **WHEN** a transfer is in progress
- **THEN** the UI shows the current transfer speed alongside progress
