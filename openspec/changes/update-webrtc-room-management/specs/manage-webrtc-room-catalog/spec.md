## ADDED Requirements
### Requirement: Persist WebRTC rooms as individual records
The system SHALL persist each WebRTC room as an individual SQLite record containing the room name, signaling server address, room ID, and ICE/TURN configuration.
Saved room records SHALL remain available across app launches.

#### Scenario: Saved rooms survive app restart
- **WHEN** the user saves one or more WebRTC rooms
- **THEN** those room records are still available after reopening the app

### Requirement: Manage rooms from a dedicated page
The system SHALL provide a dedicated WebRTC room management page that lists saved rooms and lets users add, edit, delete, or connect a room.

#### Scenario: Open room management page
- **WHEN** the user opens the WebRTC room management entry from the drawer
- **THEN** the page shows the saved room list and an action to add a room

#### Scenario: Edit an existing room
- **WHEN** the user updates a saved room from the management flow
- **THEN** the edited room record is persisted and reflected in the drawer

#### Scenario: Delete an existing room
- **WHEN** the user deletes a saved room from the management flow
- **THEN** the room record is removed from persistence and disappears from the drawer

### Requirement: Validate room fields before saving
The system SHALL require a non-empty room name, signaling server address, and a valid base64url 256-bit room ID before saving a room record.
The room edit flow SHALL provide a generated room ID action.

#### Scenario: Save blocked by invalid room ID
- **WHEN** the user enters an invalid room ID in the room edit flow
- **THEN** the room cannot be saved

#### Scenario: Generate a room ID in the edit flow
- **WHEN** the user invokes the room ID generation action
- **THEN** the room edit flow fills the room ID field with a newly generated value
