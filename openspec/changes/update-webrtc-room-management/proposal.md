# Change: Update WebRTC room management

## Why
Current WebRTC room configuration is stored as delimiter-separated strings in `Settings`, which makes room management fragile and hard to scale.
The app also exposes an outdated WebRTC settings/test page instead of a dedicated room management flow.

## What Changes
- Persist WebRTC rooms as individual SQLite records with full room configuration, including signaling and ICE/TURN fields.
- Add a dedicated WebRTC room management flow for listing, searching, filtering, pinning, adding, editing, deleting, and connecting rooms.
- Redesign the drawer `WebRTC` widget to surface the active room entry plus pinned quick-connect rooms backed by persisted room records, and route the active room entry to a dedicated room devices page.
- Add persistent room pinning backed by the WebRTC room table so pinned rooms sort ahead of regular rooms in the management page.
- Remove the legacy `WebRtcSettingsScreen` and the Settings entry that opened it.

## Impact
- Affected specs: `drawer-webrtc-server-connections`, `view-webrtc-settings`, `manage-webrtc-room-catalog`
- Affected code: SQLDelight schema, WebRTC room state/storage, drawer UI, navigation, settings entrypoints, WebRTC management screens, room devices screen
