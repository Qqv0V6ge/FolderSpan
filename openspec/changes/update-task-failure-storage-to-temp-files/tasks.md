## 1. Failure Storage Foundation

- [x] 1.1 Add a `TaskFailureResultStore` abstraction backed by `PathUtils.getCachePath()` and per-task temporary result files.
- [x] 1.2 Define the persisted failure-record model so each failed item carries retry metadata, display message, and lifecycle state.
- [x] 1.3 Add task-level cleanup helpers for deleting or compacting temporary failure-result files.

## 2. Task State And File Operation Integration

- [x] 2.1 Update `TaskState` and retry helpers to store only lightweight failure summaries in memory and read/write detailed failed items through the failure-result store.
- [x] 2.2 Update copy, move, delete, device, network, and share failure-recording paths to write failed items into the temporary failure store instead of in-memory task result collections.
- [x] 2.3 Update failed-item retry flows to load retryable items from persisted failure-result files and keep the files in sync after retry success or repeated failure.

## 3. UI And Validation

- [x] 3.1 Update task dialog, task list, and task result screen to use summary information by default and load full failure details on demand from persisted task-failure storage.
- [x] 3.2 Add tests covering failure-file write/read/update/cleanup behavior and UI/task-state fallback when temporary failure files are missing or unreadable.
- [x] 3.3 Validate the OpenSpec change and run the affected shared/compose JVM test suites.
