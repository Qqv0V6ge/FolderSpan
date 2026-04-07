## 1. Implementation
- [x] 1.1 Add OpenSpec spec deltas for persisted WebRTC room management and update `md_descriptions_paths.md`.
- [x] 1.2 Add a SQLDelight `WebRtcRoom` table and shared room models/state for loading, CRUD, and validation.
- [x] 1.3 Add a dedicated WebRTC room management screen and room add/edit screen backed by the shared room state.
- [x] 1.4 Redesign `AppDrawerWebRtc` to display persisted room cards, room status, peer summaries, and a management entry.
- [x] 1.5 Remove the legacy `WebRtcSettingsScreen` and the Settings entry that opened it.

## 2. Validation
- [x] 2.1 Automated: shared JVM tests cover WebRTC room persistence and validation.
- [ ] 2.2 Manual: the drawer can connect, disconnect, and switch between persisted WebRTC rooms.
- [ ] 2.3 Manual: users can add, edit, and delete rooms from the new management flow, and the Settings page no longer shows the old WebRTC entry.
