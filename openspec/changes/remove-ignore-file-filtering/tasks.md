## 1. Serving Behavior

- [x] 1.1 Remove ignore-based list filtering from device/share directory list responses.
- [x] 1.2 Remove ignore-based direct-access denial from served path lookup/read flows.
- [x] 1.3 Remove `LocalIgnoreFileFilter` injection and imports from server route/service code paths that no longer need it.
- [x] 1.4 Keep ignore preference loading, parsing, matching, and local UI ignored-state marking unchanged.

## 2. Tests

- [x] 2.1 Update device path service tests so ignored children are returned when normal permissions allow listing.
- [x] 2.2 Update device file service and route tests so ignored files are accessible when normal permissions allow access.
- [x] 2.3 Keep parser, nearest-preference, state persistence, and local marking tests passing.

## 3. Validation

- [x] 3.1 Run `openspec validate remove-ignore-file-filtering --strict`.
- [x] 3.2 Run relevant Gradle tests for shared/common and serving code.
- [x] 3.3 Mark this checklist complete only after implementation and validation finish.
