## Context

Copy and move operations build persisted queue manifests in `FileState` before executing. Directory copy/move currently traverses the selected source tree for `Local`, `Share`, `Device`, and `Network`, then enqueues every discovered entry. Ignore support already persists enabled ignore file names by `protocol`, `protocolId`, and path, and can parse common ignore syntax.

The recently added `remove-ignore-file-filtering` change keeps ignored entries visible and remotely accessible. This change uses the same ignore preferences as an operation traversal filter rather than as remote access control.

## Goals / Non-Goals

**Goals:**
- Apply source-side ignore rules before copy/move manifests are persisted.
- Support `Local`, `Share`, `Device`, and `Network` source protocols.
- Skip ignored files and ignored directories, including explicitly selected ignored roots.
- Ensure move tasks never delete ignored source entries that were skipped.
- Preserve retry and continue behavior by persisting only entries that are eligible to execute.

**Non-Goals:**
- Hiding ignored entries from browsing lists.
- Denying remote reads/lookups of ignored paths.
- Applying destination-side ignore preferences as a write blocker.
- Changing delete-only tasks; delete operations remain explicit user actions.

## Decisions

- Resolve ignore behavior from the source endpoint and source path before building copy/move queues.
  - Rationale: file operation traversal should use the same nearest-preference semantics as browsing.
  - Alternative considered: filter each concrete copy call. That would still persist ignored entries in manifests and retry metadata, which makes progress and recovery misleading.
- Add a shared operation ignore resolver that accepts `FileProtocol`, `protocolId`, source path, separator, and a protocol-specific ignore-file reader.
  - Rationale: `Local`, `Share`, `Device`, and `Network` all need the same matching behavior but different read/list clients.
  - Alternative considered: only support local ignore files. That would make the UI promise inconsistent across protocol tabs.
- Filter both selected roots and traversed descendants.
  - Rationale: users can manually select a dimmed ignored entry, and enabling ignore should still prevent that item from being copied or moved.
- For move tasks, build the delete-source stage from the same executable source entries and protect directories that contain skipped descendants.
  - Rationale: ignored entries are not moved, so deleting their parent directory would delete content the user asked to skip.
  - Alternative considered: attempt to delete copied parent directories and tolerate non-empty failures. That would turn successful skips into task failures.
- Report skipped counts as task progress/result metadata, but do not create retry entries for skipped items.
  - Rationale: skipped items are intentional and should not look like failures.

## Risks / Trade-offs

- Remote ignore file reads can fail or be expensive -> Treat unreadable enabled ignore files as absent for that operation and keep traversal deterministic.
- Large remote trees may still require traversal to discover entries before filtering -> Apply filtering during collection and avoid enqueuing skipped subtrees when a directory itself matches ignore rules.
- Moving a directory with ignored descendants may leave the original directory behind -> Surface skipped counts in the task result so the leftover source is expected.
- Active change `replace-http-share-ktor-server` also touches share serving code -> Keep this change centered in file-operation traversal and shared ignore helpers to reduce overlap.
