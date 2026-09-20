## MODIFIED Requirements

### Requirement: Headless process starts without a GUI
The headless runtime SHALL start as a JVM executable with no application window and no system tray. It SHALL initialize logging, dependency injection, the local database, and settings, then start background file-share services and the Web UI listener without waiting for a Compose first frame. It SHALL initialize all applicable GUI business services, including task recovery, sync scheduling, device discovery and connection policies, message reception, and enabled account/configuration/notification services, without requiring a browser session. Desktop and headless SHALL share the same business lifecycle and SHALL NOT start duplicate workers for one host instance. The process SHALL remain running until it receives a termination signal or a fatal startup error. Optional service failures SHALL be observable through management status without silently disabling unrelated available services.

#### Scenario: Process stays alive without a window
- **WHEN** a user launches the headless runtime on a JVM host
- **THEN** no application window or tray icon is shown
- **AND** the process continues running after startup completes

#### Scenario: Services start before any browser connects
- **WHEN** the headless runtime finishes startup
- **THEN** background file-share services that are enabled in settings are already starting or running
- **AND** the Web UI listener is accepting connections

#### Scenario: Scheduled work does not wait for first login
- **WHEN** the runtime starts with an enabled valid sync plan and no browser connects
- **THEN** its schedule runs according to the same policy as Desktop
- **AND** saved connection policies and task recovery are initialized independently of page visits

#### Scenario: Desktop lifecycle is not duplicated
- **WHEN** Desktop starts its shared runtime and renders or recreates its window
- **THEN** a single set of business listeners and workers owns the host state
- **AND** window recreation does not start a second scheduler or account synchronization loop

### Requirement: Embedded Web distribution
The headless runtime distribution SHALL include a production Compose Web `productionExecutable` tree and SHALL serve that tree as the default document root of the Web UI listener. A request for `/` SHALL return the hosted `index.html`. Missing static files SHALL return HTTP 404 without falling back to Easy Share HTML. The packaged distribution SHALL work outside the source checkout, including packaged resource URLs, without requiring a development build directory or an explicit document-root override. Missing or unreadable embedded resources SHALL cause an actionable startup error instead of advertising an unusable Web UI.

#### Scenario: Root path serves the Compose Web shell
- **WHEN** an unauthenticated or authenticated browser GET `/`
- **THEN** the response is the hosted Compose Web `index.html`
- **AND** the page is not the Easy Share visitor template

#### Scenario: Unknown static path is not the file API
- **WHEN** a browser GET a missing static asset path
- **THEN** the listener returns HTTP 404
- **AND** it does not interpret the path as a host filesystem path

#### Scenario: Distribution starts outside the checkout
- **WHEN** a user starts an extracted headless distribution from a clean directory without source build outputs
- **THEN** its default Web URL serves the application and required assets
- **AND** no external document-root property is needed

### Requirement: Graceful shutdown
On SIGINT or SIGTERM the headless runtime SHALL stop accepting management mutations, stop the Web UI listener, close management sessions, stop and await all business services it started, release the single-instance lock, and then exit. In-flight file operation tasks SHALL be checkpointed according to existing task persistence rules rather than deleted. Sync runs, device connections and account workers SHALL follow the same cancellation and persistence rules as Desktop. Runtime shutdown SHALL NOT leave service workers holding listener ports after process exit.

#### Scenario: Interrupt stops listeners
- **WHEN** a running headless runtime receives SIGINT
- **THEN** new Web UI connections are refused after shutdown begins
- **AND** the process exits after releasing the instance lock

#### Scenario: Restart preserves business records
- **WHEN** a runtime with file tasks, sync plans and saved connections shuts down and starts again
- **THEN** records and checkpoints restore according to their existing recovery rules
- **AND** the previous process leaves no duplicate task or scheduler worker
