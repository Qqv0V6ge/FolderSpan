# http-socket-tls-transport Specification

## Purpose
TBD - created by archiving change replace-http-transport-with-socket-tls. Update Purpose after archive.
## Requirements
### Requirement: HTTPS Device Transport
The system SHALL expose device HTTP APIs only over HTTPS using a per-device self-signed TLS certificate.

#### Scenario: HTTPS request succeeds
- **WHEN** a client connects to the device API over HTTPS and the certificate fingerprint matches the expected device fingerprint
- **THEN** the server processes the HTTP/1.1 request and returns the matching API response

#### Scenario: Plain HTTP request rejected
- **WHEN** a client sends a plaintext HTTP request to the device API listener
- **THEN** the request SHALL NOT reach the business dispatcher

### Requirement: Device Certificate Pinning
The system SHALL include `httpsPort` and certificate SHA-256 fingerprint in discovered device information and SHALL persist the fingerprint after a connection is approved.

#### Scenario: Fingerprint matches saved trust
- **WHEN** a device reconnects with the same saved fingerprint
- **THEN** the client allows the HTTPS connection attempt

#### Scenario: Fingerprint mismatch
- **WHEN** a device reconnects with a fingerprint different from the saved fingerprint
- **THEN** the client fails the connection without HTTP fallback

### Requirement: TLS-Protected File Byte Bodies
Successful file byte transfer bodies SHALL be plain `application/octet-stream` bytes inside TLS and SHALL NOT use the old application encrypted stream frame headers.

#### Scenario: Read bytes
- **WHEN** `/api/files/read-bytes` succeeds
- **THEN** the response body contains exactly the requested file bytes and does not include `X-FileManager-Encrypted-Stream`

#### Scenario: Write bytes
- **WHEN** `/api/files/write-bytes` succeeds
- **THEN** the request body is written as raw bytes protected by TLS and the response remains a protobuf boolean

### Requirement: TLS-Protected Protobuf API Bodies
Device HTTP API request and response bodies with `application/x-protobuf` SHALL be plain ProtoBuf bytes inside TLS and SHALL NOT be wrapped in application-level symmetric encryption.

#### Scenario: Request protobuf body
- **WHEN** a client sends a device HTTP API request with `application/x-protobuf`
- **THEN** the server decodes the request body directly as ProtoBuf after TLS has protected the transport

#### Scenario: Response protobuf body
- **WHEN** the server returns a device HTTP API response with `application/x-protobuf`
- **THEN** the client decodes the response body directly as ProtoBuf after TLS has protected the transport

### Requirement: File-backed TLS identity storage
The system SHALL persist the local device HTTPS certificate/private-key identity in a dedicated app-private directory instead of app settings.

#### Scenario: Load existing file-backed identity
- **GIVEN** a valid file-backed TLS identity exists in the dedicated identity directory
- **WHEN** the device HTTPS server starts
- **THEN** the system loads the certificate/private-key identity from that file
- **AND** the advertised certificate SHA-256 fingerprint is derived from the loaded certificate

#### Scenario: Create file-backed identity
- **GIVEN** no valid file-backed TLS identity exists
- **WHEN** the device HTTPS server starts
- **THEN** the system generates a new self-signed device certificate/private-key identity
- **AND** stores it in the dedicated identity directory
- **AND** does not read legacy settings-backed TLS identity values

### Requirement: Obfuscated segmented TLS identity file
The system SHALL store the local TLS identity file with an encrypted or obfuscated filesystem-safe file name and SHALL encode the file content as three independently encrypted segments.

#### Scenario: Write segmented identity file
- **WHEN** the system persists a generated TLS identity
- **THEN** the clear text identity file name is not present on disk
- **AND** the file contains three encrypted segments
- **AND** exactly one encrypted segment contains the TLS identity payload
- **AND** the other two encrypted segments contain random filler payloads
- **AND** each segment is encrypted separately

#### Scenario: Randomized layout
- **WHEN** the system writes the TLS identity file
- **THEN** the identity segment position is selected randomly
- **AND** filler payload sizes vary so the total file size is not fixed

