## 1. Implementation
- [ ] 1.1 Add `FileRecent` SQLDelight table and queries (upsert, select latest, delete extras).
- [ ] 1.2 Add recent state/model in shared layer to record and load recent entries.
- [ ] 1.3 Record recent entries on FileScreen clicks for files and folders (local + non-local).
- [ ] 1.4 Add Recent screen UI that lists recent entries and opens the selected item.
- [ ] 1.5 Add drawer entry above Favorites to open the Recent screen.
- [ ] 1.6 Wire DI/navigation for the new recent state and screen.
- [ ] 1.7 Add tests or lightweight validation for de-duplication and retention behavior.

## 2. Validation
- [ ] 2.1 Manual smoke test: click a local item, then a remote item, confirm the recent list shows only the last entry and opens it.
