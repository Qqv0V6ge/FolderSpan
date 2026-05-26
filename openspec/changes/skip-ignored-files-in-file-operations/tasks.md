## 1. Ignore Resolution

- [x] 1.1 Add a shared helper to resolve operation ignore matchers by source `protocol`, `protocolId`, path, and separator.
- [x] 1.2 Add protocol-specific ignore file readers for `Local`, `Share`, `Device`, and `Network` sources.
- [x] 1.3 Reuse existing ignore parsing, negation, nearest-preference, and matching behavior without changing local UI marking.

## 2. Copy/Move Manifest Filtering

- [x] 2.1 Filter explicitly selected ignored source entries before creating copy or move task manifests.
- [x] 2.2 Filter ignored descendants while collecting directory entries for copy and move manifests.
- [x] 2.3 Skip ignored directory subtrees so descendants are not copied or enqueued.
- [x] 2.4 Ensure skipped entries do not affect byte totals, item totals, continue queues, or failed retry metadata.

## 3. Move Source Cleanup

- [x] 3.1 Build move delete-source queues only from source entries that were eligible for copy.
- [x] 3.2 Protect source directories that still contain skipped ignored descendants from deletion.
- [x] 3.3 Complete all-skipped copy and move tasks without copying, deleting, or reporting retryable failures.

## 4. Tests

- [x] 4.1 Add focused ignore-operation tests for local copy and move manifests.
- [x] 4.2 Add tests for selected ignored roots and ignored directory subtree skipping.
- [x] 4.3 Add protocol coverage or fakes for `Share`, `Device`, and `Network` source ignore resolution.
- [x] 4.4 Add move tests proving ignored source entries remain in place and parent directories with ignored content are not deleted.
- [x] 4.5 Keep existing ignore parser, browsing display, copy/move retry, and continue-task tests passing.

## 5. Validation

- [x] 5.1 Run `openspec validate skip-ignored-files-in-file-operations --strict`.
- [x] 5.2 Run relevant Gradle tests for shared file operation and ignore behavior.
