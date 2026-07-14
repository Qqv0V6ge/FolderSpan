# http-file-transfer-status Specification

## Purpose
TBD - created by archiving change add-http-transfer-status-headers. Update Purpose after archive.
## Requirements
### Requirement: HTTP file byte routes SHALL expose transfer status headers
The system SHALL include transfer tuning status headers on HTTP responses for `/api/files/write-bytes`, `/api/files/read-bytes`, `/api/files/append-content`, and `/api/share/read-bytes` without changing the existing protobuf response body types.

#### Scenario: Successful byte response includes status
- **WHEN** a selected route completes successfully
- **THEN** the response body matches the previous route contract
- **AND** the response includes `X-FolderSpan-Transfer-*` headers with recommended chunk size, recommended parallel requests, maximum limits, active request count, busy flag, retry delay, and sample time.

#### Scenario: Older clients ignore status
- **WHEN** a client decodes only the protobuf response body
- **THEN** the selected routes remain decodable using the previous body type.

### Requirement: HTTP file clients SHALL adapt later requests from transfer status
The HTTP file clients SHALL parse transfer status headers when present and use the latest valid values to tune later chunk requests. Device direct HTTP transfers SHALL keep byte-route file chunks no larger than the device-direct byte-route limit, SHALL use a bounded in-flight budget, SHALL allow Raw TLS HTTP/1.1 connections to be reused across sequential byte-route requests, SHALL allow device-to-device large file copies to overlap source reads and destination writes with bounded queue depth, SHALL allow device-to-local downloads to use bounded long range stream requests, and SHALL allow low-pressure recommendations up to `MAX_CONCURRENT_FILE_CHUNKS` while applying busy retry delays only to later chunk scheduling.

#### Scenario: Valid status tunes later chunks
- **WHEN** a client receives valid transfer status headers
- **THEN** later HTTP chunk scheduling uses the recommended chunk size and parallel request count within safe local limits
- **AND** device direct HTTP transfers do not exceed the advertised device-direct maximum chunk size
- **AND** device direct HTTP transfers do not exceed their configured in-flight byte budget
- **AND** sequential Raw TLS byte-route requests can reuse an existing HTTP/1.1 connection unless either side requests close
- **AND** device-to-device large file copies may prefetch read chunks while previous chunks are being written within bounded queue depth
- **AND** a busy response with a retry delay postpones scheduling only subsequent chunks.

#### Scenario: Device direct routes can advertise larger chunks without changing Share limits
- **WHEN** a device direct `/api/files/read-bytes` or `/api/files/write-bytes` response includes transfer status
- **THEN** it MAY advertise a 16MB maximum chunk size for later device direct byte-route requests
- **AND** clients still clamp actual concurrency by the 128MB in-flight budget
- **AND** Share routes continue to advertise and enforce the generic 8MB range limit.

#### Scenario: Device direct schedulers preserve larger chunks across copy flows
- **WHEN** HTTP device direct clients receive a valid 16MB transfer status recommendation
- **THEN** local-device, device-local, device-device, and recovery/relay schedulers SHALL preserve the 16MB device-direct protocol ceiling within local in-flight limits
- **AND** Path copy schedulers MAY use a smaller aligned runtime chunk size when doing so increases usable request parallelism under the same in-flight byte budget
- **AND** single-file device-device copies MAY use independent source-read and target-write request permits
- **AND** multi-file directory copies still retain task-level request bounding.

#### Scenario: Device downloads avoid per-fragment local writes
- **WHEN** a device direct download writes a remote file range to a local target
- **THEN** the client SHALL write each validated HTTP range to the target file using a bounded range buffer or platform streaming strategy
- **AND** the default hot path SHALL avoid issuing local file writes for every HTTP/TLS network sub-fragment when that lowers throughput
- **AND** it SHALL avoid routing each network sub-chunk through an intermediate `Flow<Pair<Long, ByteArray>>`
- **AND** progress, cancellation, pause checks, and range validation remain enforced.

#### Scenario: Device downloads can use long range streams
- **WHEN** a device direct large file is downloaded to local storage
- **THEN** the client MAY request `/api/files/stream-file` ranges larger than the byte-route chunk limit while staying within the device-direct stream range limit
- **AND** it SHALL preserve enough stream parallelism to fill high-speed local network links while bounding per-stream buffers
- **AND** it SHALL allow the client target stream range size to be lower than the server stream range limit when that improves request rolling and link utilization
- **AND** the server SHALL enforce the same authorization and file range validation used by `/api/files/read-bytes`
- **AND** if the long stream path fails or is unavailable, the client SHALL fall back to `/api/files/read-bytes` for unfinished ranges only
- **AND** existing `/api/files/read-bytes` and `/api/files/write-bytes` payload semantics remain unchanged.

#### Scenario: Low pressure recommends high concurrency
- **WHEN** the server observes low active byte-route pressure
- **THEN** it MAY recommend parallel request counts up to `MAX_CONCURRENT_FILE_CHUNKS`
- **AND** clients still clamp actual concurrency by local memory and task limits.

#### Scenario: High pressure preserves busy retry
- **WHEN** the server observes saturated active byte-route pressure or very slow recent requests
- **THEN** it marks transfer status busy
- **AND** it includes a bounded retry delay for later chunk scheduling.

#### Scenario: Missing or invalid status falls back safely
- **WHEN** transfer status headers are missing or invalid
- **THEN** the client uses the existing fixed defaults for chunk size and concurrency.

### Requirement: HTTP share transfer routes SHALL expose transfer status headers
The system SHALL include transfer tuning status headers on share byte-transfer responses so clients can adapt range size and parallelism.

#### Scenario: Successful share read-bytes response includes status
- **WHEN** `/api/share/read-bytes` returns a file range successfully
- **THEN** the response body is raw octet-stream data for the requested range
- **AND** the response includes `X-FolderSpan-Transfer-*` headers with the latest transfer status snapshot.

#### Scenario: Successful share stream response includes status
- **WHEN** `/api/share/stream-file` returns a file range successfully
- **THEN** the response body is raw octet-stream data for the requested range
- **AND** the response includes `X-FolderSpan-Transfer-*` headers with the latest transfer status snapshot.

### Requirement: HTTP device transfers SHALL adapt stability and throughput
The system SHALL use an adaptive device-direct HTTP transfer plan that adjusts byte-route chunk size, stream range size, transfer parallelism, queue depth, and request timeout from recent transfer results, runtime memory pressure, and transfer status headers.

#### Scenario: Stable transfer increases throughput
- **GIVEN** a device-direct HTTP transfer has consecutive successful ranges with low latency and no busy status
- **WHEN** the planner prepares later ranges
- **THEN** it SHALL increase range size or parallelism within protocol, memory, in-flight byte, and server-advertised limits
- **AND** it SHALL preserve the existing maximum device-direct byte-route and stream-route range limits.

#### Scenario: Timeout reduces transfer pressure
- **GIVEN** a device-direct HTTP range request times out or receives a busy transfer status
- **WHEN** the planner prepares later ranges
- **THEN** it SHALL reduce parallelism before scheduling more work
- **AND** it SHALL lower the selected range size when range duration or memory pressure indicates that the current size is unsafe.

#### Scenario: Timeout is derived from range and throughput
- **GIVEN** the planner has a selected range size and recent observed throughput
- **WHEN** it creates a later range request
- **THEN** the request timeout SHALL be computed from the selected range size and observed throughput with bounded minimum and maximum values
- **AND** the timeout SHALL NOT rely on the previous fixed 20 second byte-route deadline for all range sizes.

### Requirement: Large device-direct reads SHALL prefer stream-file
The system SHALL prefer `/api/files/stream-file` for large device-direct file reads and SHALL keep `/api/files/read-bytes` for small reads or fallback.

#### Scenario: Large range uses stream route
- **GIVEN** a device-direct copy or relay needs to read a large file range
- **WHEN** the adaptive planner selects a stream range
- **THEN** the client SHALL request `/api/files/stream-file`
- **AND** the local destination SHALL be written as bytes arrive using bounded buffers.

#### Scenario: Small range can use read-bytes
- **GIVEN** a device-direct copy or relay needs to read a small file range
- **WHEN** the planner determines byte-route transfer is cheaper
- **THEN** the client MAY request `/api/files/read-bytes`
- **AND** it SHALL still enforce range length validation and transfer status parsing.

#### Scenario: Stream failure falls back by unfinished range
- **GIVEN** a stream-file range fails before the whole file is complete
- **WHEN** retry or fallback is attempted
- **THEN** the client SHALL retry only unfinished ranges according to the existing checkpoint and task retry behavior
- **AND** it SHALL NOT restart already completed file ranges solely because the stream route failed.

### Requirement: Large device-direct writes SHALL prefer stream-upload
The system SHALL prefer `/api/files/stream-upload` for large local-to-device file writes and SHALL keep `/api/files/write-bytes` for small writes or fallback.

#### Scenario: Large local write uses stream upload
- **GIVEN** a local-to-device copy needs to write a large file range
- **WHEN** the adaptive planner selects a stream write range
- **THEN** the client SHALL request `/api/files/stream-upload`
- **AND** the request body SHALL be written from local file chunks using bounded buffers.

#### Scenario: Stream upload preserves write validation
- **WHEN** `/api/files/stream-upload` receives a request
- **THEN** the server SHALL enforce the same authorization, destination path validation, and range validation used by `/api/files/write-bytes`
- **AND** it MAY allow larger request bodies within the device-direct stream range limit.

#### Scenario: Stream upload failure falls back safely
- **GIVEN** a stream-upload range fails before the copy completes
- **WHEN** fallback is attempted
- **THEN** the client SHALL use `/api/files/write-bytes` without changing the existing protobuf payload semantics
- **AND** pause, cancel, request tracking, progress, retry metadata, and task result reporting remain enforced.

### Requirement: Web local stream writes SHALL coalesce fragments
The JS and Wasm local file writers SHALL aggregate small incoming byte-stream fragments into bounded local writes when streaming a known byte range to browser-backed storage.

#### Scenario: Small stream fragments become bounded writes
- **GIVEN** a JS or Wasm target receives many small stream fragments for a known file range
- **WHEN** `writeByteStream` writes the range
- **THEN** it SHALL buffer fragments up to the configured buffer size before committing local chunks
- **AND** it SHALL still report progress using the committed chunk offsets and sizes.

### Requirement: HTTP small-file batches SHALL use archive streams
The system SHALL provide first-party archive stream routes for eligible small-file batches while preserving existing byte and stream routes for large files, unsupported peers, and fallback.

#### Scenario: Share small-file folder download uses archive stream
- **GIVEN** a Share-to-local folder copy contains many eligible small files
- **WHEN** the client schedules the copy batch
- **THEN** it SHALL request `/api/share/archive-download` for grouped small files
- **AND** it SHALL write decoded file entries to the local target as they arrive
- **AND** ineligible files SHALL continue through the existing Share byte or stream routes.

#### Scenario: Device small-file folder download uses archive stream
- **GIVEN** a Device-to-local folder copy contains many eligible small files
- **WHEN** the client schedules the copy batch
- **THEN** it SHALL request `/api/files/archive-download` for grouped small files
- **AND** large files SHALL continue through existing adaptive read-bytes or stream-file routes.

#### Scenario: Local small-file folder upload uses archive stream
- **GIVEN** a local-to-Device folder copy contains many eligible small files
- **WHEN** the client schedules the copy batch
- **THEN** it SHALL upload a FolderSpan archive stream to `/api/files/archive-upload`
- **AND** the server SHALL extract entries under the validated destination root
- **AND** ineligible files SHALL continue through the existing write-bytes route.

#### Scenario: Archive stream fallback preserves existing routes
- **GIVEN** an archive stream route is unavailable, rejected, canceled, or fails before all entries complete
- **WHEN** the file task continues processing remaining entries
- **THEN** entries not confirmed complete SHALL be retried through the existing per-file transfer path
- **AND** entries already confirmed complete SHALL NOT be transferred again.

#### Scenario: Archive transfer reports transfer status
- **WHEN** an archive download or upload route returns a response
- **THEN** it SHALL include `X-FolderSpan-Transfer-*` headers where the existing transfer status model applies
- **AND** clients SHALL parse those headers for later scheduling without changing archive frame semantics.

