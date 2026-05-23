# browse-share-network Specification

## Purpose
TBD - created by archiving change add-share-network-disk. Update Purpose after archive.
## Requirements
### Requirement: ShareNetwork disk entry
The system SHALL expose a `ShareNetwork` DiskBase entry that represents a link-share HTTP endpoint and can be selected from the network disk switch list.

#### Scenario: Select ShareNetwork from disk switch
- **WHEN** a ShareNetwork entry is present in `NetworkState` and the user selects it
- **THEN** the current desk is set to that ShareNetwork entry

### Requirement: ShareNetwork list requests
When the current desk is ShareNetwork, the system SHALL request directory listings from the link-share Route server using `X-API-Request: true`, a `pwd` query parameter sourced from `ShareNetwork.password`, and a User-Agent derived from `getSocketDevice()`.
The system SHALL tag returned entries with `FileProtocol.Network` and a stable `protocolId` for the ShareNetwork instance.

#### Scenario: List root directory with credentials
- **WHEN** the user opens the ShareNetwork root path
- **THEN** the client issues a Route-mode HTTP GET with `X-API-Request: true`
- **AND** the request includes `pwd` when `ShareNetwork.password` is not blank
- **AND** the User-Agent is derived from `getSocketDevice()`
- **AND** the returned file entries are labeled as `FileProtocol.Network`

### Requirement: ShareNetwork file download
When a user downloads or opens a file from ShareNetwork, the system SHALL download the file bytes from the link-share Route server using `X-API-Request: true`, optional `pwd`, and User-Agent derived from `getSocketDevice()`.

#### Scenario: Download a ShareNetwork file
- **WHEN** the user triggers a download/open for a ShareNetwork file
- **THEN** the client downloads the file via a Route-mode HTTP GET with `X-API-Request: true`
- **AND** the request includes `pwd` when `ShareNetwork.password` is not blank

### Requirement: Link-share server Disk permissions
The link-share HTTP server SHALL expose only shared files whose source Disk has `DiskMenuPermission.share == true`.

#### Scenario: Shareable Disk files are served
- **WHEN** an authorized link-share request targets a file from a Disk with `share=true`
- **THEN** the server resolves the file through that Disk protocol
- **AND** the server returns listing or download content using the existing link-share response format

#### Scenario: Non-shareable Disk files are rejected
- **WHEN** a link-share authorization snapshot contains a file from a Disk with `share=false`
- **THEN** the file is omitted from link-share listings
- **AND** direct route access to that file is rejected without reading its path as a local file

### Requirement: Link-share browser streamed batch download
The link-share browser page SHALL provide a batch download action that streams the current shared path into a ZIP archive in the browser, using `folder-zip-worker.js` with `fflate.min.js` and a streaming browser save path without buffering the full archive in memory.

#### Scenario: Stream current share path as ZIP
- **GIVEN** the browser has an authorized link-share session
- **AND** the current path contains files or directories
- **WHEN** the user starts streamed batch download
- **THEN** the page recursively requests directory listings using the existing link-share JSON listing contract
- **AND** streams each included file into the ZIP worker under its relative archive path
- **AND** writes ZIP chunks to the browser save stream as they are produced
- **AND** the resulting archive preserves nested directory structure.

#### Scenario: Streamed batch download unavailable
- **GIVEN** the browser cannot use the secure streamed save path, StreamSaver cannot initialize, or the ZIP worker cannot initialize before archive output starts
- **WHEN** the user starts streamed batch download
- **THEN** the page explains that streamed batch download is unavailable
- **AND** keeps the existing script download option available as a fallback.

#### Scenario: Cancel streamed batch download
- **GIVEN** a streamed batch download is running
- **WHEN** the user cancels the download
- **THEN** pending directory requests, file reads, ZIP worker tasks, and save-stream writes are stopped or abandoned
- **AND** the page returns to an idle state without starting another download automatically.

### Requirement: Link-share batch downloads preserve share boundaries
Streamed batch downloads SHALL enforce the same link-share authorization, hidden-file visibility, and Disk share permission boundaries as normal link-share browsing and direct file downloads.

#### Scenario: Hidden or unauthorized entries are excluded
- **GIVEN** the active link-share session is not allowed to view hidden files
- **WHEN** the user starts streamed batch download from a shared directory that contains hidden children
- **THEN** hidden children are not listed into the ZIP traversal
- **AND** direct reads for hidden paths are rejected if requested manually.

#### Scenario: Share permission changes during traversal
- **GIVEN** an entry was visible when traversal began
- **AND** the source Disk becomes unavailable or loses link-share permission before that file is read
- **WHEN** the batch download attempts to read the file
- **THEN** the server rejects the read using the existing link-share response semantics
- **AND** the page reports the batch download failure or partial failure without bypassing the permission check.
