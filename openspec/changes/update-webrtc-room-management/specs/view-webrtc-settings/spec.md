## REMOVED Requirements
### Requirement: WebRTC test entry in Settings
**Reason**: WebRTC room management no longer lives under Settings.
**Migration**: Users open WebRTC room management from the drawer instead.

### Requirement: Multi-peer controls on the WebRTC test page
**Reason**: The legacy WebRTC test page is removed.
**Migration**: Active room status and peer visibility stay in the drawer and room management flow.

### Requirement: Multi-entry WebRTC room configuration
**Reason**: Delimiter-separated settings fields are replaced by persisted SQLite room records.
**Migration**: Development builds do not migrate legacy WebRTC settings automatically; rooms are created from the dedicated management flow.
