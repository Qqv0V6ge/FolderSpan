## ADDED Requirements

### Requirement: Network-drive trust enrollment is explicit
SFTP and FTPS add/edit forms SHALL require valid remote-host trust configuration before the entry can be tested or saved. The user SHALL be able to import known-host data, verify an out-of-band fingerprint, or explicitly confirm and persist a first-use fingerprint.

#### Scenario: User saves SFTP without trust material
- **WHEN** the SFTP form has no valid known-host entry or explicitly confirmed fingerprint for the effective host and port
- **THEN** the form prevents save and test
- **AND** explains how to enroll the remote host identity

#### Scenario: User confirms first-use fingerprint
- **WHEN** the user compares and explicitly confirms the observed fingerprint
- **THEN** the entry stores that fingerprint for the normalized host and effective port
- **AND** later connections reject a different key

### Requirement: Insecure persisted entries require migration
Previously persisted SFTP or FTPS entries that lack valid host trust SHALL be marked as requiring review and SHALL NOT connect automatically until trust enrollment succeeds.

#### Scenario: Existing insecure entry loads
- **WHEN** startup loads an SFTP or FTPS entry without valid trust configuration
- **THEN** the entry remains visible with a trust-required status
- **AND** background connection and synchronization do not use it

#### Scenario: Trust migration is completed
- **WHEN** the user enrolls valid trust for a blocked entry
- **THEN** the entry becomes eligible for test, manual connection, and scheduled synchronization
