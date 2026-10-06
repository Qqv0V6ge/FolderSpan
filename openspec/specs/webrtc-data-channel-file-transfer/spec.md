# webrtc-data-channel-file-transfer Specification

## Purpose
TBD - created by archiving change add-webrtc-data-channel-test. Update Purpose after archive.
## Requirements
### Requirement: Data-channel-only WebRTC sessions
The WebRTC test page SHALL use data channels for transfer and SHALL NOT create audio or video tracks for any peer session.

#### Scenario: Start a data-channel session
- **WHEN** the user connects to a peer from the WebRTC test page
- **THEN** the peer session opens a data channel without audio/video tracks

### Requirement: Manual signaling inputs and peer-targeted WSS exchange
The WebRTC test page SHALL provide manual inputs for WSS URL, roomId, local device id, and preferred remote peer id, and SHALL exchange SDP/ICE using the message formats described in `server/README.md`.

#### Scenario: Connect using manual inputs
- **WHEN** the user enters the WSS URL, roomId, local device id, and preferred remote peer id and taps Connect
- **THEN** the client joins the room via WSS using `SocketDevice` identities
- **AND** it starts `offer/answer/ice` exchange with the preferred peer when that peer is available

### Requirement: Multiple peer sessions in one room
The WebRTC test page SHALL allow multiple simultaneous peer connections within the same signaling room and SHALL manage an independent Device Session for each peer by `SocketDevice.id`.

#### Scenario: Connect to multiple peers in one room
- **WHEN** the user is joined to a room and starts sessions to two different peers
- **THEN** the client maintains separate `PeerConnection`, Session DataChannel and Device Session state for each peer
- **AND** disconnecting one peer session does not close the other peer sessions or the room signaling connection

### Requirement: Send files over data channel with peer-targeted progress
The WebRTC test page SHALL allow the user to select files, choose a connected target peer, and send the files through logical streams on that peer's WebRTC-backed Device Session with visible transfer progress.

#### Scenario: Send selected files to the active peer
- **WHEN** multiple peer sessions are connected and the user selects one peer as the active transfer target before sending files
- **THEN** the files are sent only through that peer's Device Session
- **AND** the UI shows per-file progress until each transfer completes or fails together with the target peer identity

#### Scenario: Consecutive files reuse the Session DataChannel
- **WHEN** two files are sent sequentially to the same peer in one connected session
- **THEN** both file streams reuse the existing Session DataChannel
- **AND** the sender does not create a fresh per-file DataChannel

#### Scenario: Transfer completion follows Session stream state
- **WHEN** the sender has produced all file data
- **THEN** the sender waits for the common Device Session stream and task terminal state before marking the transfer successful
- **AND** the test page does not run a separate missing-range retransmission protocol

#### Scenario: Progress reflects common transfer state
- **WHEN** a file transfer is in progress
- **THEN** displayed progress is sourced from the common Device Session file-transfer task
- **AND** progress is not derived from a WebRTC-only chunk confirmation state machine

### Requirement: Receive files without persistence
The WebRTC test page SHALL consume incoming data through the common Device Session file stream, discard file contents after processing, and keep only transfer progress state in memory.

#### Scenario: Receive incoming file
- **WHEN** the client receives an incoming Device Session file stream
- **THEN** the client updates common transfer progress for the sending peer
- **AND** discards the data without saving it to disk

### Requirement: Real-time transfer speed display
The WebRTC test page SHALL display real-time transfer speed for active send and receive operations.

#### Scenario: Show transfer speed
- **WHEN** a transfer is in progress
- **THEN** the UI shows the current transfer speed alongside progress and its peer attribution

### Requirement: Test page SHALL exercise the production Session over WebRTC protocol
The WebRTC test page SHALL use the same Session handshake, framing, RPC, stream and carrier backpressure behavior as production WebRTC device connections. Test-only presentation or discard sinks MUST NOT introduce a second transfer protocol.

#### Scenario: Establish a test-page peer session
- **WHEN** the test page completes signaling with a compatible peer
- **THEN** it establishes a Device Session on the peer's ordered reliable DataChannel
- **AND** connection state distinguishes signaling, PeerConnection and Session readiness

#### Scenario: Carrier or Session fails
- **WHEN** the test page encounters a DataChannel closure, protocol error or Session timeout
- **THEN** it displays the corresponding peer-scoped failure
- **AND** it does not silently retry through the removed WebRTC file protocol
