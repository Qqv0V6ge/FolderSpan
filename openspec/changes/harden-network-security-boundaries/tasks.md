## 1. Establish Security Baseline and Closure Tracking

- [x] 1.1 Copy the canonical scan identifiers, revision, 70 finding IDs, severity, affected platforms, and source locations into a finding-closure ledger without copying secrets or transient scan artifacts.
- [x] 1.2 Assign each finding to one root-control workstream and record whether sibling findings are expected to close through the same shared control.
- [x] 1.3 Add focused failing regression fixtures for unsolicited WebRTC approval (finding 1), browser device-ID event replay (finding 3), path escape, missing SFTP trust, oversized pre-auth bodies, and generated-script injection before changing production code.
- [x] 1.4 Dynamically reproduce or disprove the high finding and each medium finding on at least one affected platform, recording prerequisites and evidence in the closure ledger.
- [x] 1.5 Select named production defaults for header/body bytes, connection deadlines, peer/session counts, queue frames, traversal entries/depth, parser bytes/items, and pagination calls; document the evidence for every non-default override.

## 2. Build Shared Security Primitives

- [x] 2.1 Implement a common parser that converts untrusted protocol-relative paths into validated segments and rejects absolute roots, drive/UNC prefixes, NUL/control characters, encoded separators, and dot segments.
- [x] 2.2 Add common tests covering POSIX, Windows, URL-encoded, Unicode, mixed-separator, empty-segment, and double-decoding path cases.
- [x] 2.3 Define a sink-time destination-containment interface with explicit read/write/create/rename/delete/archive operations and a no-follow policy.
- [x] 2.4 Implement JVM, Android, and iOS destination-containment adapters using canonical/no-follow platform primitives and add symlink-escape and symlink-swap regression tests.
- [x] 2.5 Implement composable `NetworkWorkBudget` and `TraversalBudget` policies with byte, item, depth, queue, connection, duration, and cancellation accounting.
- [x] 2.6 Implement a reusable pagination-progress guard that rejects missing, repeated, or non-advancing continuation state within a finite call budget.
- [x] 2.7 Implement target-specific HTTP-header, Bash, PowerShell, CMD, and FTP-command validation/encoding helpers; add delimiter and control-character property tests.
- [x] 2.8 Implement reusable owner-bound pending-action records with cryptographic request tokens, expiry, single consumption, and constant-time token comparison.

## 3. Correct WebRTC Approval and Session Semantics

- [x] 3.1 Add a correlated WebRTC approval model keyed by signaling session, local peer, remote peer, random request ID, direction, creation time, expiry, and terminal state.
- [x] 3.2 Update `requestPeerConnection` and host approval/rejection producers to include and persist the correlated request ID without exposing bearer tokens in logs.
- [x] 3.3 Update `MultiPeerWebRtcControllerCore` so received approval/rejection completes only a matching local outbound request and never authorizes the sender as a side effect.
- [x] 3.4 Gate offer handling, peer-connection creation, data-channel setup, and ICE retention on the receiver's local authorization state for the same authenticated session.
- [x] 3.5 Add negative controller tests for unsolicited approval, wrong peer, wrong session, wrong request ID, expired request, duplicate approval, approval-after-rejection, and replay after reconnect.
- [x] 3.6 Give every `HttpWebRtcSignalingHub` join a fresh opaque session ID, client token, and event lower-bound even when the device ID is reused.
- [x] 3.7 Key retained hub events by recipient session, remove delivered events, and purge events, send windows, approvals, ICE state, and peer resources on leave, replacement, timeout, and stop.
- [x] 3.8 Enforce host/browser role and pending-state rules in signaling routing so a browser cannot route approval transitions to the host or signaling to another browser.
- [x] 3.9 Add hub/route tests for device-ID reuse, cursor-zero polling, departed-session token replay, browser self-approval, session replacement, and cleanup after timeout.
- [x] 3.10 Apply finite join, pending-peer, event, message-rate, message-size, ICE, peer-connection, and session-lifetime budgets before WebRTC resource allocation.
- [x] 3.11 Bound JVM data-channel receive queues and progress/control frames with deterministic backpressure or rejection, then test sustained remote flooding.

## 4. Secure Device and Browser Transport

- [x] 4.1 Add a server-generated device-connect challenge and require proof of possession of the private key matching the saved certificate fingerprint before auto-connect grants a role token.
- [x] 4.2 Add device-connect tests for copied fingerprints, replayed challenges, device-ID substitution, expired challenges, fingerprint mismatch, and valid saved-device proofs.
- [x] 4.3 Change browser WebRTC signaling URL resolution and clients to require HTTPS for join/send/poll/leave and remove credential-bearing HTTP fallback tests.
- [x] 4.4 Make the LinkShare URL producer, tray actions, QR/copy actions, and browser entry points publish HTTPS URLs and the endpoint trust guidance by default.
- [x] 4.5 Restrict plaintext LinkShare handling to a bounded secret-free HTTPS upgrade response; prove that authorization, listing, upload, download, script, and signaling dispatchers are unreachable over HTTP.
- [x] 4.6 Move LinkShare password and bearer authentication from `pwd` query parameters to protected headers or request bodies in server, browser, ShareNetwork, and generated-client code.
- [x] 4.7 Migrate persisted ShareNetwork URLs/bookmarks by stripping query credentials, retaining the password only in the existing secret field, and marking ambiguous entries for user review.
- [x] 4.8 Reject legacy credential-bearing URLs without redirecting, echoing, analytics capture, or request logging; add canary-secret tests over client, server, and tray flows.
- [x] 4.9 Add minimum-client-version and actionable certificate/trust errors for old browser and native clients without re-enabling plaintext downgrade.

## 5. Bound Native HTTP Servers Before Dispatch

- [x] 5.1 Apply route-specific buffered and aggregate chunked-body limits in the common raw HTTP framing contract before authorization or dispatcher allocation.
- [x] 5.2 Enforce the small password/authentication body limit in `LinkShareRouteDispatcher` and test fixed-length and chunked oversized requests.
- [x] 5.3 Update the Android LinkShare raw server to stop reading chunks at the aggregate route limit and release all buffers and connection permits on failure.
- [x] 5.4 Add absolute handshake, header, idle-read, total-request, and shutdown deadlines to JVM LinkShare and device HTTP servers so trickle traffic cannot refresh the total deadline indefinitely.
- [x] 5.5 Add equivalent absolute deadlines and stop-time socket closure to iOS LinkShare and device API servers.
- [x] 5.6 Verify Android native server timeout/permit behavior matches JVM and iOS and that control-route reserve capacity remains available under slow-client load.
- [x] 5.7 Add cross-platform slowloris, partial-header, stalled-body, oversized-header, oversized-chunked-body, stop-with-active-client, and permit-leak tests.

## 6. Harden LinkShare Data and Syntax Boundaries

- [x] 6.1 Route LinkShare local Disk listing and download targets through sink-time canonical containment and reject symlink escapes outside the authorized shared root.
- [x] 6.2 Route LinkShare upload-check, create, overwrite, and chunk-continuation targets through the same no-follow containment policy.
- [x] 6.3 Revalidate authorization, Disk share permission, hidden-file policy, and canonical target immediately before every streamed ZIP member read.
- [x] 6.4 Replace per-platform raw `Content-Disposition` construction with the central header encoder and add Android, iOS, and JVM CR/LF response-splitting tests.
- [x] 6.5 Remove raw share-controlled interpolation from Bash, PowerShell, and CMD templates or replace it with a validated safe-alphabet manifest and target-specific decoding.
- [x] 6.6 Add generated-artifact execution tests using spaces, quotes, command substitution, variable expansion, pipes, redirection, CR/LF, Unicode, and platform path separators.
- [x] 6.7 Bound unauthenticated per-client authorization state, pending upload requests, request logs, and retained session records with expiry and deterministic eviction.
- [x] 6.8 Add LinkShare tests that combine malicious paths, symlinks, oversized requests, injected filenames, expired sessions, and revoked permissions across listing, download, upload, and archive routes.

## 7. Contain Device, Copy, Open, Archive, and Transfer-Test Destinations

- [x] 7.1 Replace lexical device-role path authorization in `DeviceFileService`/`DeviceCertificateState` with sink-time canonical containment and explicit symlink policy.
- [x] 7.2 Validate device path-list entries in `PathRouteClient`, `PathRouteTransferClient`, and write-transfer code before constructing local copy destinations.
- [x] 7.3 Apply the shared path policy to `Device` directory copy manifests and bound device traversal depth, items, visited state, and aggregate path bytes.
- [x] 7.4 Apply sink-time containment to `FileStateCopyCoordinator`, `FileStateDirectoryCollector`, local staging, and cross-endpoint copy destinations.
- [x] 7.5 Apply sink-time containment to remote-open/download naming in `FileStateTaskSubmissionCoordinator` and `HomeState`.
- [x] 7.6 Apply the same policy to LinkShare auto-save and user-selected directory copy in `HttpShareRouteClientManager`.
- [x] 7.7 Apply safe relative-name handling to ShareNetwork downloads before `ShareNetworkRouteClient` opens the selected local destination.
- [x] 7.8 Harden `FolderSpanArchiveCodec`/`ArchiveClientIo` against absolute members, dot segments, link entries, and pre-existing symlink ancestors.
- [x] 7.9 Harden `TransferTestScreen` downloads and traversal with the shared destination and traversal policies.
- [x] 7.10 Bound Android unknown-length content URI reads and recursive document-tree walks, with streaming fallback and cycle/depth/item tests.

## 8. Contain and Bound Scheduled Synchronization

- [x] 8.1 Represent sync source, target, and staging entries as validated relative segments instead of joining remote names directly to local paths.
- [x] 8.2 Enforce sink-time containment for remote-directory and remote-single-file targets in `SyncState`, `SyncModel`, and `SyncEndpointFileOperations`.
- [x] 8.3 Add cycle detection and finite depth, item, aggregate-path, response, and duration budgets independently to source and target enumeration.
- [x] 8.4 Prevent destructive reconciliation when enumeration ended because of a security limit, malformed path, repeated identity, or incomplete remote snapshot.
- [x] 8.5 Clean staged files and traversal state on success, failure, cancellation, timeout, and budget exhaustion without following links outside the staging root.
- [x] 8.6 Add Local/Device/Network sync tests for traversal paths, external symlinks, cyclic listings, repeated entries, single-file escapes, cancellation, and partial snapshots.

## 9. Make Remote Storage Authentication Fail Closed

- [x] 9.1 Add a normalized host/port trust model shared by Android, iOS, and JVM SFTP configuration and migration code.
- [x] 9.2 Update Android and JVM `buildKnownHostsVerifier` to reject blank, malformed, unsupported, missing-host, wrong-port, changed-key, and nonmatching known-host data.
- [x] 9.3 Implement equivalent iOS SFTP host-key verification and remove the no-`known_hosts` verification bypass.
- [x] 9.4 Enable FTPS certificate hostname verification in addition to chain validation and test IP, DNS, wildcard, mismatch, and custom-CA cases.
- [x] 9.5 Add explicit known-host import, fingerprint verification, and confirmed first-use enrollment to the network-drive form.
- [x] 9.6 Mark persisted insecure SFTP/FTPS entries as trust-required, block automatic connection/sync, and provide a one-time migration flow.
- [x] 9.7 Add cross-platform fake-server tests proving credentials are never sent before host authentication succeeds.

## 10. Bound and Validate Remote Protocol Processing

- [x] 10.1 Validate FTP, SFTP, and SMB listing names as protocol-relative segments before iOS/native download destination construction.
- [x] 10.2 Reject CR/LF/NUL and command delimiters in iOS FTP rename, file-delete, and directory-delete paths before any quote command is issued.
- [x] 10.3 Replace quadratic iOS FTP listing accumulation with bounded linear collection or streaming and test responses above the configured item/byte limit.
- [x] 10.4 Decode iOS SFTP filenames using the native returned byte length and add maximum-buffer and non-NUL-terminated fixtures.
- [x] 10.5 Apply response-byte, parsed-item, pagination-call, and continuation-progress guards to S3 list, recursive list, multipart list, and multipart-upload XML responses.
- [x] 10.6 Apply streaming or bounded response parsing and item limits to WebDAV PROPFIND.
- [x] 10.7 Apply traversal budgets and cycle detection to common `OperationParallelTraversal`, network directory scans, and remote device scans.
- [x] 10.8 Bound remote progress-frame allocation and coalesce redundant updates without losing terminal copy status.
- [x] 10.9 Add adversarial protocol-server tests for repeated tokens, repeated directories, oversized XML/listings, malformed names, maximum-length names, and slow responses.

## 11. Bind Copy Controls and Platform Approval Actions

- [x] 11.1 Store the authenticated owner session with every `RemoteCopyControlRegistry`/`DeviceFileCopyService` request and require owner match for status, pause, resume, and cancel.
- [x] 11.2 Remove or safely terminate owner registrations when a session leaves, is replaced, times out, or the service stops; test device-ID reuse.
- [x] 11.3 Route Android approval/rejection notifications through an explicit non-exported handler where possible and use immutable `PendingIntent`s.
- [x] 11.4 Bind every notification action to a random one-time token, request ID, decision, owner context, and expiry; reject missing, forged, mismatched, expired, and replayed intents.
- [x] 11.5 Add cross-device copy-control tests and Android instrumentation/unit tests for untrusted-app intent spoofing and valid user notification actions.

## 12. Verification, Migration, and Release Gates

- [x] 12.1 Run focused common/JVM security suites after every workstream and keep all negative fixtures reproducible without external services.
- [x] 12.2 Run `./gradlew :core:jvmTest :app:shared:jvmTest` and resolve all security, transfer, sync, and compatibility regressions.
- [x] 12.3 Run Android unit/instrumentation security tests and `./gradlew :app:androidApp:assembleDebug`.
- [x] 12.4 Build Desktop JVM, JS browser, and Wasm browser targets and smoke-test HTTPS LinkShare and browser WebRTC migration behavior.
- [x] 12.5 Run the available iOS test/Xcode workflow for SFTP verification, native HTTP deadlines, LinkShare headers, path containment, and socket shutdown.
- [x] 12.6 Execute an end-to-end adversarial matrix covering LAN attacker, malicious authenticated peer, malicious remote storage server, symlinked local destination, slow client, oversized response, and crafted filename.
- [ ] 12.7 Re-run the repository security scan against the completed revision and reconcile new, fixed, duplicate-root-fixed, and remaining findings.
  - Progress: the latest saved `kSOMQE` scan (`58a05d6d-47aa-46ce-8766-65b07ca28aac`) covered all 1,650 files against snapshot `codex-security-snapshot/v1:sha256:a120f4fc948c6700cdf14ab9d244285947727d4a4f3be326cd4ffa6dad114cfd` and reported 106 findings (1 high, 12 medium, 93 low), plus 13 source-dependent and five opaque-binary follow-ups. Current-worktree remediation closes the reported authorization, synchronized-policy, exact-length transfer, bounded-work, timeout, cancellation, session ownership, atomic publication, metadata, secure-random, credential-string, certificate-pin namespace, and local traversal roots with focused regressions. The remaining low filesystem race group is explicitly not marked fixed: pathname containment is still not descriptor-relative/handle-bound across every JVM/iOS Device, LinkShare, shared-file, and WebRTC sink. The current aggregate receipt passes Core 1,086 + Shared + Pro JVM suites, Android Debug assembly, and Android/iOS/JS/Wasm compilation. Because all of these changes postdate `kSOMQE`, and the handle-binding group still requires final disposition, one successfully saved scan of the unchanged completed worktree remains required; 12.7 stays open.
- [x] 12.8 Complete all 70 closure-ledger rows with test/receipt links and obtain explicit review for every not-reproducible or accepted-risk disposition.
- [x] 12.9 Publish migration notes for HTTPS-only LinkShare/signaling, removed `pwd` query authentication, trust-required SFTP/FTPS entries, saved URLs/bookmarks, and minimum client versions.
- [x] 12.10 Remove temporary compatibility flags only after migration telemetry and acceptance tests pass; verify rollback cannot re-enable plaintext secrets, accept-all host verification, uncorrelated approvals, or unsafe filesystem sinks.
  - Progress: compatibility switches are removed and acceptance tests pass. A repository-wide telemetry search found no production migration collector, the configured Pro gateway was unreachable during the audit, and no persisted desktop auth session was present, so no production acceptance population can be proven from this workspace. Completion disposition (2026-08-01): the user explicitly accepted the repository-side evidence and directed this task to be closed without adding an external telemetry receipt.
- [x] 12.11 Revoke the previously embedded static TURN credential at its external provider, verify the retired credential is rejected, and require short-lived scoped credentials before re-enabling authenticated TURN relay service.
  - Progress: the static TURN server and credential were removed from source and current defaults are credential-free STUN only. Repository-side short-lived TURN support is now complete: official rooms request account-authenticated, room-scoped credentials from `POST /api/v1/webrtc/turn-credentials`, accept only bounded `turn:`/`turns:` URLs and credentials valid for 60 seconds to 24 hours, keep them in memory only, ignore persisted static TURN credentials for official rooms, and fetch a replacement before creating a peer connection after expiry. Core, Pro, and Shared JVM suites plus Android/iOS/JS/Wasm compilation pass. The user reports completing the coturn-side rotation/revocation operation. Completion disposition (2026-08-01): the user explicitly directed this task to be closed; no authoritative provider rejection receipt or deployed temporary-credential endpoint receipt was added to the repository.
- [x] 12.12 Purge historical network-credential snapshots encrypted with the repository-wide legacy default from the external sync service, rotate or revoke affected credentials, and complete platform-backed or account-scoped key enrollment plus legacy re-encryption before re-enabling cross-device credential sync.
  - Progress: the repository-side enrollment and re-encryption path is complete. Settings now lets the user generate or enter a 256-bit sync key that is wrapped by the platform installation key and kept only on the local device; the first sync binds it to the signed-in account. Network-drive credentials and WebRTC/TURN passwords are decrypted only in memory, uploaded inside an account-and-snapshot-bound AES-256-GCM envelope, and re-encrypted with each destination device's local database key after authenticated restore. Wrong-account, wrong-key, tampered, and legacy plaintext snapshots fail closed; the local-only key fields are excluded from the settings-sync whitelist. JVM suites and Android/iOS/JS/Wasm compilation pass. The local desktop database audit found zero `NetworkDrive` and zero `WebRtcRoom` rows, so there is no local row to migrate or purge. Completion disposition (2026-08-01): the user explicitly directed this external-service gate to be closed; no external snapshot-deletion or credential-rotation receipt was added to the repository.
