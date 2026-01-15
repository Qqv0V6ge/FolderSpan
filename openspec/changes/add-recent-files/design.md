## Context
The app currently provides Favorites and Bookmarks, but there is no persistent record of the last opened file or folder. The request is to add a Recent entry above Favorites in the drawer and persist the latest clicked item from FileScreen, including non-local protocols.

## Goals / Non-Goals
- Goals:
  - Record every FileScreen click (file or folder) into a local recent table.
  - De-duplicate by path + protocol + protocolId and update lastAccessed.
  - Keep only the single most-recent entry.
  - Provide a Recent screen that can open the stored entry.
- Non-Goals:
  - Full history browsing beyond the latest entry.
  - Syncing recent entries across devices.

## Decisions
- Data model:
  - Add a `FileRecent` SQLDelight table with fields needed for display/opening: name, path, isDirectory, mineType, size, createdDate, updatedDate, protocol, protocolId, and lastAccessed.
  - Add a unique index on (path, protocol, protocolId) to support de-duplication.
- Retention policy:
  - On each record, upsert by (path, protocol, protocolId), set lastAccessed to now, then delete all but the newest entry (order by lastAccessed DESC).
- Recording:
  - Invoke a recent-recording function from FileScreen when a FileCard is clicked, before navigation/opening.
- UI:
  - Add a Recent drawer item above Favorites that opens a new RecentScreen.
  - RecentScreen loads the latest entry (if any) and allows opening it; for folders it updates path, for files it opens the file.
  - When the recent entry protocol differs from the current desk, resolve the target desk via protocol/protocolId (Local, Device, Share) before opening.

## Risks / Trade-offs
- If a remote device/share is unavailable, the recent entry cannot be opened; the UI should show an error or no-op.
- Storing only one entry limits usefulness but keeps changes minimal and aligned to the request.

## Migration Plan
- Add SQLDelight schema and rely on normal migration generation.
- No data backfill needed; the table starts empty.

## Open Questions
- None.
