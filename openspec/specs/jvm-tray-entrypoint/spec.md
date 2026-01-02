# jvm-tray-entrypoint Specification

## Purpose
TBD - created by archiving change add-file-share-entrypoints. Update Purpose after archive.
## Requirements
### Requirement: Tray entrypoint for File Share
The JVM desktop app SHALL provide a system tray menu item named "快捷分享" that reveals the main window and opens the File Share screen.

#### Scenario: User selects tray item
- **WHEN** the app is running and the user selects "快捷分享" from the tray menu
- **THEN** the main window becomes visible and the File Share screen is shown
- **AND** if the File Share screen is already active, no additional navigation occurs

### Requirement: Close-to-tray with Exit action
The JVM desktop app SHALL remain running when the main window is closed and SHALL be restorable only via the tray menu; the tray menu SHALL include an Exit action to quit the app.

#### Scenario: User closes the window
- **WHEN** the user closes the main window
- **THEN** the window is hidden and the app continues running in the tray
- **AND** the app can be terminated via the tray Exit action

