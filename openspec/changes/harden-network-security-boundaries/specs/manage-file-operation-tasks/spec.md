## ADDED Requirements

### Requirement: File-operation destinations are sink validated
Copy, move, open-remote, auto-save, staged transfer, transfer-test, and archive workflows SHALL resolve every externally influenced local destination beneath the user-selected or task-authorized root immediately before opening the filesystem sink.

#### Scenario: Device copy manifest escapes destination
- **WHEN** a remote device supplies a copy entry containing an absolute path, parent segment, encoded separator, or external symlink target
- **THEN** the task records a bounded item failure
- **AND** does not create or overwrite a file outside the authorized destination

#### Scenario: Remote single-file name changes during execution
- **WHEN** the name used for an open or download operation differs from the validated task entry
- **THEN** the executor revalidates the final name and destination at sink time

### Requirement: Archive extraction uses no-follow containment
Archive extraction SHALL validate each member as relative, reject unsafe link-like entries, and prevent writes through pre-existing symlink ancestors beneath the selected destination.

#### Scenario: Destination contains a pre-existing external symlink
- **WHEN** an archive member would be written through a destination symlink that resolves outside the extraction root
- **THEN** extraction rejects that member before opening the output
- **AND** leaves the external target unchanged

### Requirement: File-operation traversal and progress are bounded
File-operation discovery, directory collection, progress-frame processing, and platform content reads SHALL enforce finite entry, depth, visited-state, frame, and in-memory byte limits while preserving cancellation.

#### Scenario: Remote directory listing cycles
- **WHEN** a device, network service, or transfer-test source repeatedly returns the same directory identity
- **THEN** the task terminates the repeated branch
- **AND** remains cancelable without retaining unbounded state

#### Scenario: Progress stream floods frames
- **WHEN** a remote device emits progress frames beyond the configured count or rate budget
- **THEN** the client coalesces or rejects excess frames
- **AND** keeps memory usage within the configured bound

#### Scenario: Android content length is unknown
- **WHEN** Android reads a content URI with no declared length into memory
- **THEN** the read stops at the configured in-memory byte limit
- **AND** directs larger content through a streaming path or reports a bounded error
