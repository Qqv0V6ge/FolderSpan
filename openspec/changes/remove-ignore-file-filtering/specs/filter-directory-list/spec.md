## REMOVED Requirements

### Requirement: Served ignore enforcement
**Reason**: Ignore files should remain a local browsing and visual-marking preference, not a remote-serving access-control mechanism. Device/share serving already has its own authorization rules.

**Migration**: Remove ignore-based filtering and direct-access denial from device/share serving paths. Remote clients should receive ignored entries and access ignored paths whenever the normal device/share permissions allow them.
