## Context

See proposal.md for why the split exists. Compose Web already mounts the full `App()` shell. JS/Wasm `PathUtils` / `FileUtils` only back an in-memory tree. Desktop `main.kt` wraps the process in `application { Window }` and starts `startBackgroundShareServices` after the first frame. `RawTlsHttpServer` on port `12040` is a TLS ALPN `folderspan/1` device listener; AGENTS.md forbids browsers from using that port as HTTP. MCP on `52137` is a 4 MiB JSON-RPC automation API, not a UI protocol. Easy Share HTML is a visitor share page, not the Compose file manager.

The operator choice for this change is LAN browsers plus a true thin client: the JVM process owns SQLDelight, settings, `FileState`, the task executor, and network/device connections. The browser renders existing pages from pushed state.

## Goals / Non-Goals

**Goals:**

- Extract a GUI-free JVM startup path that can host the same core graph Desktop uses.
- Give LAN browsers a dedicated, authenticated Web UI listener that serves the production Web distribution and a session protocol.
- Keep standalone Web (CDN / Gradle browser run) behavior intact.
- Reuse FileEndpointGateway, task persistence, network clients, and Raw HTTP/TLS components instead of a second filesystem stack.

**Non-Goals:**

- Remote pixel projection or running Compose on the server.
- Using WebRTC Device Session as the attached Web transport.
- Letting a phone FolderSpan app treat the runtime as a newly specified device type (existing device TLS/WebRTC on the runtime may still start as today's background services, but that is not the Web UI path).
- Replacing or deleting Desktop GUI.
- Introducing Ktor Server or MCP-as-UI.

## Decisions

### 1. New `app/headlessRuntime` module, Desktop GUI stays

Add a JVM entry module with `main()` that calls `installAppLogging()`, `initKoin()`, a shared `startFolderSpanRuntime()` (database ready, settings, background share services, MCP lifecycle from settings, Web UI listener), then blocks on cancellation. It depends on `:core` and the Web distribution resources, not Compose Desktop `application` / tray.

Desktop keeps `app/desktopApp`. Both entries take the same exclusive instance lock (file lock under the app data directory) before binding listeners so `12040` / `1204` / `12042` / `52137` / `12043` cannot be owned twice.

Alternative considered: `--headless` flag on desktopApp. Rejected because the process would still pull Compose Desktop, tray, and window lifecycle, and packaging would keep a GUI runtime for a server-style binary.

### 2. Dedicated Web UI port `12043`, not `12040` or `52137`

Serve static Web + management API on a new listener defaulting to `12043`, HTTP and HTTPS on all interfaces, internal plaintext/TLS split following the MCP pattern, device TLS identity for HTTPS.

`12040` cannot speak HTTP to browsers. Adding `/` wasm to MCP would mix automation tokens with a file-manager UI and inherit MCP's loopback-only Origin rule, which blocks LAN browsers.

Easy Share (`1204`) stays the visitor protocol.

### 3. Same-origin hosted Web, JS production tree first

The runtime distribution embeds `app/webApp` productionExecutable. Default packaged UI is the **JS** tree (`jsBrowserDistribution`): it is the smaller, already-shipped browser target and avoids wasm MIME/tooling issues inside the raw server. Wasm may be added later as a selectable asset pack; attached protocol must not depend on a wasm-only API.

Bootstrap: `GET /api/web-ui/bootstrap` on the same origin returns `{ "mode": "attached" }`. Missing/404 bootstrap ⇒ standalone mode. No compile-time-only attached flavor that would fork the public Web tarball.

### 4. Thin client = WebUiFacade + session snapshots, not PathUtils HTTP proxy

Runtime constructs the existing Koin graph (`FileState`, `DeviceState`, `NetworkState`, task executor, SQLDelight JDBC). A `WebUiFacade` translates intents into those services, the same way `McpAutomationFacade` sits in front of them.

Each logged-in browser has a `WebUiSession`:

- Shared domain: tasks, settings, bookmarks, network/device connections, MCP status.
- Per session: current route, current desk/path, selection, open dialogs.

Wire format: versioned protobuf envelopes on an authenticated WebSocket (`/api/web-ui/session`), matching existing FolderSpan HTTP protobuf rules (non-null top-level messages). File bytes are **not** in snapshots; they use `GET/PUT /api/web-ui/files` with session auth and HTTP range.

Alternative considered: only proxy JS `PathUtils`/`FileUtils` to the host and keep SQLDelight in the browser. Rejected because the accepted product model is a thin client; split-brain settings/tasks would still make Web "feature-poor".

Alternative considered: auto-connect the browser as a FolderSpan device over WebRTC and keep Local as memory. Rejected because Local would stay empty and Host signaling is not the LAN-browser UX.

Alternative considered: MCP Streamable HTTP as the UI backend. Rejected because of the 4 MiB read cap, JSON-RPC request/response (no UI snapshot push), and token/Origin model unfit for a multi-tab file manager.

### 5. Auth distinct from MCP; LAN Origin allow advertised UI origins

First start creates a Web UI credential (hashed at rest). Stdout prints URLs plus a one-time setup hint if no password has been set. Login issues an HttpOnly session cookie (and a matching WebSocket token for the JS runtime). Secrets never go to logs or Pro settings sync.

Origin policy **differs from MCP**: MCP accepts only loopback Origin. Web UI MUST accept Origin values that match advertised loopback and LAN UI URLs, otherwise phones/PCs on the LAN cannot call the API. Foreign origins and unadvertised Host headers are still rejected (DNS rebinding).

Loopback is not anonymous: login is still required so a copied LAN URL is not enough, and so local browsers do not skip the same session model.

### 6. Network drives and MCP ride the runtime, not the browser

Attached intents for FTP/SFTP/SMB go through `NetworkClientFactory` JVM actuals on the runtime. Standalone Web keeps today's not-supported error.

MCP `McpHttpService` starts from the runtime process using settings, without `McpServerLifecycleEffect` needing a composition. Attached MCP settings page sends intents to that service. Standalone JS still shows unsupported.

Device file-share / Easy Share still start via the extracted `startFolderSpanRuntime()` so the host can keep sharing with existing FolderSpan apps; that is reuse of current background services, not a new "browser is a device" path.

### 7. Drag-and-drop in attached mode is an upload intent

Standalone drop still fills `WebInMemoryFileStore`. Attached drop streams the browser File objects through the management upload API into the current Local directory on the host. The in-memory store is not the Local desk while attached.

## Risks / Trade-offs

- **[Compose JS bundle is large to embed and serve]** → Ship the productionExecutable directory as-is; cache-control for hashed assets; accept first-load cost; do not gzip-experiment in v1 beyond what the raw server already does.
- **[Thin client requires a large intent surface]** → Start from UI-visible commands (list, navigate, CRUD, task control, settings, network/device connect) via Facade; do not RPC every `FileState` method in v1. Missing intents fail closed with a stable error, not a local fallback that mutates host state incorrectly.
- **[LAN HTTP exposes passwords]** → Print HTTPS first, show a persistent plaintext warning on login, keep session cookies Secure when the page is HTTPS, and document that untrusted networks must use HTTPS.
- **[Self-signed HTTPS in browsers]** → Same as MCP: show fingerprint, allow HTTP on LAN for first bring-up, do not silently disable auth.
- **[Two browsers mutating the same path]** → Last writer on the host filesystem wins; task executor remains the single writer for copy/move/delete; snapshots refresh both sessions.
- **[Desktop and runtime data directory collision]** → Share the same app data path and instance lock; never migrate to a second database in v1.
- **[Snapshot chatter]** → Push patches keyed by state area; directory listings on demand per session path, not a full disk walk.

## Migration Plan

1. Extract `startFolderSpanRuntime()` and the instance lock; Desktop behavior stays windowed but uses the lock.
2. Add `app/headlessRuntime` that starts without Compose and serves a placeholder `/` plus bootstrap JSON.
3. Add credential + session auth and Host/Origin checks; reject unauthenticated API calls.
4. Add WebUiFacade and WebSocket snapshots for Local listing/navigation; point attached Web at them.
5. Remote tasks, settings, network/device, MCP controls; switch attached Local off the in-memory tree.
6. Embed JS productionExecutable into the runtime distribution; print LAN URLs.
7. Rollback: stop using the headless binary and open Desktop GUI; no change to Device TLS or Link Share protocols. Extra Web UI tables/columns remain unused by old Desktop.

## Open Questions

- Whether a later release should also embed the Wasm distribution as a user-selectable UI pack. v1 ships JS only; the session protocol is transport-agnostic.
