## ADDED Requirements

### Requirement: File task failure records SHALL be persisted in temporary storage
The system SHALL persist failed file-operation items as structured per-task records in a temporary task-failure storage location under a platform cache or temporary directory, instead of keeping the full failure-item collection only in in-memory task state.

#### Scenario: Persist a failed copy item
- **WHEN** a copy, move, or delete task records a failed file or directory item
- **THEN** the system SHALL write a structured failure record for that task to temporary storage
- **AND** the record SHALL include the metadata required to display the failure and retry that item later

### Requirement: Task failure storage SHALL stay in sync with retry outcomes
The system SHALL update persisted task-failure records when failed items are retried so that only unresolved failures remain visible and retryable.

#### Scenario: Remove a resolved failure after retry
- **WHEN** a previously failed task item is retried successfully
- **THEN** the system SHALL remove or mark resolved the corresponding persisted failure record
- **AND** that item SHALL no longer be shown as a pending failed item in task UI

### Requirement: Task failure temp files SHALL follow task lifecycle
The system SHALL clean up per-task failure-result files when a task no longer needs them and SHALL degrade gracefully if temporary files disappear unexpectedly.

#### Scenario: Delete task removes temporary failure records
- **WHEN** the user deletes a task that has a persisted failure-result file
- **THEN** the system SHALL delete the corresponding temporary failure-result file

#### Scenario: Missing failure file does not crash task UI
- **WHEN** the task dialog, task result screen, or retry flow requests failure records for a task whose temporary failure file is missing or unreadable
- **THEN** the system SHALL continue operating without crashing
- **AND** it SHALL fall back to available summary information for that task
