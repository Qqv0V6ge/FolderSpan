## MODIFIED Requirements
### Requirement: HTTP file clients SHALL adapt later requests from transfer status
The HTTP file clients SHALL parse transfer status headers when present and use the latest valid values to tune later chunk requests. Device direct HTTP transfers SHALL keep file chunks no larger than the existing 8MB limit, SHALL use a bounded in-flight budget, and SHALL allow low-pressure recommendations up to `MAX_CONCURRENT_FILE_CHUNKS` while applying busy retry delays only to later chunk scheduling.

#### Scenario: Valid status tunes later chunks
- **WHEN** a client receives valid transfer status headers
- **THEN** later HTTP chunk scheduling uses the recommended chunk size and parallel request count within safe local limits
- **AND** device direct HTTP transfers do not exceed the 8MB maximum chunk size
- **AND** device direct HTTP transfers do not exceed their configured in-flight byte budget
- **AND** a busy response with a retry delay postpones scheduling only subsequent chunks.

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
