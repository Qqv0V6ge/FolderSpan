# manage-toolbox-plugins Specification

## Purpose
TBD - created by archiving change add-toolbox-plugin-management. Update Purpose after archive.
## Requirements
### Requirement: Install and index toolbox plugins from ZIP packages
The system SHALL allow the user to select a ZIP package from the toolbox and install it as a plugin.
The system SHALL extract the plugin into an application-private `plugin/<pluginId>/` directory.
The system SHALL parse `manifest.json` and persist the plugin's minimal toolbox index fields in the local database.

#### Scenario: Install plugin ZIP successfully
- **WHEN** the user selects a valid plugin ZIP from the toolbox
- **THEN** the system SHALL extract it into the application plugin directory
- **AND** insert or update the plugin row in the local database
- **AND** the toolbox SHALL show the plugin card using the stored name and icon fields

#### Scenario: Reject invalid plugin ZIP
- **WHEN** the selected ZIP does not contain a valid `manifest.json` or required manifest fields
- **THEN** the installation SHALL fail
- **AND** the system SHALL not create or keep a broken database entry

### Requirement: Manage plugin cards from toolbox and detail page
The toolbox SHALL load plugin cards from the local plugin table.
Each plugin card SHALL support long-press actions for start/stop, details, and delete.
The plugin detail page SHALL also support start/stop and delete actions.
Delete actions SHALL require Snackbar confirmation before actual removal.

#### Scenario: Long press shows plugin management menu
- **WHEN** the user long-presses a plugin card in the toolbox
- **THEN** the system SHALL show actions for start/stop, details, and delete

#### Scenario: Delete plugin after Snackbar confirmation
- **WHEN** the user chooses delete and then confirms through the Snackbar action
- **THEN** the system SHALL remove the plugin directory and database row

### Requirement: Validate plugin runtime files before opening
The system SHALL re-read `manifest.json` before opening a plugin.
The system SHALL verify that the manifest matches the stored plugin identity and that the entry file exists.
The system SHALL leave a TODO for additional future checks.

#### Scenario: Open plugin after runtime validation
- **WHEN** the user taps an enabled plugin card
- **THEN** the system SHALL validate the manifest identity and entry file
- **AND** open `manifest.entry` in `PluginWebViewScreen` only if validation succeeds

#### Scenario: Reject plugin with missing entry file
- **WHEN** the manifest is readable but the declared entry file does not exist
- **THEN** the system SHALL refuse to open the plugin

### Requirement: Enforce explicit plugin permissions
The system SHALL interpret plugin permissions as explicit path or URL prefix rules without wildcard support.
The system SHALL treat website permissions as URL prefixes, file permissions as exact file paths, and directory permissions as directory prefixes.
The system SHALL grant `permissions` and `host_permissions` at install time.
The system SHALL request `optional_permissions` only when first needed and persist granted optional permissions.
The system SHALL provide plugin-managed storage directories for each plugin under its install directory.
The system SHALL expose dedicated bridge APIs for those plugin-managed directories.
The system SHALL enforce a `50MB` quota on each plugin's managed `data + cache` storage.

#### Scenario: Plugin requests managed storage directories
- **WHEN** a plugin calls `getPluginDataPath()` or `getPluginCachePath()`
- **THEN** the system SHALL return the current plugin's managed directory path
- **AND** lazily create the directory if it does not exist

#### Scenario: Plugin managed storage is auto-authorized
- **WHEN** a plugin accesses a file under its own `data/` or `cache/` directory
- **THEN** the system SHALL allow the access without extra manifest permissions

#### Scenario: Managed storage quota rejects oversized write
- **WHEN** a plugin write would cause its managed `data + cache` usage to exceed `50MB`
- **THEN** the write SHALL be rejected

