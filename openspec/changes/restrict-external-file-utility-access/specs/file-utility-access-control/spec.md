## Purpose

Defines an explicit, fail-closed permission boundary for common filesystem utilities and a maintained inventory of sensitive FolderSpan storage locations.

## ADDED Requirements

### Requirement: Filesystem utility calls require an explicit permission decision
Every operation that inspects or mutates a filesystem object through the common file or path utilities SHALL require a trusted internal caller to provide either `Allowed` or `Denied`. The permission SHALL have no implicit default and SHALL NOT be accepted from an untrusted network or MCP request payload.

#### Scenario: Trusted local operation is allowed
- **WHEN** a trusted local workflow invokes a filesystem operation with `Allowed`
- **THEN** the operation preserves its existing filesystem behavior and result shape

#### Scenario: Caller omits the permission decision
- **WHEN** code attempts to call a filesystem-touching utility without a permission value
- **THEN** the call does not compile

### Requirement: Denied access fails before filesystem observation or mutation
A filesystem operation invoked with `Denied` MUST fail before path probing, existence checks, directory enumeration, metadata access, content access, logging of the target path, task creation, or mutation. Result-bearing APIs SHALL report an authority failure, stream APIs SHALL emit one authority failure and terminate, boolean probes SHALL return false, and other APIs SHALL throw an authority failure.

#### Scenario: Denied directory listing
- **WHEN** a caller requests a directory listing with `Denied`
- **THEN** the entire listing fails without returning child names or metadata
- **AND** the filesystem is not enumerated

#### Scenario: Denied mutation
- **WHEN** a caller requests create, write, append, rename, or delete with `Denied`
- **THEN** the operation reports an authority failure
- **AND** no filesystem object is created, changed, renamed, or removed

#### Scenario: Denied existence probe
- **WHEN** a caller probes a path with `Denied`
- **THEN** the result is false regardless of whether the path exists
- **AND** the target path is not logged

### Requirement: External device access cannot override utility denial
Device HTTP and WebRTC services SHALL invoke local common filesystem utilities with `Denied`. Authentication, device approval, and role-based path permissions MUST NOT override this denial.

#### Scenario: Valid device token requests a file
- **WHEN** a device presents a valid token with read permission and requests local file content or metadata
- **THEN** the request fails with an authority error before local filesystem access

#### Scenario: Valid device token requests a mutation
- **WHEN** a device presents a valid token with write, rename, or delete permission
- **THEN** the request fails before task creation or filesystem mutation

### Requirement: Sensitive storage inventory is maintained
The repository SHALL maintain a document that identifies sensitive and important files and directories, their platform locations or storage providers, contained data, compromise impact, and ownership rules. The inventory MUST include databases and sidecars, settings stores, TLS identity material, application data stores, editor recovery and content caches, task and transfer state, staging data, and device request logs without including real credentials or user data.

#### Scenario: New sensitive persistent storage is introduced
- **WHEN** a change adds a persistent file, directory, or platform-managed store containing credentials, identity material, user content, or operational recovery state
- **THEN** the sensitive storage inventory and Markdown index are updated in the same change
