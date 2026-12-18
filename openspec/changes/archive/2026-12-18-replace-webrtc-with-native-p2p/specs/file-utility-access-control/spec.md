## MODIFIED Requirements

### Requirement: External access combines authorization with sensitive-path classification
Device HTTP, TLS, QUIC and MCP services SHALL authenticate first, validate their existing scope or role/path permissions, classify the requested path without filesystem probing, and invoke common filesystem utilities with `Allowed` only for an authorized non-sensitive path. A protected-path classification MUST produce `Denied` and MUST NOT be overridden by authentication, device approval, role permissions, or MCP scopes.

#### Scenario: Valid device token requests an ordinary file
- **WHEN** a device presents a valid token with read permission for a non-sensitive path
- **THEN** the request proceeds with the existing filesystem behavior

#### Scenario: Valid device token requests a protected file
- **WHEN** a device presents a valid token and role permission for a protected path
- **THEN** the request fails with an authority error before protected-path probing or mutation
