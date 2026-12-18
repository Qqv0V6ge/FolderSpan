## MODIFIED Requirements

### Requirement: Share save transfers SHALL use bounded high-speed chunk reads
Save and Auto-Save file transfers from native App device shares SHALL copy files through the same device copy pipeline used for device-to-local copies. They SHALL NOT download file bytes through `/api/share/read-bytes`.

#### Scenario: Save large shared file
- **WHEN** a user saves a large shared file from a native App device share
- **THEN** the client copies it through the approved device session over TLS or QUIC
- **AND** in-flight data is bounded by the device transport window
- **AND** the file is written locally without buffering the whole file in memory

#### Scenario: Save small shared file
- **WHEN** a user saves a shared file that is small
- **THEN** the client copies it through the same device copy pipeline
- **AND** it SHALL NOT open an HTTP share byte route for that file

#### Scenario: Save shared directory with bounded concurrency
- **WHEN** a user saves a shared directory
- **THEN** the client copies files through the device directory copy queue
- **AND** concurrency is bounded by the device transport limits
