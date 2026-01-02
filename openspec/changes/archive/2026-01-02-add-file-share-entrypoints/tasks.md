## 1. Implementation
- [x] 1.1 Add a shared open-file-share request signal in `MainState` and handle it in the Compose host to push `FileShareScreen` via `pushSafe` once the navigator is ready.
- [x] 1.2 JVM: add tray icon/menu with "快捷分享" and "退出", hide the window on close, and restore the window from the tray (can run in parallel after 1.1).
- [x] 1.3 Android: add `res/xml/shortcuts.xml` static shortcut ("快捷分享" with app icon) and register in `AndroidManifest.xml`; handle shortcut intent in `MainActivity` to request File Share open (can run in parallel after 1.1).
- [x] 1.4 iOS: add `UIApplicationShortcutItems` to `Info.plist` with a system icon and add an AppDelegate handler to forward the quick action to the shared request (can run in parallel after 1.1).
- [x] 1.5 Validation: run `./gradlew :composeApp:check` if available; manually verify each entrypoint opens File Share and no-ops when already open; verify JVM close-to-tray and Exit behavior.
