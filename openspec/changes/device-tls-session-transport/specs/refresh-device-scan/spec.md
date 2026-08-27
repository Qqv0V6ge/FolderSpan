## ADDED Requirements

### Requirement: Native resume scan uses LAN beacons

On desktop, Android, and iOS, a resume-triggered device scan SHALL listen for signed LAN beacons and SHALL NOT probe addresses with HTTPS ping. Web JS and Wasm resume scans SHALL continue to use the existing WebRTC discovery path.

#### Scenario: Native resume scan does not HTTPS ping

- **WHEN** a native app becomes active and starts a device scan
- **THEN** newly discovered LAN devices come from valid beacons or a user-entered IP
- **AND** the scan does not send HTTPS ping requests

#### Scenario: Web resume scan stays on WebRTC discovery

- **WHEN** a JS or Wasm tab becomes visible and starts a device scan
- **THEN** discovery continues to use the existing WebRTC path
- **AND** the client does not listen for native UDP beacons as a device session server
