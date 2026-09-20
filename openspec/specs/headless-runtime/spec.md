# headless-runtime Specification

## Purpose
Provides a no-window JVM FolderSpan process that owns the host disk, database, and background services, hosts the Web UI, and stays reachable on the local network without a Compose window.

## Requirements
### Requirement: Headless process starts without a GUI
The headless runtime SHALL start as a JVM executable with no application window and no system tray. It SHALL initialize logging, dependency injection, the local database, and settings, then start background file-share services and the Web UI listener without waiting for a Compose first frame. It SHALL remain running until it receives a termination signal or a fatal startup error.

#### Scenario: Process stays alive without a window
- **WHEN** a user launches the headless runtime on a JVM host
- **THEN** no application window or tray icon is shown
- **AND** the process continues running after startup completes

#### Scenario: Services start before any browser connects
- **WHEN** the headless runtime finishes startup
- **THEN** background file-share services that are enabled in settings are already starting or running
- **AND** the Web UI listener is accepting connections

### Requirement: Single-instance lock against Desktop GUI
The headless runtime SHALL take an exclusive local lock before binding listeners. If the Desktop GUI already holds that lock, or if the headless runtime is already running, the new process SHALL exit with a non-zero status and an actionable error, and SHALL NOT bind the Web UI port. The Desktop GUI SHALL fail the same lock in the reverse direction so the two entries cannot share the conflicting listener ports.

#### Scenario: Second runtime is rejected
- **WHEN** a headless runtime is already running on the host
- **AND** the user starts another headless runtime
- **THEN** the second process exits without replacing the first
- **AND** the first process keeps its listeners

#### Scenario: Desktop GUI and runtime cannot co-own ports
- **WHEN** the Desktop GUI is already running
- **AND** the user starts the headless runtime
- **THEN** the headless runtime exits with an error that names the conflicting instance
- **AND** the Desktop GUI keeps its listeners

### Requirement: LAN Web UI listener and advertised URLs
The headless runtime SHALL serve the Compose Web static assets and the management API from one listener whose configured public port defaults to `12043`. The listener SHALL bind all available interfaces for LAN browser access and SHALL accept HTTP and HTTPS on that port using the existing device TLS identity for HTTPS. At startup the process SHALL print loopback and non-loopback URLs to standard output, with HTTPS listed before HTTP.

#### Scenario: Browser opens loopback URL
- **WHEN** the runtime is running
- **AND** a local browser requests the printed loopback Web UI URL
- **THEN** the listener returns the hosted Compose Web page

#### Scenario: LAN browser opens interface URL
- **WHEN** the runtime has at least one non-loopback IPv4 address
- **AND** another device on the LAN requests the printed non-loopback Web UI URL
- **THEN** the listener accepts the HTTP or HTTPS connection
- **AND** does not require the request to originate on loopback

### Requirement: Embedded Web distribution
The headless runtime distribution SHALL include a production Compose Web `productionExecutable` tree and SHALL serve that tree as the default document root of the Web UI listener. A request for `/` SHALL return the hosted `index.html`. Missing static files SHALL return HTTP 404 without falling back to Easy Share HTML.

#### Scenario: Root path serves the Compose Web shell
- **WHEN** an unauthenticated or authenticated browser GET `/`
- **THEN** the response is the hosted Compose Web `index.html`
- **AND** the page is not the Easy Share visitor template

#### Scenario: Unknown static path is not the file API
- **WHEN** a browser GET a missing static asset path
- **THEN** the listener returns HTTP 404
- **AND** it does not interpret the path as a host filesystem path

### Requirement: Graceful shutdown
On SIGINT or SIGTERM the headless runtime SHALL stop the Web UI listener, close management sessions, stop background services it started, release the single-instance lock, and then exit. In-flight file operation tasks SHALL be checkpointed according to existing task persistence rules rather than deleted.

#### Scenario: Interrupt stops listeners
- **WHEN** a running headless runtime receives SIGINT
- **THEN** new Web UI connections are refused after shutdown begins
- **AND** the process exits after releasing the instance lock
