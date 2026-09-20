## MODIFIED Requirements

### Requirement: Native MCP Streamable HTTP endpoints
The system SHALL expose MCP on Android, Desktop, iOS, and the headless JVM runtime through an independent listener whose configured public port defaults to `52137`. The listener SHALL bind all available interfaces for LAN access, SHALL serve stateful Streamable HTTP at `/mcp`, SHALL serve stateless POST-only Streamable HTTP at `/mcp/stateless`, and SHALL NOT provide a stdio transport. Android, Desktop, iOS, and the headless runtime SHALL accept both HTTP and HTTPS on the configured public port using the existing device TLS identity for HTTPS.

#### Scenario: LAN client connects to stateful endpoint
- **WHEN** an authenticated LAN client sends a valid MCP `initialize` request to `/mcp`
- **THEN** the server returns a negotiated MCP initialize result and an `Mcp-Session-Id`
- **AND** subsequent POST, GET/SSE, and DELETE requests using that session ID follow Streamable HTTP semantics

#### Scenario: Stateless client connects
- **WHEN** an authenticated client sends a valid JSON-RPC request to `/mcp/stateless`
- **THEN** the server processes that request without creating or requiring an MCP session
- **AND** GET or DELETE on `/mcp/stateless` returns Method Not Allowed

#### Scenario: Unsupported platform opens MCP settings
- **WHEN** the MCP management screen is opened on standalone JS or Wasm that is not attached to a headless runtime
- **THEN** the screen reports that inbound MCP serving is unavailable on that platform
- **AND** it does not attempt to start a listener

#### Scenario: Headless runtime serves MCP without a window
- **WHEN** MCP is enabled in settings and the headless runtime starts
- **THEN** the independent MCP listener starts on the configured port without a Compose first frame
- **AND** an authenticated LAN client can call `/mcp`

### Requirement: MCP management entry and lifecycle
`ToolboxScreen` SHALL contain an MCP entry that opens a Material 3 management screen. The screen SHALL expose enabled/running/error status, a switch that starts or stops the service, public port, advertised addresses, and Token create/edit/disable/delete operations. Port or listener-affecting changes SHALL restart the service when the user applies them, and SHALL preserve unrelated file-share services. When the screen is opened from Web attached to a headless runtime, those controls SHALL operate the runtime MCP listener rather than reporting JS/Wasm as unsupported.

#### Scenario: Enable MCP service
- **WHEN** the user enables MCP on a supported native platform or from an attached Web session
- **THEN** the independent MCP listener starts on the configured port and all interfaces
- **AND** the screen reflects running state or an actionable startup error

#### Scenario: Change MCP port
- **WHEN** the user saves a valid port different from the running port
- **THEN** the service restarts on the new port
- **AND** the advertised URLs update without changing the device API port

#### Scenario: Attached Web does not start a browser MCP listener
- **WHEN** an attached Web user enables MCP
- **THEN** the headless runtime starts or keeps the MCP listener
- **AND** the browser itself does not bind port `52137`
