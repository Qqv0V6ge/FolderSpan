## Context
We need a cross-platform WebRTC data-channel test page in Settings that can manually connect via the WSS signaling server and transfer files. The signaling protocol is defined in `server/README.md` and uses `join/offer/answer/ice` messages with `SocketDevice` for identity.

## Goals / Non-Goals
- Goals:
  - Provide a Settings subpage for manual WebRTC data-channel testing.
  - Support sending and receiving files with progress + speed UI.
  - Discard received data immediately and avoid holding full file data in memory.
  - Use `webrtc-java:0.14.0` for JVM and `webrtc-kmp:0.125.11` for non-JVM targets.
- Non-Goals:
  - Audio/video tracks, media streaming, or production-grade UI/UX.
  - Automatic peer discovery or matchmaking beyond manual inputs.
  - Background service or persistent transfer queues.

## Decisions
- Create a shared WebRTC data-channel abstraction in `shared/commonMain` with platform-specific implementations in source sets.
  - JVM uses `webrtc-java:0.14.0`.
  - Android/iOS/JS/Wasm use `webrtc-kmp:0.125.11` (non-JVM).
- Follow `server/README.md` signaling JSON fields and message types:
  - `join`, `joined`, `peer-joined`, `peer-left`, `offer`, `answer`, `ice`.
  - `from`/`to` are `SocketDevice` objects; route by `to.id`.
- Implement a simple data-channel file protocol:
  - Send a JSON metadata frame (file name, size, mime, relative path if any, transfer id).
  - Send binary chunks in order; receiver updates progress/speed and discards chunk data immediately.
  - Rely on reliable/ordered data channel; no custom ACK/NAK in the first iteration.
- UI inputs are manual and persisted in settings:
  - WSS URL, roomId, local device id, remote peer id.
  - Provide connect/disconnect controls and per-file progress + speed indicators.

## Risks / Trade-offs
- WebRTC library support may vary by platform; we will scope to non-JVM targets via `webrtc-kmp` and keep JVM on `webrtc-java`.
- Manual signaling reduces usability but keeps scope minimal and debuggable.
- No transfer-level acknowledgements means reliance on data-channel reliability; retries can be added later if needed.

## Migration Plan
- Add new settings keys with defaults and UI for editing.
- Introduce new WebRTC client abstraction and platform implementations.
- Add the Settings entry and test screen.

## Open Questions
- None.
