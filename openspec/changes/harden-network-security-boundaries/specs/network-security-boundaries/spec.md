## ADDED Requirements

### Requirement: Untrusted local destinations remain contained
The system SHALL parse attacker-controlled paths into validated relative segments and SHALL revalidate the resolved filesystem target beneath the authorized root immediately before every read, create, write, rename, extraction, or delete sink. The system SHALL reject absolute paths, drive or UNC roots, dot segments, encoded separator bypasses, control characters, and disallowed symlink traversal.

#### Scenario: Remote entry attempts dot-segment escape
- **WHEN** a remote listing, copy manifest, sync entry, archive member, or share response supplies a path containing `..`
- **THEN** the system rejects the entry before opening a local destination
- **AND** no file outside the authorized root is read, created, overwritten, renamed, or deleted

#### Scenario: Existing symlink points outside the authorized root
- **WHEN** a destination ancestor beneath the authorized root is a symlink whose resolved target is outside that root
- **THEN** the system rejects the filesystem operation at the sink
- **AND** reports a bounded path-policy error without following the link

### Requirement: Attacker-controlled work is bounded
Every network-facing request, session, recursive traversal, parser, queue, retained-state collection, and pagination loop SHALL have finite byte, item, depth, concurrency, progress, and lifetime limits enforced before untrusted work is allocated or retained.

#### Scenario: Work exceeds a configured budget
- **WHEN** an unauthenticated or remote-controlled operation exceeds any configured budget
- **THEN** the system aborts that operation with a stable bounded error
- **AND** releases its connection, queue, memory, and concurrency permits

#### Scenario: Pagination state does not advance
- **WHEN** a remote service repeats a continuation token or next marker
- **THEN** the system terminates pagination without issuing an unbounded sequence of requests

### Requirement: Untrusted text cannot alter control syntax
The system SHALL reject or encode externally influenced text with an encoder for the exact target grammar before placing it in HTTP headers, generated shell artifacts, FTP commands, archive metadata, or other executable control text.

#### Scenario: Value contains a control delimiter
- **WHEN** an externally influenced value contains CR, LF, NUL, a shell metacharacter, or a protocol command delimiter that is unsafe for the target grammar
- **THEN** the system rejects the value or renders it as inert data using the target-specific encoder
- **AND** no additional header, command, or statement is emitted

### Requirement: Security-sensitive transitions are owner bound
Every approval, pause, resume, cancel, token delivery, and other security-sensitive state transition SHALL require the authenticated principal and session to match the owner of an extant pending object, and one-time transitions SHALL be consumed after use.

#### Scenario: Different principal presents a valid object identifier
- **WHEN** an authenticated principal attempts to mutate an object owned by another principal
- **THEN** the system rejects the transition without revealing mutable object state

#### Scenario: Transition has no matching pending object
- **WHEN** a principal sends an approval or control transition without a matching unexpired pending object
- **THEN** the system rejects the transition
- **AND** does not create authorization state as a side effect

### Requirement: Security finding closure is evidence backed
The implementation SHALL maintain a closure record for every canonical security finding that identifies its root control, affected platforms, disposition, and regression test or platform verification receipt.

#### Scenario: Change is ready for release
- **WHEN** the security hardening change is proposed for release
- **THEN** every one of the 70 canonical findings has an evidence-backed disposition
- **AND** every accepted-risk or not-reproducible disposition has explicit security review
