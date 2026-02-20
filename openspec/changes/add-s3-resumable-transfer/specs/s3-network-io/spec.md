## ADDED Requirements
### Requirement: S3 resumable download over Ktor
The system SHALL support resumable S3 object downloads in the Ktor-based S3 client by reusing local downloaded bytes and requesting the remaining bytes via HTTP `Range`.
When a local target file already contains partial data, the client SHALL continue from the existing local offset instead of restarting from zero.

#### Scenario: Resume interrupted download
- **WHEN** an S3 file download is restarted and a partial local file already exists
- **THEN** the client sends a ranged GET request for remaining bytes
- **AND** appends bytes at the correct local offset

### Requirement: S3 resumable multipart upload over Ktor
The system SHALL support resumable S3 uploads in the Ktor-based S3 client using Multipart Upload APIs.
The client SHALL persist multipart checkpoint data locally, reuse existing uploaded parts when possible, and continue uploading only missing parts.

#### Scenario: Resume interrupted upload
- **WHEN** a large S3 upload is interrupted and started again for the same local file and target key
- **THEN** the client restores multipart state
- **AND** only uploads missing parts before completing multipart upload
