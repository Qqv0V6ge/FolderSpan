## MODIFIED Requirements

### Requirement: Archive streams SHALL use one transport-neutral format

The system SHALL use only the current self-describing FSAR2 stream format for archive batches carried over Session, QUIC device sessions, and link-share HTTP bodies, with entry headers, relative paths, uncompressed sizes, and an explicit end marker.

#### Scenario: Device and local endpoints exchange an archive stream
- **WHEN** an eligible Device-to-Local or Local-to-Device batch is transferred over the selected Session or QUIC device transport
- **THEN** the sender SHALL produce the shared FSAR stream on one archive stream
- **AND** the receiver SHALL decode and write its entries incrementally.

#### Scenario: Device-to-Device relays without local staging
- **WHEN** an eligible batch is copied between two different devices
- **THEN** the coordinator SHALL pipe the source device's FSAR bytes to the target device with bounded backpressure
- **AND** it SHALL NOT materialize a complete archive or a temporary local file tree
- **AND** the target device SHALL validate and extract the stream.

#### Scenario: Share paths reuse existing transport ownership
- **WHEN** an approved native share is saved locally or copied to another device
- **THEN** it SHALL inherit the Device-to-Local or Device-to-Device archive behavior
- **AND** it SHALL NOT introduce a separate native share byte protocol.

#### Scenario: Link-share download uses the same format
- **WHEN** an eligible link-share batch is downloaded by a client that supports archive streaming
- **THEN** `/api/share/archive-download` SHALL return the shared self-describing FSAR stream in its HTTP body
- **AND** device-port HTTP archive routes SHALL remain unavailable.

### Requirement: Compression SHALL be optional and cover the complete frame sequence

The system SHALL negotiate `none` and supported stream compression codecs before an archive transfer, record the selected codec once in the self-describing stream prelude, and apply compression as one continuous stream around the complete FSAR entry-frame sequence rather than once per file.

#### Scenario: Constrained device transport selects fast compression
- **WHEN** both native peers support zstd and the selected policy identifies the connection as bandwidth-constrained, including a QUIC/WAN transfer
- **THEN** the sender SHALL use the configured fast zstd level for the complete archive frame sequence
- **AND** the receiver SHALL decompress it incrementally before decoding entries.

#### Scenario: Local network favors framing without compression
- **WHEN** the transfer uses a Session/LAN connection and policy does not identify bandwidth pressure
- **THEN** the sender SHALL use the `none` codec by default
- **AND** the batch SHALL still receive the fixed-cost reduction from shared framing.

#### Scenario: Platform codec negotiation selects a current codec
- **WHEN** the endpoints have no common compressed codec or a JS/Wasm client cannot provide streaming compression
- **THEN** they SHALL negotiate `none` when the client can stream FSAR
- **AND** an endpoint that does not implement the current archive protocol SHALL fail explicitly rather than emulate an older peer.

#### Scenario: Stream identifies its codec independently of its pipe
- **WHEN** a receiver opens an FSAR archive stream from Session, QUIC, or HTTP
- **THEN** it SHALL determine the archive version and compression codec from the FSAR prelude
- **AND** it SHALL NOT depend solely on transport-specific headers to decode the body.

### Requirement: Archive protocol SHALL reject development-era legacy formats

The system SHALL use FSAR2 as the only archive version, negotiate only codecs and resource limits, and reject FSAR1, requests without current codec capabilities, unknown versions, and unknown codecs without attempting extraction.

#### Scenario: Current peers use FSAR2
- **WHEN** endpoints start an archive transfer
- **THEN** they SHALL use FSAR2 with the negotiated codec on every supported transport.

#### Scenario: Legacy stream is rejected
- **WHEN** a receiver obtains an FSAR1 stream or a link-share request omits current codec capabilities
- **THEN** it SHALL reject the transfer before extracting entries.

#### Scenario: Device peer omits current archive capabilities
- **WHEN** a Session or QUIC device peer does not provide valid current archive capabilities
- **THEN** connection or archive negotiation SHALL fail explicitly
- **AND** it SHALL NOT restore or call device HTTP archive routes.
