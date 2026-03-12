## MODIFIED Requirements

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
