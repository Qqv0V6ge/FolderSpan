# Change: Replace share SSE with HTTP short polling

## Why
Share approval currently relies on SSE. We need to remove SSE and keep the device-share approval flow working via HTTP short polling.

## What Changes
- Replace the `/share/{device}` SSE handshake with an HTTP short polling endpoint under `/api/share`.
- Update the share request client to poll at a short interval until a terminal status is returned.
- Remove SSE plugin wiring and dependencies from share services and clients.
- Document the polling approach in the service/http AGENTS guidance.

## Impact
- Affected specs: device-share-requests (new)
- Affected code:
  - `shared/src/serverRouteMain/kotlin/app/filemanager/routes/ShareRoutes.kt`
  - `shared/src/serverRouteMain/kotlin/app/filemanager/routes/ShareSseRoutes.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/ui/state/main/DeviceState.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/service/data/HttpRequests.kt`
  - `shared/src/*/kotlin/app/filemanager/service/http/server/FileShareService.*.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/service/http/client/HttpShareRouteClientManager.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/service/http/AGENTS.md`
  - `shared/build.gradle.kts`, `server/build.gradle.kts`
