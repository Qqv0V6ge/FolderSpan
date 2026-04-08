## MODIFIED Requirements
### Requirement: WebRTC room section in the app drawer
The system SHALL display one or more saved `WebRTC` room records from SQLite in the app drawer, reuse the saved room configuration together with the local device ID, and let the user join, leave, or switch the active signaling room from the drawer.
The active room entry in the drawer SHALL open a dedicated room devices page.
Pinned saved rooms SHALL be surfaced in the expanded drawer as quick-connect entries.

#### Scenario: Join a saved room entry from the drawer
- **WHEN** the user opens the `WebRTC` drawer section and a saved room record has complete configuration
- **THEN** the drawer shows that room's name, `Room ID`, and `Server`
- **AND** the user can join that room without opening a settings page
- **AND** the drawer shows the current room connection status

#### Scenario: Connect from a pinned room entry
- **WHEN** the user expands the `WebRTC` drawer section and a saved room is pinned
- **THEN** the drawer shows that pinned room as a quick-connect entry
- **AND** clicking that entry immediately connects or switches to that room

#### Scenario: Switch to another saved room entry
- **WHEN** the user is already connected to one saved room entry and selects a different room card
- **THEN** the client disconnects the current room
- **AND** reconnects using the selected room record
- **AND** the drawer marks the selected room as the active room

#### Scenario: Leave the active room entry
- **WHEN** the user is already connected to a saved room entry from the drawer
- **THEN** the drawer lets the user leave the active room
- **AND** the room member list is cleared after disconnect

#### Scenario: Open room management from the drawer
- **WHEN** the user selects the drawer action for managing WebRTC rooms
- **THEN** the dedicated room management page is opened

#### Scenario: Open room devices from the drawer
- **WHEN** the user selects the active room entry in the `WebRTC` drawer section
- **THEN** the dedicated room devices page is opened
- **AND** the page is scoped to the currently active room

### Requirement: Drawer room validation and member visibility
The system SHALL validate each saved drawer room record independently, show per-room validation or connection errors, and expose the online room devices returned by the signaling backend for the active room through the dedicated room devices page.

#### Scenario: Invalid room ID in a saved room
- **WHEN** a saved room record contains a room ID that is not a base64url 256-bit value
- **THEN** the drawer shows a validation error on that room card
- **AND** the affected room cannot be joined until the value is corrected

#### Scenario: Room peers update
- **WHEN** the user joins a room that contains other online devices
- **THEN** the room devices page lists each device with its identifier and current session status
- **AND** the list updates when peers join or leave the room

#### Scenario: No other devices in the room
- **WHEN** the user joins a room with no other online devices
- **THEN** the room devices page shows an empty-state message instead of a peer list
