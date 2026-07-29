## Why

The repository security review for revision `062071c6616afd404b8508d030c371de8a5b65bb` identified one high-, 31 medium-, and 38 low-severity findings across WebRTC approval, link sharing, remote storage, file-copy/sync destinations, and native HTTP servers. The findings cluster around a small set of reusable trust-boundary failures, so the project needs one coordinated hardening change instead of independent point fixes that can drift across platforms.

## What Changes

- Bind WebRTC approval and operation-control state transitions to the authenticated peer, an extant pending request, a one-time request identifier, and an expiry; isolate retained signaling state by session and release all peer resources on leave or timeout.
- Add shared destination-containment and traversal-budget contracts for device, link-share, FTP/SFTP/SMB/S3/WebDAV, copy, sync, archive, and transfer-test workflows.
- Make SFTP host-key verification and FTPS hostname verification fail closed on Android, iOS, and JVM, with explicit trust enrollment instead of accept-all fallback.
- **BREAKING** Require authenticated TLS for browser WebRTC signaling and all credential-, session-, or file-bearing LinkShare routes; remove plaintext downgrade paths for those routes.
- **BREAKING** Remove LinkShare passwords from URL query strings and carry credentials in protected headers or request bodies. Legacy `pwd` URLs are rejected without echoing or logging the secret.
- Reject or safely encode untrusted data before it reaches generated Bash, PowerShell, CMD, FTP command, or HTTP response-header syntax.
- Apply pre-authentication request limits, connection deadlines, bounded queues, traversal budgets, pagination-progress checks, parser response limits, and lifecycle cleanup across network-facing services.
- Bind copy pause/resume/cancel controls and Android notification approval actions to the owning authenticated principal and an unforgeable pending-action token.
- Add cross-platform negative, adversarial, and resource-bound regression tests, plus a finding-to-test closure ledger for all 70 report entries.

## Capabilities

### New Capabilities

- `network-security-boundaries`: Define shared fail-closed contracts for untrusted path resolution, bounded network work, control-text encoding, principal ownership, and security regression evidence.

### Modified Capabilities

- `connect-browser-device-webrtc`: Require correlated host approval, secure signaling transport, session isolation, and bounded pre-approval WebRTC state.
- `webrtc-signaling-server`: Make approval-aware routing, session-scoped event retention, join/resource quotas, and secure HTTP signaling mandatory.
- `http-socket-tls-transport`: Remove credential-bearing plaintext LinkShare behavior, prove device identity before auto-connect, and enforce native server deadlines and body limits.
- `browse-share-network`: Move authentication out of query strings and enforce canonical share-root containment, safe response headers, and safe generated download artifacts.
- `access-network-drives`: Require fail-closed remote-host authentication, protocol-command validation, bounded parsing/pagination, and safe local destinations.
- `manage-network-drives`: Require users to enroll or explicitly confirm remote-host trust material before SFTP/FTPS connections can be saved or tested.
- `manage-file-operation-tasks`: Enforce destination containment, symlink policy, traversal budgets, and bounded progress processing for copy/archive operations.
- `manage-sync-tasks`: Enforce source/target containment, cycle detection, traversal limits, and bounded staging for scheduled synchronization.
- `webrtc-device-file-rpc`: Bind copy-control operations to the authenticated owner and reject cross-peer request identifiers.
- `device-share-requests`: Require unforgeable, request-bound approval actions for platform notification entry points.

## Impact

- Affects shared `core` code and Android, iOS, JVM, JS, and Wasm implementations of WebRTC, HTTP/HTTPS, LinkShare, remote storage, file transfer, sync, archive, and platform notifications.
- Changes the LinkShare and browser-signaling wire contract: clients must use HTTPS and protected credential transport, and old `pwd` query URLs stop working.
- Introduces shared security policy primitives and platform-specific no-follow/canonical-path adapters; no new third-party dependency is required unless an existing platform API cannot provide the necessary primitive.
- Requires migration guidance for stored ShareNetwork URLs, SFTP/FTPS trust configuration, bookmarks, generated download scripts, and browser clients.
- Adds focused common, JVM, Android, and iOS tests, protocol-fake tests, and platform smoke verification before release.
