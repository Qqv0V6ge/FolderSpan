## 1. Proposal and specification
- [x] Draft proposal, design, and spec deltas for the signaling server

## 2. Configuration and bootstrapping
- [ ] Define signaling `server/config.json` schema and load it on server startup
- [ ] Enforce TLS/WSS startup requirements using config values

## 3. Core signaling server
- [ ] Implement WebSocket `/ws` endpoint in `server/` with JSON message parsing
- [ ] Implement in-memory room manager and peer membership tracking
- [ ] Implement join/leave handling and peer sync messages

## 4. Routing and safety
- [ ] Implement offer/answer/ice routing by `to.id`
- [ ] Enforce roomId validation (base64url 256-bit)
- [ ] Enforce message size limits and per-connection rate limits

## 5. Heartbeat and cleanup
- [ ] Implement ping/pong heartbeat and stale connection eviction
- [ ] Implement room idle timeout cleanup

## 6. Tests and validation
- [ ] Add unit tests for room manager (join/leave, duplicate id, routing errors)
- [ ] Add integration test for WebSocket join/peer sync
- [ ] Document how to run signaling server locally
