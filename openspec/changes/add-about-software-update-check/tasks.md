## 1. Runtime version and comparison

- [ ] 1.1 Apply `libs.plugins.build-config` on `:core` and generate a `MAJOR.MINOR.PATCH` constant from Gradle `releaseVersion` (strip optional leading `v`, default `1.0.0`)
- [ ] 1.2 Expose that constant to `commonMain` so Settings and the update checker read the same string on every target
- [ ] 1.3 Add a pure `MAJOR.MINOR.PATCH` compare helper: parse three non-negative integers, newer iff the tuple is lexicographically greater; reject suffixes and other shapes
- [ ] 1.4 Unit tests: equal, greater, older, missing parts, suffix rejected, leading `v` only handled at BuildConfig generation not in the helper

## 2. Latest-update API client

- [ ] 2.1 Add `updatesPrefix = "/api/v1/updates"` and `RouteBuilder.updates(path)` next to `message()`; do not put `/updates` on `messagePrefix`
- [ ] 2.2 Add `MessageApiService.latestAppUpdate(platform)` as `GET routes.updates("/latest")` with `platform`, no `Authorization`
- [ ] 2.3 Decode into the existing `MessageEnvelopeDto<MessageItemDto>` (or equivalent); HTTP 404 and null/empty `data` are “no update”; other non-success statuses are failures
- [ ] 2.4 Map the item with the existing second-or-millisecond `published_at` heuristic; keep `content` and `link` verbatim
- [ ] 2.5 Unit tests in `MessageApiServiceTest`: encoded path `/api/v1/updates/latest`, query `platform`, no Authorization, 404 → empty, null data → empty, non-404 failure

## 3. App update runtime

- [ ] 3.1 Add domain types for a single latest update and a snapshot (idle/checking/up-to-date/newer/error) consumed by Settings and tests
- [ ] 3.2 Add `AppUpdateRuntime` that calls `latestAppUpdate(announcementPlatformToken())`, compares against the BuildConfig version, and never requires a session
- [ ] 3.3 `start(scope)` on Android/iOS/Desktop: check immediately with `notify = true`, then loop `delay(5.hours)` until cancelled; do nothing when `PlatformType` is `DeviceType.JS`
- [ ] 3.4 Manual `check(notify = false)` updates the snapshot only and MUST NOT post a device notification
- [ ] 3.5 Automatic checks post only when the latest version is newer; empty/older/unparseable latest posts nothing
- [ ] 3.6 Register the runtime in Koin and `start`/`cancel` it from `AppRuntimeEffects` next to `AnnouncementRuntime`; do not call it from `OnAppResumeEffect`
- [ ] 3.7 Unit tests: Web/JS start is a no-op, notify vs silent check, empty catalog, malformed version, 5-hour loop uses the delay (fake clock or injected delay)

## 4. Device notification and link activation

- [ ] 4.1 Add a stable `app_update` kind/request id and factory helper using `NotificationFactoryConfig(showInBell = true, showInBanner = false, sendSystemNotification = true)`
- [ ] 4.2 Automatic newer-version path posts through `RequestNotificationDispatcher` so Local `upsert` and `LocalNotifier` share `notificationIdFor("app_update")`
- [ ] 4.3 Store HTTP(S) `link` and version in metadata; skip URL open when the scheme is not `http`/`https`
- [ ] 4.4 `NotificationDeepLinkHandler`: `app_update` + default action calls `openUrl(link)` and does not open the notification center detail
- [ ] 4.5 `openNotificationDetail` (Local-tab row): same short-circuit so a bell tap opens the link and does not push `NotificationDetailScreen`
- [ ] 4.6 Unit tests: same id on two posts, HTTPS opens, empty/non-HTTP link is a no-op, detail screen is not pushed

## 5. Settings About software UI

- [ ] 5.1 Add `app_en.xml` / `app_zhHans.xml` strings for About software, current version, check for updates, up to date, newer version, retryable error, and open-link; run `./gradlew :core:validateAppStringCatalogs`
- [ ] 5.2 Add `AboutSoftwareScreen` showing the BuildConfig version; show Check for updates only when `PlatformType` is not `DeviceType.JS`
- [ ] 5.3 Wire in-page states from `AppUpdateRuntime` (checking / up to date / newer with text + HTTP(S) open / retryable error); manual check uses `notify = false`
- [ ] 5.4 Add an About software row on `SettingsScreen` that pushes the new screen
- [ ] 5.5 UI tests: version visible, Web hides check, native check shows up-to-date vs newer vs error without posting a notification

## 6. Docs and verification

- [ ] 6.1 Update `docs/notifications.md` with the public latest-update client (`GET /api/v1/updates/latest`), start-plus-5-hour cadence, Web skip, stable `app_update` notification, and tap-opens-link behavior
- [ ] 6.2 Update `md_descriptions_paths.md` for changed docs and this OpenSpec change
- [ ] 6.3 `./gradlew :core:jvmTest :proMain:jvmTest :app:shared:jvmTest` (or the module tasks covering the new code)
- [ ] 6.4 `openspec validate add-about-software-update-check --strict`
