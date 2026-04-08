## 1. Implementation
- [x] 1.1 Add OpenSpec spec deltas for persisted WebRTC room management and update `md_descriptions_paths.md`.
- [x] 1.2 Add a SQLDelight `WebRtcRoom` table and shared room models/state for loading, CRUD, and validation.
- [x] 1.3 Add a dedicated WebRTC room management screen and room add/edit screen backed by the shared room state.
- [x] 1.4 Redesign `AppDrawerWebRtc` to display the active room, pinned quick-connect rooms, room status, peer summaries, and a management entry.
- [x] 1.5 Remove the legacy `WebRtcSettingsScreen` and the Settings entry that opened it.
- [x] 1.6 Add a dedicated WebRTC room devices screen for the active room and route the drawer active-room entry to it.
- [x] 1.7 Add search and filter controls to the WebRTC room management page.
- [x] 1.8 Add persistent WebRTC room pinning, including SQLDelight schema updates.
- [x] 1.9 Add room-management pin UI and pinned-first ordering.

## 2. Validation
- [x] 2.1 Automated: shared JVM tests cover WebRTC room persistence and validation.
- [ ] 2.2 Manual: the drawer can connect, disconnect, and switch between pinned persisted WebRTC rooms.
- [ ] 2.3 Manual: users can add, edit, and delete rooms from the new management flow, and the Settings page no longer shows the old WebRTC entry.
- [ ] 2.4 Manual: the drawer active-room entry opens the room devices page and the page reflects current room peers.
- [ ] 2.5 Manual: searching and filtering the room management page narrows rooms by name/signaling server, connection status, and pin status.
- [ ] 2.6 Manual: pinning and unpinning rooms updates ordering and survives app restart.
