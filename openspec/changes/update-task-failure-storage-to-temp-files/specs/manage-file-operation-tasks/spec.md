## ADDED Requirements

### Requirement: File task failure details SHALL be loaded on demand
The system SHALL keep only lightweight failure summaries in active in-memory task state and SHALL load full failed-item details from persisted task-failure storage only when task UI or retry actions need them.

#### Scenario: Task list shows failure summary without loading all failed items
- **WHEN** the user views the task list for a failed file operation task
- **THEN** the system SHALL show failure count and summary information without loading the full failed-item collection into in-memory task state

## MODIFIED Requirements

### Requirement: Failed File Operation Tasks Expose Retry Entry Points
The system SHALL expose retry entry points and failure details for failed file operation tasks in both the task dialog and the task result screen, using persisted task-failure records together with lightweight in-memory summaries.

#### Scenario: Retry action is visible only when retryable failures exist
- **GIVEN** a failed file operation task has persisted retryable failed items
- **WHEN** the user opens the task dialog or task result screen
- **THEN** the UI SHALL show a `重试失败项` action

#### Scenario: Retry action is hidden when no retryable failures remain
- **GIVEN** a failed task has no persisted failed retry items remaining
- **WHEN** the user opens the task dialog or task result screen
- **THEN** the UI SHALL NOT show a `重试失败项` action

#### Scenario: Task result screen loads detailed failures on demand
- **GIVEN** a failed file operation task has persisted failed-item records
- **WHEN** the user opens the task result screen
- **THEN** the system SHALL load the detailed failed items from persisted task-failure storage
- **AND** the screen SHALL display those failed items without requiring the full collection to already exist in in-memory task state
