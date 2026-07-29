## ADDED Requirements

### Requirement: Platform approval actions are request bound
Platform notification, deep-link, intent, and shortcut actions that approve or reject device or LinkShare requests SHALL carry an unforgeable one-time action token bound to the request ID, action, owner context, and expiry. The receiving component SHALL reject exported or replayed actions that lack a matching pending record.

#### Scenario: Untrusted app spoofs an approval intent
- **WHEN** another Android application sends an intent containing a visible pending request ID but no valid one-time action token
- **THEN** the application rejects the action
- **AND** the request remains pending

#### Scenario: User taps a valid notification action
- **WHEN** the user invokes an immutable explicit notification action whose token matches the pending request and requested decision
- **THEN** the application applies the decision once
- **AND** consumes the action token

#### Scenario: Valid action is replayed
- **WHEN** a consumed or expired approval action is delivered again
- **THEN** the application rejects it without changing request state
