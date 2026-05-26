## Context

Ignore support is implemented as a shared matcher plus local persistence on `FilePathPreference`. The matcher currently feeds two surfaces: local file list display, where ignored entries are marked with opacity, and serving paths, where ignored entries are omitted or rejected.

This change narrows ignore behavior to browsing presentation. Normal device/share authorization remains responsible for deciding whether a remote client may list or read a path.

## Goals / Non-Goals

**Goals:**
- Stop using ignore file matches to hide children from device/share list responses.
- Stop using ignore file matches to reject direct served path lookup/read requests.
- Keep ignore preference persistence, nearest preference resolution, parsing, matching, and local UI marking intact.
- Keep existing device/share permission checks intact.

**Non-Goals:**
- Removing ignore file preferences or local ignored-state display.
- Changing hidden-file visibility or extension filtering.
- Adding a new remote access-control mechanism.

## Decisions

- Remove ignore enforcement from serving code paths instead of deleting the shared matcher.
  - Rationale: the matcher is still needed for local display and preference behavior.
  - Alternative considered: delete all ignore support. That would remove local visual marking, which is outside this change.
- Keep `LocalIgnoreFileFilter` available for local/UI use, but stop injecting it into `DevicePathService`, `DeviceFileService`, and server routes for authorization/list filtering.
  - Rationale: this makes serving behavior follow the same permission model as non-ignored files.
  - Alternative considered: keep injection but make enforcement a no-op. Removing the dependency from serving paths makes the behavior clearer and reduces accidental reintroduction.
- Update tests by replacing enforcement expectations with assertions that normal authorization still applies.
  - Rationale: tests should prove ignored names are not special in remote serving while preserving unrelated permission behavior.

## Risks / Trade-offs

- Previously hidden served files become remotely visible when a share/device permission allows them -> Document as breaking behavior and rely on existing share/device authorization boundaries.
- Some callers may still use helper methods such as `ensureNotIgnored` or `filterChildren` after the serving dependency is removed -> Search call sites during implementation and remove dead helpers only when no remaining code needs them.
- Users may expect ignore files to protect secrets from sharing -> Keep UI copy and release notes clear that ignore files are local browsing hints, not security policy.
