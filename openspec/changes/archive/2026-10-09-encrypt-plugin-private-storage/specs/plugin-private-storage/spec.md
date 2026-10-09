## Purpose

Define portable plugin package encryption, authenticated private storage and durable platform key handling so installations retain their data and permissions while rejecting tampering or missing keys.

## ADDED Requirements
### Requirement: Package encryption modes
Formal packages SHALL support `none`, default `embedded-key`, and `external-key` using a single version 1 format. The manifest SHALL record the actual mode. Encrypted envelopes SHALL use `FSPKG001`, authenticate their mode, key id, nonce and optional embedded key, and SHALL encrypt the complete manifest/code/resources ZIP with AES-256-GCM.
#### Scenario: Install portable packages
- **WHEN** the same embedded package is installed on two devices, or an external package is installed using the same separately distributed key file
- **THEN** both devices can install without device binding and only request permissions after authentication succeeds
#### Scenario: Incorrect external key or cancellation
- **WHEN** the key is wrong, missing, malformed, cancelled, or authentication fails
- **THEN** no permission confirmation, installation or execution occurs

### Requirement: Mode-specific authenticated buckets
Each formal plugin SHALL have a separate bucket containing its complete version package, registry, permissions, canonical signer algorithm/public key, KV, enabled state and alarms. Every bucket SHALL follow its package mode; encrypted buckets SHALL reuse the package key. The original envelope containing an embedded raw key SHALL NOT be retained.
#### Scenario: Mixed modes
- **WHEN** plaintext and encrypted plugins are installed together
- **THEN** plaintext data remains plaintext and encrypted data remains encrypted, including each plugin's authorization record

### Requirement: Independent local authentication
An independent local HMAC-SHA256 key SHALL authenticate the global index and bucket state digests. The index SHALL contain only random bucket references, modes, random key references and digests. It SHALL NOT disclose encrypted manifests, grants or logical paths.
#### Scenario: Known package key
- **WHEN** someone uses a known package key to produce valid replacement ciphertext or authorization
- **THEN** the trusted local digest chain rejects the replacement before execution or authorization
#### Scenario: Root or object failure
- **WHEN** the root fails validation
- **THEN** all plugin execution is blocked
- **WHEN** a bucket object is modified, substituted, deleted or unavailable
- **THEN** the affected plugin is stopped without replacing its key, reverting to plaintext or overwriting original data

### Requirement: Platform package keys
The host SHALL import package keys into Android Keystore, Apple Keychain, Windows DPAPI, Linux Secret Service or non-exportable Web Crypto keys stored in IndexedDB version 1. AES storage SHALL expose only package-key import and existing-key lookup; it SHALL NOT generate a local replacement AES key. Restart SHALL reopen stored keys without asking for the external key again.
#### Scenario: Missing key or unavailable backend
- **WHEN** an existing key is missing or its backend cannot be used
- **THEN** affected plugins stop without silently generating a replacement

### Requirement: Atomic complete bucket replacement
Only after verifying the actual package signature and matching the installed signer, and before upgrading, changing encryption keys or switching modes, the host SHALL stop the instance and flush KV. It SHALL construct the complete new bucket before atomically committing its authenticated index, retain old state on failure, and clean unreachable objects/keys only after commit.
#### Scenario: Interrupted commit
- **WHEN** the index replacement fails or the process stops before committing
- **THEN** the old package, grants and KV remain the active committed state

### Requirement: Plain authenticated development
Developer source, builds, hot update caches, registries, KV and pairing data SHALL remain plaintext and SHALL verify trusted digests. Development SHALL NOT read or require a production key file.
#### Scenario: Missing production external key
- **WHEN** a project configured for external encryption starts development without its key file
- **THEN** pairing, hot reload and restoration operate with plaintext development data

### Requirement: Verified access and documented boundary
Startup, resources, KV, pages, file actions, notifications and alarms SHALL verify the authentication chain. Restart SHALL additionally verify the actual stored file collection signature and match its canonical signer to the authenticated installation record; verification caches SHALL bind both the package digest and signer. Missing signer records SHALL be rejected without migration. SDK API numbering SHALL remain unchanged. Documentation SHALL explain that embedded keys can be extracted by package holders and do not provide code secrecy against them. Unavailable platform acceptance SHALL remain explicitly pending.
#### Scenario: Cross-platform verification
- **WHEN** Apple or Windows cannot be exercised on the current OS
- **THEN** the verification record states the missing acceptance without claiming success
