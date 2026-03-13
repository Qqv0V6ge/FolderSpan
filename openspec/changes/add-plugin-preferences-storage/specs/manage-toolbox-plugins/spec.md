## MODIFIED Requirements
### Requirement: Enforce explicit plugin permissions
The system SHALL interpret plugin permissions as explicit path or URL prefix rules without wildcard support.
The system SHALL treat website permissions as URL prefixes, file permissions as exact file paths, and directory permissions as directory prefixes.
The system SHALL grant `permissions` and `host_permissions` at install time.
The system SHALL request `optional_permissions` only when first needed and persist granted optional permissions.
The system SHALL provide plugin-managed storage directories for each plugin under its install directory.
The system SHALL expose dedicated bridge APIs for those plugin-managed directories.
The system SHALL enforce a `50MB` quota on each plugin's managed `data + cache` storage.
The system SHALL expose a plugin-private preferences bridge backed by files under the plugin `data/` directory.
The preferences bridge SHALL support `string`, `boolean`, `long`, and `double` values.
The preferences bridge SHALL support exact-key reads and writes, key existence checks, clear, prefix-based listing, and prefix-based removal.
The preferences bridge SHALL remain isolated per plugin.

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

#### Scenario: Plugin stores typed preferences
- **WHEN** a plugin calls `putString`, `putBoolean`, `putLong`, or `putDouble` through the preferences bridge
- **THEN** the system SHALL persist the value under the current plugin's private preferences storage

#### Scenario: Plugin reads missing preference with default
- **WHEN** a plugin reads a missing preferences key and provides a default value
- **THEN** the system SHALL return that default value instead of failing

#### Scenario: Plugin lists preferences by prefix
- **WHEN** a plugin lists preference keys with a prefix filter
- **THEN** the system SHALL only return keys that start with that prefix

#### Scenario: Plugin preferences stay isolated
- **WHEN** two different plugins store the same preference key
- **THEN** each plugin SHALL only observe its own stored value
