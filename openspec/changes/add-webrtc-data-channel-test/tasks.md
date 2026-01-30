## 1. Implementation
- [ ] 1.1 Add Settings keys/state for WebRTC test inputs (WSS URL, roomId, local device id, remote peer id) and persist defaults.
- [ ] 1.2 Add WebRTC data-channel client abstraction in `shared` with platform-specific implementations (JVM via `webrtc-java:0.14.0`, non-JVM via `webrtc-kmp:0.125.11`).
- [ ] 1.3 Implement signaling client that follows `server/README.md` message formats and routes `offer/answer/ice` by `SocketDevice.id`.
- [ ] 1.4 Implement data-channel file transfer protocol with chunked send, progress tracking, and real-time speed calculation (no full-file buffering or persistence).
- [ ] 1.5 Add Settings entry and WebRTC test screen with manual inputs, connect/disconnect actions, file picker, and send/receive progress + speed UI.
- [ ] 1.6 Add minimal tests for message serialization/progress tracking (commonTest) and validate with relevant Gradle test tasks.
