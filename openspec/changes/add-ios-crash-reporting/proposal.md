# Change: Add iOS crash reporting

## Why
iOS crashes currently relaunch without actionable crash details, and the foreground fallback can re-trigger the crash screen even after the user restarts. A native crash reporter is needed to capture real crash data and avoid repeated prompts.

## What Changes
- Integrate a native iOS crash reporter (PLCrashReporter via SwiftPM) and persist formatted crash details for the crash screen.
- Clear iOS crash-session markers when the user selects restart so the crash screen does not reappear unnecessarily.
- Update crash handling to prefer native crash reports on iOS when available.

## Impact
- Affected specs: view-crash-screen
- Affected code: iosApp (AppDelegate/Swift), composeApp iOS crash handler, shared crash state + settings keys
