## ADDED Requirements
### Requirement: Record recent file and folder clicks
The system SHALL record a recent entry whenever a user clicks a file or folder in FileScreen.
The system SHALL record entries for local and non-local protocols.
The system SHALL de-duplicate entries by path + protocol + protocolId by updating the existing record's metadata and lastAccessed timestamp.
The system SHALL retain only the single most-recent entry after each update.

#### Scenario: Click local folder updates recents
- **WHEN** a user clicks a local folder in FileScreen
- **THEN** the recent table contains exactly one entry for that path
- **AND** the entry's lastAccessed is updated to the current time

#### Scenario: Click remote file updates recents
- **WHEN** a user clicks a non-local file in FileScreen
- **THEN** the recent table contains exactly one entry for that path + protocol + protocolId

### Requirement: View and open recent entries
The system SHALL provide a Recent screen reachable from the drawer above Favorites.
The Recent screen SHALL list the latest recent entry ordered by lastAccessed descending.
Selecting a recent folder SHALL open that folder path.
Selecting a recent file SHALL open the file.
If the recent entry's protocol differs from the current desk, the system SHALL switch to the corresponding desk before opening.

#### Scenario: Open recent folder from drawer
- **WHEN** the user opens the Recent screen and selects a recent folder
- **THEN** the file browser navigates to that folder path

#### Scenario: Open recent file from a different protocol
- **WHEN** the user selects a recent file whose protocol is not the current desk
- **THEN** the app switches to that protocol desk and opens the file
