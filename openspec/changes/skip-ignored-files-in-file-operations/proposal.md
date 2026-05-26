## Why

Ignore file support currently marks ignored entries during browsing, but copy and move tasks still traverse and transfer those entries. Users expect enabled ignore files to keep generated/build/cache content out of copy and move operations across local, shared, device, and network sources.

## What Changes

- Apply enabled ignore file rules while building copy and move task manifests for `Local`, `Share`, `Device`, and `Network` source protocols.
- Skip source entries that match the nearest enabled ignore configuration for the source path.
- For copy tasks, skipped entries SHALL NOT be copied or added to retry/continue manifests.
- For move tasks, skipped entries SHALL NOT be copied or deleted; only entries that entered the move manifest may be deleted from the source after copy succeeds.
- Directory moves SHALL remove source directories only when they are empty after ignored entries are left behind.
- Destination-side ignore preferences SHALL NOT block writes; only source-side ignore preferences decide what enters the operation.
- This change depends on `remove-ignore-file-filtering` for remote browsing/serving semantics: ignore files are not an access-control layer, but they do shape file operation traversal.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `filter-directory-list`: define how enabled ignore preferences apply to file-operation traversal across source protocols.
- `manage-file-operation-tasks`: copy and move task manifests exclude ignored source entries and persist only executable entries.
- `move-files`: move semantics change so ignored source entries are left in place and are not deleted as part of the move.

## Impact

- Affected specs: `filter-directory-list`, `manage-file-operation-tasks`, `move-files`
- Affected code: ignore matcher/loading helpers, `FileState` copy/move traversal and manifest creation, source endpoint traversal for `Local`, `Share`, `Device`, and `Network`, move delete-source stage, task retry/continue metadata, copy/move tests
- Affected behavior: copy/move totals and results exclude skipped ignored entries; moving a directory with ignored content may leave the source directory behind
