## ADDED Requirements
### Requirement: S3 non-JVM client operations
The system SHALL provide S3 network operations on iOS/JS/Wasm: list, download, upload, rename, delete, create folder, and create file.
The implementation SHALL use HTTP S3 APIs with Signature Version 4 authentication.

#### Scenario: List objects on iOS/JS/Wasm
- **WHEN** the user opens a directory of an S3 network entry on iOS/JS/Wasm
- **THEN** the client issues signed `ListObjectsV2` requests
- **AND** returns files/directories using prefix semantics

### Requirement: S3 request signing
The system SHALL sign S3 requests with SigV4 using AccessKeyId, SecretAccessKey, optional SessionToken, configured region, and service `s3`.

#### Scenario: Use temporary credentials
- **WHEN** an S3 entry has a non-empty SessionToken
- **THEN** each signed request includes `x-amz-security-token`

### Requirement: S3 endpoint and path style behavior
The system SHALL support both AWS default endpoint mode and custom endpoint mode.
The system SHALL honor `forcePathStyle` and build host/path accordingly.

#### Scenario: Use custom endpoint with path style
- **WHEN** `endpoint` is configured and `forcePathStyle` is enabled
- **THEN** requests target the custom host and include `/bucket/...` path style addressing
