# headless-management-api Specification

## Purpose
Defines the authenticated LAN protocol that lets browser sessions drive the headless runtime: login, UI intents, pushed application state, and streamed file bytes, without using MCP or Device TLS as the UI transport.

## Requirements
### Requirement: Web UI authentication is required on every non-loopback request
Every management API request from a non-loopback client SHALL require a valid Web UI session. Loopback clients SHALL still complete login before opening a management session. Unauthenticated clients MAY load static Web assets and the login challenge. The Web UI credential SHALL be distinct from MCP Bearer tokens and from file-share access keys. The complete secret SHALL be shown at most once at creation or rotation, and only a hash SHALL be persisted.

#### Scenario: LAN request without session is rejected
- **WHEN** a non-loopback client calls a management API route without a valid session
- **THEN** the server returns HTTP 401
- **AND** no file, setting, or task operation runs

#### Scenario: Static assets remain loadable
- **WHEN** a LAN browser GET `/` without a session
- **THEN** the hosted Compose Web shell is returned
- **AND** management API calls from that page still fail until login succeeds

#### Scenario: MCP token cannot open the Web UI session
- **WHEN** a client presents a valid MCP Bearer token as the Web UI credential
- **THEN** login fails
- **AND** no Web UI session is created

### Requirement: Login creates a per-browser session
Successful login SHALL create a server-side Web UI session bound to one browser, SHALL return a session identifier usable for subsequent API and WebSocket calls, and SHALL reject credentials with HTTP 401 without leaking whether the username or secret was wrong. Sessions SHALL expire after 12 hours of inactivity or on logout. The server SHALL cap concurrent Web UI sessions at 16.

#### Scenario: Valid login opens a session
- **WHEN** a browser submits the correct Web UI credential
- **THEN** the server creates a session
- **AND** later management calls that carry that session succeed

#### Scenario: Idle session expires
- **WHEN** a session has had no management traffic for more than 12 hours
- **THEN** the next management call returns HTTP 401
- **AND** the client must log in again

#### Scenario: Session cap is enforced
- **WHEN** 16 Web UI sessions are already active
- **AND** another browser logs in with valid credentials
- **THEN** the server rejects the new session
- **AND** existing sessions remain usable

### Requirement: Intent and snapshot session
After login the client SHALL open one authenticated WebSocket (or equivalent bidirectional stream) per browser. The client SHALL send UI intents for navigation, selection, settings changes, and file operations. The server SHALL push authoritative snapshots or patches for the domain state shared by all browsers and for that session's navigation and selection. The browser SHALL NOT be the source of truth for the database, settings, task executor, or host filesystem.

#### Scenario: Two browsers share task state
- **WHEN** browser A starts a copy task through an intent
- **THEN** browser B receives an updated task snapshot from the runtime
- **AND** the task executor runs only on the runtime

#### Scenario: Navigation stays per session
- **WHEN** browser A navigates into a directory
- **THEN** browser B's current path does not change
- **AND** both browsers still see the same shared task list

#### Scenario: Intent without a session is rejected
- **WHEN** a client sends an intent on a closed or unknown session
- **THEN** the server closes or refuses the stream
- **AND** no domain mutation occurs

### Requirement: File bytes use authenticated streaming
Listing, metadata, create, rename, delete, copy, and move SHALL go through intents and snapshots. File content download and upload SHALL use authenticated HTTP range streams on the management listener, SHALL NOT use MCP's 4 MiB JSON read cap, and SHALL NOT embed unbounded file bytes in snapshot messages. Upload of a browser-picked local file SHALL create or overwrite the target path on the runtime host.

#### Scenario: Large file download streams
- **WHEN** an authenticated session requests download of a host file larger than 4 MiB
- **THEN** the server streams the bytes over the management HTTP listener
- **AND** the transfer is not rejected for exceeding the MCP read cap

#### Scenario: Snapshot does not contain file payloads
- **WHEN** the server pushes a directory listing snapshot
- **THEN** the message includes names, sizes, and types
- **AND** it does not include file contents

#### Scenario: Browser upload writes the host disk
- **WHEN** an attached browser uploads a file to the current directory
- **THEN** the bytes are stored on the runtime host at that directory
- **AND** a later listing snapshot shows the new entry

### Requirement: Host and Origin protection for LAN browsers
Requests with an `Origin` header SHALL be accepted only when that Origin matches an advertised Web UI origin (loopback or currently bound non-loopback interface URL, including the configured port). Requests without `Origin` SHALL still pass Host validation against advertised hosts. The server SHALL reject DNS-rebinding Host values that are not advertised. Plaintext HTTP SHALL be offered, and the login page SHALL warn that LAN HTTP exposes credentials to on-path observers. HTTPS URLs SHALL be listed before HTTP URLs.

#### Scenario: Matching LAN Origin is accepted
- **WHEN** a browser on the LAN sends management requests whose Origin is the advertised `http://<lan-ip>:12043` origin
- **THEN** the server accepts the Origin check
- **AND** session authentication still applies

#### Scenario: Foreign Origin is rejected
- **WHEN** a management request includes an Origin that is not an advertised Web UI origin
- **THEN** the server rejects the request before session or intent processing

#### Scenario: Unadvertised Host is rejected
- **WHEN** a request uses a Host header that is not loopback, not a bound interface address, and not an explicit advertised host
- **THEN** the server rejects the request
- **AND** no file operation runs

### Requirement: Errors do not leak host secrets
Management API errors SHALL use stable error codes. Logs, snapshots, and error bodies SHALL NOT include Web UI secrets, MCP tokens, or file-share access keys. Absolute paths MAY appear in authenticated snapshots because the operator is browsing the host, but they SHALL NOT appear in unauthenticated error responses.

#### Scenario: Failed login message is generic
- **WHEN** a client submits an incorrect Web UI credential
- **THEN** the response is a generic authentication failure
- **AND** the body does not include the stored credential hash

### Requirement: Device management uses runtime connections
Authenticated sessions SHALL receive the runtime's discovered devices, connection states, pending requests, and available roles. Device credentials SHALL NOT be included. Connect, disconnect, approval, rejection, and certificate confirmation intents SHALL execute against runtime-owned device records.

#### Scenario: Pending request is approved once
- **WHEN** an authenticated browser approves a waiting request with its current timestamp and an existing role
- **THEN** the runtime applies the selected role and publishes the resulting state to all sessions
- **AND** stale or repeated decisions are rejected

#### Scenario: Remote paths retain their endpoint
- **WHEN** a browser requests a connected device's roots or files, or submits a file mutation for that device
- **THEN** the runtime uses its existing device connection and the explicit endpoint identifier
- **AND** an unavailable device does not fall back to the runtime's Local filesystem
