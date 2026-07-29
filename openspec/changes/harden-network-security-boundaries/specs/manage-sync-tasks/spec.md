## ADDED Requirements

### Requirement: Sync entries remain within endpoint roots
Every source entry, target entry, local staging path, and single-file destination derived from remote metadata SHALL be represented relative to its configured endpoint root and SHALL pass sink-time containment before any local operation.

#### Scenario: Remote sync listing supplies traversal segments
- **WHEN** a source or target listing contains a path that escapes its configured root
- **THEN** the sync run rejects that item
- **AND** does not write, rename, or delete outside the source, target, or staging root

#### Scenario: Staging ancestor becomes a symlink
- **WHEN** an ancestor beneath the local staging root resolves outside that root at write time
- **THEN** the sync run fails that item before opening the staged file

### Requirement: Sync enumeration is cycle and budget aware
Source and target enumeration SHALL track visited remote identities or normalized paths and SHALL enforce finite depth, item, aggregate-path, response, and duration budgets.

#### Scenario: Source listing is cyclic
- **WHEN** source traversal revisits an already visited directory identity
- **THEN** the run stops that source branch and records a bounded failure

#### Scenario: Target listing exceeds item budget
- **WHEN** target enumeration exceeds the configured item budget
- **THEN** the run terminates enumeration
- **AND** does not begin destructive reconciliation from a partial unmarked snapshot

### Requirement: Sync staging is cleaned within finite bounds
Staging files and traversal state SHALL be released after success, failure, cancellation, timeout, or budget exhaustion without following links outside the staging root.

#### Scenario: Sync is canceled during staged transfer
- **WHEN** the user cancels a staged Device-to-Network or Network-to-Network transfer
- **THEN** the system stops downstream work
- **AND** removes only contained staging entries
- **AND** releases traversal and connection permits
