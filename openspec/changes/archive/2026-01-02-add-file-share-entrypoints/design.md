## Context
- The app uses Compose Multiplatform and Voyager for navigation; `FileShareScreen` is a `Screen` pushed via `MainState.navigator`.
- OS entrypoints can fire before the Compose navigator is ready, so requests must be queued until navigation is available.
- Desktop behavior should keep the app running after the window is closed, with the tray as the only restore path.

## Goals / Non-Goals
- Goals:
  - Provide a "快捷分享" entrypoint for JVM tray, Android static App Shortcuts, and iOS Home Screen Quick Actions.
  - Open `FileShareScreen` on activation and no-op when already on it.
  - Keep the JVM app running on window close, with an Exit action in the tray.
- Non-Goals:
  - Dynamic shortcuts or quick actions.
  - Deep-linking to other screens.
  - Changing existing navigation patterns outside File Share.

## Decisions
- Shared open-request signal: add a lightweight signal in `MainState` (e.g., `MutableStateFlow<Long>` or similar) with a `requestOpenFileShare()` helper. Collect it in the Compose host (`App` or `HomeScreen`) after the navigator is available, then call `pushSafe(FileShareScreen)` and clear/advance the signal.
- JVM tray: use `Tray` with a required icon loaded from a new JVM resource (copied from the app icon). Provide menu items "快捷分享" (reveal window + request open) and "退出" (exit). Override window close to hide the window so only the tray can restore it.
- Android shortcut: define a static shortcut in `res/xml/shortcuts.xml` with label "快捷分享" and `@mipmap/ic_launcher` icon. Route a custom intent action (e.g., `app.filemanager.action.OPEN_FILE_SHARE`) to `MainActivity`, which triggers the shared open-request.
- iOS quick action: define `UIApplicationShortcutItems` in `Info.plist` with type `app.filemanager.openFileShare` and a system icon (e.g., `UIApplicationShortcutIconTypeShare`). Capture quick-action selection via an AppDelegate (SwiftUI `@UIApplicationDelegateAdaptor`) and call the shared open-request.

## Alternatives Considered
- Directly pushing screens from platform code: rejected because the navigator can be null and the behavior would be duplicated across platforms.
- Dynamic shortcuts/quick actions: rejected to keep scope minimal and static.

## Risks / Trade-offs
- Tray icon asset is required for JVM; we will reuse existing app icon assets to avoid new design work.
- Signal handling must avoid repeated navigations; clearing or incrementing the signal after handling avoids loops.

## Migration Plan
1. Add the shared open-request signal and Compose handler.
2. Implement JVM tray entrypoint and close-to-tray behavior.
3. Implement Android static shortcut and intent handling.
4. Implement iOS static quick action and AppDelegate handling.
5. Validate behavior on each platform.

## Open Questions
- None.
