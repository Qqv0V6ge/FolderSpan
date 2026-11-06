## ADDED Requirements

### Requirement: Device sharing SHALL support explicit multi-selection
The sharing page SHALL preserve single-device clicks. Its batch entry SHALL open a bottom sheet with device checkboxes, select-all, selection count, close, and a send action fixed below the scrolling device list. Devices waiting for approval SHALL be unavailable for selection, following existing single-device clicks.

#### Scenario: Select several targets
- **WHEN** the user opens the batch bottom sheet and selects two eligible devices
- **THEN** both are selected and one send action targets both
- **AND** exiting selection clears the selection without cancelling existing shares

#### Scenario: Short window with many devices
- **WHEN** the batch bottom sheet is displayed in a short window
- **THEN** its device list scrolls while the send action remains visible

#### Scenario: No files or targets
- **WHEN** no device or no shareable file is selected
- **THEN** the batch send action is disabled

### Requirement: Batch sharing SHALL honor tap-to-send settings
When tap-to-send is enabled, batch sharing SHALL use the current share list and default hidden-file permission immediately. Otherwise the user SHALL confirm the common file list and permission once. Dismissing confirmation SHALL preserve target selection.

#### Scenario: Immediate batch sharing
- **WHEN** tap-to-send is enabled and the user sends to selected devices
- **THEN** each target receives the same file-list and permission snapshot without a confirmation panel

#### Scenario: One confirmation for all targets
- **WHEN** tap-to-send is disabled and the user sends to selected devices
- **THEN** one panel allows selecting files and hidden-file permission for all targets
- **AND** dismissing it starts no request and returns to the device bottom sheet with the selection retained

### Requirement: Batch device shares SHALL remain independent
Submission SHALL deduplicate device identities, revalidate targets, and invoke the existing single-device submission behavior per target. Existing authorization, approval, status timing and transfer behavior SHALL remain unchanged. Missing or waiting targets SHALL be skipped with a count. Feedback SHALL distinguish requests from configuration updates and SHALL NOT claim files have been saved.

#### Scenario: Existing approved share
- **WHEN** an approved shared device is included in a batch
- **THEN** its sharing configuration is updated using the existing single-device behavior without another approval request
- **AND** batch sharing introduces no additional authorization refresh

#### Scenario: Target changed before confirmation
- **WHEN** a selected target disappears or starts waiting before submission
- **THEN** that target is skipped and the skipped count is reported
- **AND** the remaining eligible targets still receive the common snapshot

#### Scenario: Independent results and repeated clicks
- **WHEN** one recipient refuses or fails while another accepts
- **THEN** each device keeps its own result and cancellation action
- **AND** each device's status is updated by the existing single-device flow
- **AND** duplicate discovery records for the same identity cause only one request
