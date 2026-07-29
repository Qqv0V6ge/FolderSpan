## MODIFIED Requirements

### Requirement: Link-share browser HTTPS counterpart
The system SHALL expose LinkShare browser routes, static assets, authorization, listings, uploads, downloads, generated artifacts, and shared file bodies over HTTPS on the configured public port. The plaintext listener SHALL serve only a bounded secret-free HTTPS upgrade page and SHALL NOT accept credentials, sessions, signaling, or file operations.

#### Scenario: Default link opens over HTTPS
- **WHEN** the application presents or opens a LinkShare browser URL
- **THEN** the URL uses `https://`
- **AND** the URL uses the configured LinkShare public port
- **AND** the application presents the endpoint identity or fingerprint needed for trust enrollment

#### Scenario: Plaintext request contains a sensitive route
- **WHEN** a client sends authorization, listing, upload, download, session, or generated-artifact traffic over plaintext HTTP
- **THEN** the listener rejects the request without processing or logging credentials
- **AND** returns only bounded secret-free HTTPS guidance

#### Scenario: HTTPS serves LinkShare functionality
- **WHEN** an authorized client uses the HTTPS LinkShare endpoint
- **THEN** the endpoint serves the page, static assets, JSON listings, authorized file downloads, uploads, and generated artifacts
- **AND** uses the device TLS identity

### Requirement: Link-share HTTP and HTTPS port behavior is preserved
The first-party LinkShare server SHALL reserve the configured public port for TLS-protected LinkShare functionality. If plaintext protocol detection remains on that port, plaintext connections SHALL be restricted to a secret-free upgrade response and SHALL NOT reach LinkShare business routes.

#### Scenario: HTTPS LinkShare browsing works on the configured public port
- **WHEN** a browser opens the HTTPS LinkShare URL
- **THEN** the first-party server returns the normal LinkShare page and API routes on the configured public port
- **AND** credentials, sessions, listings, uploads, and downloads remain inside TLS

#### Scenario: Plaintext protocol is detected on the public port
- **WHEN** the public port receives a plaintext HTTP request
- **THEN** the server returns a bounded upgrade response or closes the connection
- **AND** does not dispatch the request to authorization, listing, upload, download, signaling, or file handlers

#### Scenario: Separate plaintext business listener is not started
- **WHEN** `HttpShareFileServer.start(port)` starts the LinkShare server
- **THEN** the implementation does not start another plaintext listener that serves LinkShare business routes

## ADDED Requirements

### Requirement: Device auto-connect proves possession of saved identity
Device auto-connect SHALL require the connecting peer to prove possession of the private key corresponding to the saved certificate fingerprint and SHALL bind the proof to the current challenge, connection, and device identity.

#### Scenario: Caller repeats a discoverable fingerprint
- **WHEN** a LAN caller supplies a trusted device ID and its saved fingerprint without a valid challenge proof
- **THEN** the device-connect route rejects auto-connect
- **AND** does not issue the saved device role token

#### Scenario: Saved device proves key possession
- **WHEN** a saved device signs the current server challenge with the key matching its pinned certificate
- **THEN** the server may complete auto-connect for that authenticated device identity

### Requirement: Native HTTP connections have absolute deadlines
Android, iOS, and JVM HTTP/HTTPS servers SHALL enforce finite handshake, header, idle-read, total-request, and shutdown deadlines, and SHALL release connection permits when a deadline expires or the service stops.

#### Scenario: Client trickles request bytes
- **WHEN** a client sends bytes slowly enough to remain below per-read timeouts but exceeds the total header or request deadline
- **THEN** the server closes the connection
- **AND** releases its connection permit

#### Scenario: Service stops with incomplete clients
- **WHEN** the HTTP service stops while clients are mid-handshake or mid-request
- **THEN** all active sockets are closed within the configured shutdown deadline

### Requirement: Buffered and chunked bodies have pre-dispatch limits
Every buffered or chunked request body SHALL have a route-specific finite byte limit enforced while framing is read and before authorization or business dispatch allocates the complete body.

#### Scenario: Unauthenticated password body is oversized
- **WHEN** a client sends a password request body larger than the configured authorization limit
- **THEN** the server rejects the request without buffering the full body
- **AND** does not invoke the password handler

#### Scenario: Chunked request exceeds aggregate limit
- **WHEN** the sum of chunk payloads exceeds the configured route limit
- **THEN** the server terminates the request and releases all buffered chunks

## REMOVED Requirements

### Requirement: Link-share HTTPS consent guidance
**Reason**: HTTPS is now the default and mandatory transport for all LinkShare business routes, so navigation from a credential-bearing HTTP page is no longer an allowed workflow.

**Migration**: Present certificate trust guidance before opening the HTTPS URL, migrate saved links to `https://`, and keep only a secret-free plaintext upgrade page.
