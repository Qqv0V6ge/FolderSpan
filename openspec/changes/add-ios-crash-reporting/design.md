# Design: iOS crash reporting integration

## Decisions
- Use PLCrashReporter via Swift Package Manager in the iOS Xcode project.
- Persist crash details into the shared Settings store (NSUserDefaults suite "FileManager") under the existing `app.lastCrash` key so Kotlin can reuse `CrashState` without new parsing logic.
- Clear the iOS foreground-session marker when the user requests a restart to prevent re-triggering the crash screen.

## Data Flow
1. App launches → AppDelegate sets up PLCrashReporter.
2. If `hasPendingCrashReport == true` and no existing `app.lastCrash` record:
   - Load crash data, build a `CrashInfo` payload using report exception/signal metadata.
   - Format the full report text using `PLCrashReportTextFormatter` (iOS format).
   - Store JSON payload into `UserDefaults(suiteName: "FileManager")` with key `app.lastCrash`.
   - Purge pending crash report.
3. Kotlin startup reads `app.lastCrash` and shows the crash screen.
4. User taps "Restart" → `CrashState.requestRestart()` clears `app.lastCrash` and sets `app.lastSessionForeground=false`.

## CrashInfo Encoding
Use a Swift `Codable` struct that mirrors Kotlin `CrashInfo`:
- `name`: exception name or signal name, fallback "iOSNativeCrash"
- `message`: exception reason or signal description
- `stackTrace`: formatted PLCrashReporter text

## Non-goals
- Real-time crash display (iOS cannot surface UI after a fatal crash).
- Server upload; reports are stored locally only.
