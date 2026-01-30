# Change: Add WebRTC data-channel test in Settings

## Why
We need a lightweight, manual test surface to validate WebRTC data-channel file transfer across platforms using the existing WSS signaling server.

## What Changes
- Add a new Settings entry that opens a WebRTC test subpage.
- Implement a WebRTC data-channel client that uses WSS signaling (per `server/README.md`) and supports send/receive file transfer with progress + speed UI.
- Use `webrtc-java:0.14.0` on JVM and `webrtc-kmp:0.125.11` on non-JVM platforms.
- Discard incoming file data immediately after updating progress (no persistence).

## Impact
- Affected specs: `view-webrtc-test-settings`, `webrtc-data-channel-file-transfer` (new)
- Affected code: settings UI (`composeApp/.../settings`), shared settings/state, platform WebRTC clients, Gradle dependencies
