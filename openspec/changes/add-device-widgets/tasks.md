## 1. Implementation
- [x] 1.1 Add a platform-neutral widget device snapshot model and JSON encoding/decoding
- [x] 1.2 Persist snapshot and request widget refresh when device state changes
- [x] 1.3 Add a shared widget-action handler that maps commands to tray-equivalent flows
- [x] 1.4 Android: implement a Glance device widget UI (grid + scan + connected/unconnected) and intent handling
- [x] 1.5 iOS: add a WidgetKit extension (grid + scan + connected/unconnected) and open-URL handling
- [ ] 1.6 Manual validation on Android (add widget → scan → connect/disconnect → verify widget updates)
- [ ] 1.7 Manual validation on iOS (add widget → tap actions → verify app executes flow → verify widget updates)

## 2. Tooling / Checks
- [x] 2.1 Run `openspec validate add-device-widgets --strict`
