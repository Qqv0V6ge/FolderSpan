# Change: Add recent files in drawer

## Why
Users want fast access to the most recently opened file or folder from FileScreen. Recent entries must persist locally and include non-local items.

## What Changes
- Add a local database table to store recent file/folder entries, de-duplicated by path + protocol + protocolId and capped to 1 entry.
- Record FileScreen clicks (files and folders) into the recent table for local and non-local protocols.
- Add a Recent screen (similar to FavoriteScreen) and a drawer entry above Favorites to open it.

## Impact
- Affected specs: track-recent-files
- Affected code: `composeApp/src/commonMain/kotlin/app/filemanager/ui/components/drawer/AppDrawerBookmark.kt`, `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/file/FileScreen.kt`, shared SQLDelight schema/state.
