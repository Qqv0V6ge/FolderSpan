## Why

Users have no in-app place to see the current version or learn that a newer build exists. The message-center already publishes platform-scoped app updates at `GET /updates/latest`, but the client never calls it. Without a check, people stay on stale native installs until they notice a store listing or a download page.

## What Changes

- Add a Settings entry **About software** that shows the running app version.
- On Android, iOS, and Desktop, that page also offers **Check for updates**, which calls the public latest-update API and shows the result in place (up to date, newer version with changelog and link, or retryable failure).
- On those same native targets, request latest on process start and again every 5 hours while the process is alive. Do not request on resume from background.
- When the latest published version is newer than the running version, upsert one device-local notification (bell Local tab) and replace the matching system notification by a stable id. Tapping the bell row or the system notification opens the update `link` outside the app.
- Web JS/Wasm does not poll, does not show Check for updates, and does not post update notifications.
- No forced update, no blocking dialog, no in-app installer. Announcement catalog and `/messages` stay unchanged.

## Capabilities

### New Capabilities

- `about-software-app-updates`: Settings About software page, runtime version display, native latest-update checks (manual and start-plus-5-hour), version comparison, and a single upserted device notification that opens the update link.

### Modified Capabilities

None. This change reuses `local-system-notifications` and the notification dispatcher as-is. It does not change announcement-tab requirements, which continue to exclude `/updates`.

## Impact

- Settings: new About software screen and navigation entry.
- Runtime version: expose `releaseVersion` (and iOS marketing version) to common code so comparison is possible on every native target.
- Pro networking: public `GET /api/v1/updates/latest?platform=…` beside the existing message list client, using a dedicated updates prefix (not `messagePrefix`).
- App runtime: start-once checker with a 5-hour loop on Android, iOS, and Desktop only; not wired to `OnAppResumeEffect`.
- Device notifications: `RequestNotificationFactory` + `RequestNotificationDispatcher` + deep-link handler to `openUrl(link)`.
- Docs: `docs/notifications.md` and `md_descriptions_paths.md`.
- Tests: version compare, platform mapping, Web skip, upsert/id stability, link open, 404/empty vs failure.
