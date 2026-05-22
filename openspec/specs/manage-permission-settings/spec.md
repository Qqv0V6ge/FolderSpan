# manage-permission-settings Specification

## Purpose
TBD - created by archiving change add-permission-settings. Update Purpose after archive.
## Requirements
### Requirement: Permissions settings entry visibility
The system SHALL display a Permissions entry in Settings when the platform permission provider reports at least one required permission.
The entry SHALL be hidden when the provider reports no permissions.

#### Scenario: Permissions available
- **WHEN** the provider returns one or more permissions
- **THEN** Settings shows the Permissions entry

#### Scenario: Permissions not available
- **WHEN** the provider returns an empty list
- **THEN** Settings hides the Permissions entry

### Requirement: View platform permission status and description
The permissions settings page SHALL list each platform permission with a title, description, and current status.

#### Scenario: Permissions list rendered
- **WHEN** the permissions settings page is opened
- **THEN** each permission item shows its title, description, and status

### Requirement: Request platform permissions
The permissions settings page SHALL allow the user to request a permission through the platform permission provider and update the status after the request completes.
The system SHALL trigger system permission dialogs only after explicit user action and SHALL NOT auto-request permissions during app startup.

#### Scenario: Request permission from settings
- **WHEN** the user triggers a permission request in the permissions settings page
- **THEN** the platform provider handles the request
- **AND** the UI refreshes the permission status

#### Scenario: App startup with missing permissions
- **WHEN** the app starts and one or more required permissions are not granted
- **THEN** the app does not immediately launch a system permission dialog

### Requirement: Startup permission reminder notification
The system SHALL evaluate required permission statuses after app startup and create a permission reminder notification when required permissions are missing.
The reminder SHALL summarize missing permissions and guide the user to the permissions settings page.
The reminder SHALL be deduplicated in the same app session when the missing permission set is unchanged.

#### Scenario: Missing permissions detected on startup
- **WHEN** startup permission evaluation finds one or more missing required permissions
- **THEN** a permission reminder notification is posted to the in-app notification center

#### Scenario: No missing permissions on startup
- **WHEN** startup permission evaluation finds all required permissions granted
- **THEN** no permission reminder notification is created

#### Scenario: Duplicate reminder suppression in one session
- **WHEN** startup evaluation runs again in the same session with the same missing permission set
- **THEN** no duplicate permission reminder notification is posted

### Requirement: Open permissions settings from reminder notification
The system SHALL allow the user to open the permissions settings page from a permission reminder notification.

#### Scenario: Open from in-app notification
- **WHEN** the user opens a permission reminder notification in the notification center
- **THEN** the app navigates to the permissions settings page

#### Scenario: Open from system notification
- **WHEN** the user taps a system notification generated from a permission reminder
- **THEN** the app navigates to the permissions settings page

### Requirement: JVM login startup permission
The system SHALL expose a JVM desktop "开机启动" permission in the permissions settings page on Windows, macOS, and Linux.
The permission SHALL register File Manager to start after the current user logs in only after explicit user action.
The permission SHALL report `Unsupported` when the current desktop platform or current app executable cannot be registered safely.

#### Scenario: Login startup permission visible on supported JVM desktop
- **WHEN** the app runs on JVM desktop on Windows, macOS, or Linux
- **THEN** the permissions settings page includes the "开机启动" permission

#### Scenario: User enables login startup
- **WHEN** the user requests the "开机启动" permission
- **THEN** the JVM provider creates or updates the current-user login startup entry for File Manager
- **AND** the permission status refreshes after the request completes

#### Scenario: Development runtime is not registered
- **WHEN** the current process executable resolves to a generic JVM launcher such as `java` or `javaw`
- **THEN** the JVM provider reports the "开机启动" permission as `Unsupported`
- **AND** it does not write a login startup entry

