## MODIFIED Requirements

### Requirement: Approved device share SHALL upgrade to a device connection
After a native App device-share request is approved, the two devices SHALL establish or reuse a device connection using Session on LAN and QUIC when Session is unavailable, instead of keeping an HTTP share file session as the byte channel.

#### Scenario: LAN share save uses Session
- **WHEN** the receiver approves Save or Auto-Save
- **AND** a Session connection to the sender can be established
- **THEN** the subsequent file copy uses that Session connection

#### Scenario: WAN share save uses WebRTC
- **WHEN** the receiver approves Save or Auto-Save
- **AND** Session is not available
- **AND** a QUIC device connection to the sender can be established
- **THEN** the subsequent file copy uses that QUIC connection

#### Scenario: Share HTTP is not the file byte channel
- **WHEN** an approved native App device-share transfer copies files
- **THEN** the client SHALL NOT read file bytes through `/api/share/read-bytes`, `/api/share/stream-file`, or `/api/share/archive-download`
