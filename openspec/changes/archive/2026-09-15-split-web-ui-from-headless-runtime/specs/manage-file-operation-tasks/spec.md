## ADDED Requirements

### Requirement: Attached Web file tasks execute on the runtime
When Compose Web is attached to a headless runtime, copy, move, and delete tasks started from the Web UI SHALL be created, persisted, checkpointed, paused, resumed, cancelled, and retried on that runtime using the existing file-operation task rules. The browser SHALL NOT run a second local task executor for those operations. Task lists and progress shown in every attached browser SHALL reflect the runtime executor.

#### Scenario: Copy task survives browser close
- **WHEN** an attached user starts a copy task
- **AND** that browser tab is closed while the task is still running
- **THEN** the runtime continues the task
- **AND** another attached browser can observe progress and control the same task

#### Scenario: Pause from a second browser
- **WHEN** a copy task is running on the runtime
- **AND** a second attached browser pauses the task
- **THEN** the runtime executor pauses
- **AND** the first browser's next snapshot shows the paused state

#### Scenario: Standalone Web is unchanged
- **WHEN** a standalone Web user starts a file operation that only uses in-memory or remote client sources available in the browser
- **THEN** that operation does not require a headless runtime
