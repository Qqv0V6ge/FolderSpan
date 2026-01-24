## ADDED Requirements
### Requirement: iOS native crash report capture
The system SHALL capture pending native iOS crash reports on launch, persist the details, and surface them on the crash screen.

#### Scenario: Native crash report available
- **WHEN** the iOS crash reporter has a pending crash report and no newer crash record exists
- **THEN** the app persists the formatted report and shows the crash screen on next launch

## MODIFIED Requirements
### Requirement: Crash screen recovery actions
The crash screen SHALL provide actions to restart the app, exit the app, and copy the error details. Restart MUST clear stored crash markers so the crash screen does not reappear unless a new crash occurs.

#### Scenario: Restart after crash
- **WHEN** the user selects restart from the crash screen
- **THEN** stored crash markers are cleared and the crash screen is not shown again on the next launch
