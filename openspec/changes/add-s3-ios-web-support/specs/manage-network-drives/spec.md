## MODIFIED Requirements
### Requirement: Protocol add screens and persistence toggle
Each FTP/SFTP add screen SHALL collect Network fields (name, host, username, password, pathSeparator).
The WebDav add screen SHALL collect a base URL (scheme + host + optional path), username, password, pathSeparator, an auth type selection (Basic/Digest/Token), an optional token value, token header name and token prefix, and custom header key/value pairs.
The S3 add screen SHALL be available on Android/JVM/iOS/JS/Wasm and collect endpoint (optional), AccessKeyId, SecretAccessKey, SessionToken (optional), bucket, region (optional), and forcePathStyle.
The pathSeparator field SHALL default to "/" and be editable by the user.
The LinkShare add screen SHALL collect a share link, optional password, and an optional name (defaulting to the share link host).
Each add screen SHALL include a "save to database" toggle that defaults to enabled.
Saving with the toggle enabled SHALL persist the entry and add it to NetworkState; saving with the toggle disabled SHALL add it only to NetworkState for the current session.

#### Scenario: Save S3 entry on web
- **WHEN** the user selects S3 on JS/Wasm and completes required fields
- **THEN** the form allows saving/testing the S3 entry
- **AND** the entry is added according to the save toggle
