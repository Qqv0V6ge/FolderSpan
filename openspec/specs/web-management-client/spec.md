# web-management-client Specification

## Purpose
Describes how the existing Compose Web app attaches to a headless runtime as a display-only client, while standalone hosted Web keeps today's in-browser behavior.

## Requirements
### Requirement: Attached versus standalone mode
When the Compose Web app is served by a headless runtime, it SHALL run in attached mode. When it is served from any other origin, it SHALL run in standalone mode. Attached mode SHALL be detected from a same-origin bootstrap resource provided by the runtime, not from a compile-time-only flag that would break the standalone distribution.

#### Scenario: Runtime-hosted page is attached
- **WHEN** the user opens the Web UI URL printed by the headless runtime
- **THEN** the app reads the same-origin bootstrap resource
- **AND** it enters attached mode

#### Scenario: CDN or dev-server page stays standalone
- **WHEN** the user opens the JS or Wasm distribution from a host that does not provide the runtime bootstrap resource
- **THEN** the app stays in standalone mode
- **AND** it does not call a headless management API

### Requirement: Attached Web is display-only for domain state
In attached mode the browser SHALL render the existing FolderSpan pages using snapshots from the runtime. It SHALL send user actions as intents. It SHALL NOT create an authoritative local SQLDelight database, SHALL NOT run a local file-operation task executor, and SHALL NOT treat the in-memory file tree as the host Local desk.

#### Scenario: Settings change is stored on the runtime
- **WHEN** an attached user changes an application setting in the Web page
- **THEN** the runtime persists that setting
- **AND** another attached browser later receives the updated setting snapshot

#### Scenario: Browser refresh restores runtime state
- **WHEN** an attached browser reloads after login
- **THEN** the pages show the runtime's current tasks, settings, and file connections
- **AND** they do not restore a distinct browser-only database

#### Scenario: Standalone Web still uses local state
- **WHEN** a standalone Web user changes a setting
- **THEN** that setting is stored in the browser
- **AND** no headless runtime is required

### Requirement: Attached login and reconnect
Attached mode SHALL show a login surface until a Web UI session exists. After session expiry or runtime disconnect, the UI SHALL return to login or a reconnecting state and SHALL NOT keep applying stale snapshots as if they were live. A successful reconnect SHALL resume the previous session's navigation when the server still holds that session; otherwise the user SHALL log in again.

#### Scenario: First visit requires login
- **WHEN** an attached browser has no valid session
- **THEN** file pages are not shown as the host disk
- **AND** the user is prompted to authenticate

#### Scenario: Runtime restart drops the session
- **WHEN** the headless runtime restarts
- **AND** a previously attached browser still has the old session id
- **THEN** the next management call fails authentication
- **AND** the UI prompts for login again

### Requirement: Attached pages keep existing navigation chrome
Attached mode SHALL reuse the existing Compose navigation and file pages rather than the Easy Share HTML visitor UI. Window size and layout breakpoints SHALL continue to be computed in the browser. Theme and language SHALL follow runtime settings after login.

#### Scenario: Main file page is the Compose app
- **WHEN** an attached user is logged in
- **THEN** the visible shell is the existing Compose main screen
- **AND** it is not the Easy Share static template

#### Scenario: Narrow viewport still adapts locally
- **WHEN** an attached browser is resized below the existing compact breakpoint
- **THEN** the layout switches using the browser viewport
- **AND** that resize does not require a round trip before the layout can change

### Requirement: Attached device controls use runtime state
Attached Web SHALL display runtime discovery and connection snapshots in the existing device controls. It SHALL forward manual address connection, discovered-device connection, disconnection, and pending-request decisions to the runtime, without starting browser discovery or device sessions.

#### Scenario: User connects a discovered device
- **WHEN** an attached user connects a device shown in the runtime snapshot
- **THEN** the runtime establishes the connection
- **AND** the browser can browse its roots and directory listings through the runtime

#### Scenario: Incoming connection needs authorization
- **WHEN** the runtime reports a pending connection request
- **THEN** the browser offers the runtime's roles for explicit selection before approval
- **AND** rejection requires no role selection

#### Scenario: Runtime session becomes unavailable
- **WHEN** snapshot refresh fails or the session expires
- **THEN** the browser clears the displayed device connections and returns to login
