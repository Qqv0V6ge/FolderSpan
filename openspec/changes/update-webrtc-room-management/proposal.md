# Change: Update WebRTC room management

## Why
Current WebRTC room configuration is stored as delimiter-separated strings in `Settings`, which makes room management fragile and hard to scale.
The app also exposes an outdated WebRTC settings/test page instead of a dedicated room management flow.

## What Changes
- Persist WebRTC rooms as individual SQLite records with full room configuration, including signaling and ICE/TURN fields.
- Add a dedicated WebRTC room management flow for listing, adding, editing, deleting, and connecting rooms.
- Redesign the drawer `WebRTC` widget as a room card list backed by persisted room records.
- Remove the legacy `WebRtcSettingsScreen` and the Settings entry that opened it.

## Impact
- Affected specs: `drawer-webrtc-server-connections`, `view-webrtc-settings`, `manage-webrtc-room-catalog`
- Affected code: SQLDelight schema, WebRTC room state/storage, drawer UI, navigation, settings entrypoints, WebRTC management screens
