## ADDED Requirements

### Requirement: Account device auto connection setting
The system SHALL expose an “同账号设备自动连接与授权” toggle in file-sharing settings.
The preference SHALL default to disabled, SHALL be persisted locally across application restarts, and SHALL be excluded from Pro configuration synchronization so every device opts in independently.
The settings page SHALL explain that the feature uses the signed-in account-device online channel and only takes effect while an account session is valid.

#### Scenario: Open settings without a stored preference
- **WHEN** the user opens file-sharing settings before choosing an account-device preference
- **THEN** the “同账号设备自动连接与授权” toggle is disabled

#### Scenario: Enable the setting
- **WHEN** the user enables “同账号设备自动连接与授权”
- **THEN** the enabled preference is stored locally
- **AND** the settings page indicates that a valid account login is required for the connection to become active

#### Scenario: Restore the setting after restart
- **WHEN** the application restarts after the user changed the setting
- **THEN** the toggle restores the locally persisted value

#### Scenario: Pro settings are synchronized
- **WHEN** Pro configuration settings are uploaded or downloaded
- **THEN** the account-device auto connection preference is not included or overwritten

#### Scenario: Disable the setting
- **WHEN** the user disables “同账号设备自动连接与授权”
- **THEN** the disabled preference is stored locally
- **AND** the active account-device connection stops without requiring an application restart
