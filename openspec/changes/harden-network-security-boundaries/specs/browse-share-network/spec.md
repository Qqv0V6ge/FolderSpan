## MODIFIED Requirements

### Requirement: ShareNetwork list requests
When the current desk is ShareNetwork, the system SHALL request directory listings from the LinkShare route server over HTTPS using `X-API-Request: true`, protected session or authorization headers derived from `ShareNetwork.password`, and a User-Agent derived from `getSocketDevice()`. The system SHALL NOT place the password or bearer session in the URL. Returned entries SHALL be validated and tagged with `FileProtocol.Network` and a stable `protocolId` for the ShareNetwork instance.

#### Scenario: List root directory with protected credentials
- **WHEN** the user opens the ShareNetwork root path
- **THEN** the client issues an HTTPS Route-mode GET with `X-API-Request: true`
- **AND** sends authentication in a protected header when `ShareNetwork.password` is not blank
- **AND** the request target contains no password or bearer value
- **AND** the User-Agent is derived from `getSocketDevice()`
- **AND** validated file entries are labeled as `FileProtocol.Network`

#### Scenario: Legacy password query URL is opened
- **WHEN** a ShareNetwork request contains a `pwd` query parameter
- **THEN** the client removes the credential from the URL before any retry or persistence
- **AND** the server rejects the legacy request without echoing or logging the value

### Requirement: ShareNetwork file download
When a user downloads or opens a file from ShareNetwork, the system SHALL download the file bytes over HTTPS using `X-API-Request: true`, protected authorization headers, and a User-Agent derived from `getSocketDevice()`. The final local destination SHALL be resolved beneath the user-selected root using the shared destination-containment policy.

#### Scenario: Download a ShareNetwork file
- **WHEN** the user triggers a download or open for a validated ShareNetwork file
- **THEN** the client downloads the file through an HTTPS Route-mode request with `X-API-Request: true`
- **AND** sends credentials only in a protected header
- **AND** opens a local destination only after sink-time containment validation

#### Scenario: Remote filename escapes the selected directory
- **WHEN** the server supplies an absolute, dot-segment, encoded-separator, or symlink-escaping destination name
- **THEN** the client rejects the download before opening a local file

## ADDED Requirements

### Requirement: LinkShare paths enforce canonical authorization
All LinkShare listing, download, upload, archive, and Disk-backed operations SHALL resolve the requested target beneath the authorized share root at the filesystem sink and SHALL apply an explicit no-follow symlink policy.

#### Scenario: Shared path reaches an external symlink
- **WHEN** an authorized lexical path resolves through a symlink to a target outside the shared root
- **THEN** the server rejects the listing, read, upload, or archive operation
- **AND** does not disclose or modify the external target

### Requirement: LinkShare response headers are structurally safe
LinkShare SHALL construct response headers through a central encoder that rejects control characters and safely represents non-ASCII download filenames.

#### Scenario: Shared filename contains CR or LF
- **WHEN** a shared or uploaded filename containing CR or LF reaches a download response
- **THEN** the server rejects the filename or emits a safe inert replacement
- **AND** no additional response header or body delimiter is emitted

### Requirement: Generated download artifacts cannot execute share data
Generated Bash, PowerShell, and CMD download artifacts SHALL NOT interpolate raw filenames, paths, passwords, bearer sessions, URLs, or other share-controlled text into executable syntax. Any embedded manifest SHALL use a validated safe alphabet and a target-specific decoder.

#### Scenario: Shared name contains shell metacharacters
- **WHEN** a recipient downloads and executes a generated artifact for a share containing shell metacharacters
- **THEN** the metacharacters remain data
- **AND** no additional command or statement is executed

#### Scenario: Artifact needs a secret
- **WHEN** a generated artifact authenticates to LinkShare
- **THEN** it obtains the secret through a protected interactive or structured channel
- **AND** the secret is absent from the filename, process command line, and generated source text

### Requirement: LinkShare unauthenticated state is bounded
LinkShare SHALL cap unauthenticated request bodies, per-client authorization records, request logs, connection lifetime, and total retained state, and SHALL evict expired records deterministically.

#### Scenario: Client creates unique unauthenticated identities
- **WHEN** a client exceeds the configured pending-state or request-log quota
- **THEN** the server rejects or evicts bounded state according to policy
- **AND** does not grow an append-only in-memory or persisted collection
