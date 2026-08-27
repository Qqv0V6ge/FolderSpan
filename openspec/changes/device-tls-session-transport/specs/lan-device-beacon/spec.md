## Purpose

Replaces LAN HTTPS ping scanning with a signed UDP beacon so native devices can find each other without opening hundreds of TLS connections.

## ADDED Requirements

### Requirement: Native devices advertise a signed LAN beacon

Native desktop, Android, and iOS devices SHALL periodically broadcast a small UDP beacon on port 12041 while the device listener is running. The beacon SHALL include device id, name, type, session port, certificate fingerprint, protocol `folderspan/1`, and a signature produced with the local device identity key. Beacons SHALL be restricted to link-local or site-local destinations and SHALL NOT be answered as a public unicast scan service.

#### Scenario: Running listener advertises the device

- **WHEN** the native device session listener is running on a LAN
- **THEN** peers on the same link or site can observe a beacon for that device
- **AND** the beacon carries the current certificate fingerprint and session port

#### Scenario: Unsigned or public beacons are ignored

- **WHEN** a datagram arrives without a valid device identity signature
- **OR** the source is not link-local or site-local
- **THEN** the receiver does not add or update a discovered device from that datagram

### Requirement: Native scan consumes beacons instead of HTTPS ping

Native device scan SHALL discover LAN devices by receiving valid beacons. It SHALL NOT probe the /24 with HTTPS ping requests. When automatic discovery is blocked, the user MAY still enter an IP and connect to the session port with `folderspan/1`.

#### Scenario: Beacon upserts a discovered device

- **WHEN** a valid signed beacon is received during a native scan
- **THEN** the app inserts or updates that device in the discovered list
- **AND** it does not send an HTTPS ping to confirm the device

#### Scenario: Isolated network still allows manual IP

- **WHEN** client isolation prevents UDP beacons from arriving
- **AND** the user enters the peer IP manually
- **THEN** the app opens a `folderspan/1` session to the device session port
- **AND** it does not fall back to HTTPS ping
