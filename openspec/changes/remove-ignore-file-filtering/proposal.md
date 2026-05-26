## Why

Ignore file support currently has two different effects: local browsing marks ignored entries, while device/share serving hides and rejects ignored paths. This makes ignore files act like an access-control layer for remote clients, which is heavier than a browsing preference and can make served files unexpectedly unavailable.

## What Changes

- Keep ignore file preferences, nearest-ancestor resolution, common ignore-rule matching, and local visual marking.
- Remove ignore-based filtering from device/share directory listing responses.
- Remove ignore-based direct-access denial for served paths.
- **BREAKING**: Remote clients will be able to list and access paths that match this device's configured ignore files, subject to the normal sharing and authorization rules.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `filter-directory-list`: remove the requirement that served device/share responses filter ignored entries and reject direct access to ignored paths.

## Impact

- Affected specs: `filter-directory-list`
- Affected code: device path/file services, share routes, raw HTTP dispatcher, ignore-related service filtering tests
- Affected behavior: ignore files become a local browsing/visual preference instead of remote serving enforcement
