# Change: Add OS entrypoints to open File Share

## Why
Users need one-tap access to the File Share screen from OS-level entrypoints across desktop tray, Android launcher shortcuts, and iOS Home Screen Quick Actions.

## What Changes
- Add a JVM tray menu with a "快捷分享" item that reveals the window and opens the File Share screen; keep the app running when the window is closed and provide an Exit tray action.
- Add an Android static App Shortcut named "快捷分享" using the app icon that opens the File Share screen.
- Add an iOS Home Screen Quick Action titled "快捷分享" using a system-provided icon that opens the File Share screen.
- Add a shared open-request path so external entrypoints can trigger File Share navigation without duplicating logic.

## Impact
- Affected specs: jvm-tray-entrypoint, android-app-shortcut, ios-quick-action
- Affected code: `composeApp/src/jvmMain/kotlin/app/filemanager/main.kt`, `composeApp/src/androidMain/kotlin/app/filemanager/MainActivity.kt`, `composeApp/src/androidMain/AndroidManifest.xml`, `composeApp/src/androidMain/res/xml/shortcuts.xml`, `iosApp/iosApp/Info.plist`, `iosApp/iosApp/iOSApp.swift`, shared navigation state in `shared/src/commonMain/kotlin/app/filemanager/ui/state/main/MainState.kt` and Compose host in `composeApp/src/commonMain/kotlin/app/filemanager/App.kt` or `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/main/HomeScreen.kt`.
