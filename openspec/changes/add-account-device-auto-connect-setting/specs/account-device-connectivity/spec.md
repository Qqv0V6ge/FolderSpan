## Purpose

为用户提供显式选择加入的账号设备在线通道，并在可验证的同账号在线状态和设备身份约束下实现安全、可撤销的自动连接与自动授权。

## ADDED Requirements

### Requirement: Account device channel is strictly opt-in
The system SHALL use the account-device ticket and WebSocket operations only while the local account-device auto connection setting is enabled and a valid signed-in session exists.
The system SHALL NOT request a ticket or open the account-device WebSocket while the setting is disabled or no valid signed-in session exists.

#### Scenario: Feature remains disabled by default
- **WHEN** no account-device auto connection preference has been stored
- **THEN** the system does not request an account-device WebSocket ticket
- **AND** does not open the account-device WebSocket

#### Scenario: Enable while signed in
- **WHEN** the user enables account-device auto connection while a valid signed-in session exists
- **THEN** the system starts the account-device channel without requiring an application restart

#### Scenario: Enable while signed out
- **WHEN** the user enables account-device auto connection without a valid signed-in session
- **THEN** the preference is retained
- **AND** the system does not call either account-device WebSocket operation until a valid session is established

#### Scenario: Disable an active channel
- **WHEN** the user disables account-device auto connection while the channel is active
- **THEN** the system closes the WebSocket
- **AND** stops all account-device reconnect attempts
- **AND** clears all temporary account-device presence and trust state

#### Scenario: Sign out from an active channel
- **WHEN** the active account signs out or its session becomes invalid
- **THEN** the system closes the WebSocket
- **AND** clears all temporary account-device presence and trust state
- **AND** makes no new ticket request until a valid signed-in session exists

### Requirement: Ticket and WebSocket handshake follow the server contract
The system SHALL create a ticket through `userCreateAccountDeviceWebSocketTicket` using the current authenticated device signing context, then consume that ticket through `userAccountDeviceWebSocket` with subprotocol `folderspan.account-devices.v1`.
The system SHALL treat every ticket as single-use and short-lived, SHALL request a new ticket for every new WebSocket attempt, and SHALL NOT log or persist the ticket value.

#### Scenario: Establish the channel
- **WHEN** the setting is enabled, the session is valid, and no account-device channel is active
- **THEN** the system sends the authenticated and device-signed ticket request
- **AND** opens the WebSocket with the returned unexpired ticket and required subprotocol

#### Scenario: Reconnect after disconnection
- **WHEN** an eligible active channel disconnects and a reconnect attempt begins
- **THEN** the system requests a new one-time ticket
- **AND** does not reuse the ticket from the prior attempt

#### Scenario: Ticket expires before upgrade
- **WHEN** the ticket expires or is rejected before the WebSocket upgrade succeeds
- **THEN** the system discards that ticket
- **AND** any later retry obtains a new ticket

#### Scenario: Secret data is excluded from diagnostics
- **WHEN** a ticket request, WebSocket upgrade, or connection fails
- **THEN** diagnostics omit the access token, device signature, and ticket value

### Requirement: Connection lifecycle is resilient and bounded
The system SHALL keep at most one account-device WebSocket active or connecting per local device.
While the feature remains eligible, the system SHALL retry transient ticket or socket failures using bounded exponential backoff with jitter.
The system SHALL stop automatic retries for authentication, device-revocation, or protocol-version failures until the relevant session, registration, setting, or application version changes.

#### Scenario: Repeated transient failure
- **WHEN** ticket creation or the WebSocket connection repeatedly fails with a transient error
- **THEN** the system schedules at most one reconnect sequence
- **AND** increases retry delay up to a bounded maximum

#### Scenario: Authentication is rejected
- **WHEN** the server rejects the account session or registered device identity
- **THEN** the system closes the channel and clears temporary trust state
- **AND** does not continuously retry with the same rejected credentials

#### Scenario: Required subprotocol is rejected
- **WHEN** the server rejects `folderspan.account-devices.v1` or requires an unsupported protocol version
- **THEN** the system exposes a non-secret error state
- **AND** does not continuously reconnect with the unsupported version

#### Scenario: Eligibility changes during connection
- **WHEN** the setting is disabled or the session becomes invalid during ticket creation, upgrade, or backoff
- **THEN** the in-flight attempt is canceled
- **AND** no later result from that attempt activates the channel

### Requirement: Presence state is session-scoped and ordered
After the WebSocket is ready, the system SHALL build account-device presence from the server snapshot and apply subsequent online, update, offline, and revoked events in revision order.
Presence entries SHALL be scoped to the current account session and SHALL include the server-provided registered device identity and transport identity needed for connection validation.
The system SHALL discard stale events and SHALL recover from an event revision gap by replacing local presence from a fresh authoritative snapshot or a new connection.

#### Scenario: Initial snapshot is received
- **WHEN** the server sends the current account-device presence snapshot
- **THEN** the system replaces its temporary registry with that snapshot
- **AND** excludes the local device from remote auto-connection candidates

#### Scenario: Ordered event is received
- **WHEN** an online, update, offline, or revoked event has the next expected revision
- **THEN** the system applies the event exactly once

#### Scenario: Stale event is received
- **WHEN** an event revision is not newer than the last applied revision
- **THEN** the system ignores that event without changing presence state

#### Scenario: Revision gap is detected
- **WHEN** an event revision skips one or more expected revisions
- **THEN** the system stops treating the local registry as authoritative
- **AND** obtains a fresh authoritative presence state before using it for new automatic decisions

#### Scenario: Device is revoked or goes offline
- **WHEN** an account device is reported as revoked or offline
- **THEN** the system removes its temporary online proof
- **AND** cancels pending automatic connection or authorization work for that device

### Requirement: Online account devices can be connected automatically
While the feature is eligible and presence is authoritative, the system SHALL automatically attempt to connect to an online remote account device whose registered identity and advertised transport identity are valid.
The system SHALL NOT auto-connect to the local device, a permanently rejected device, a revoked device, an identity-mismatched endpoint, or a device already connected or being connected.
Account-device auto connection SHALL NOT create or change a permanent per-device auto-connect preference.

#### Scenario: Eligible account device comes online
- **WHEN** an eligible remote device appears in authoritative account presence
- **THEN** the system schedules one automatic connection attempt using its validated transport information

#### Scenario: Device is permanently rejected
- **WHEN** an online account device has a local permanent reject decision
- **THEN** the system does not automatically connect to that device

#### Scenario: Transport identity does not match
- **WHEN** the connection endpoint cannot prove the registered device identity or expected TLS identity from account presence
- **THEN** the system rejects the automatic connection
- **AND** does not downgrade to trust based only on account membership

#### Scenario: Connection is already active
- **WHEN** an online event or refreshed snapshot describes a device that is already connected or being connected
- **THEN** the system does not start a duplicate connection attempt

#### Scenario: Automatic attempt fails
- **WHEN** an automatic connection attempt fails while the device remains eligible and online
- **THEN** the system applies per-device bounded retry backoff
- **AND** leaves manual connection available

### Requirement: Verified account devices can be authorized automatically
While the feature is eligible and presence is authoritative, the system SHALL automatically approve an inbound device connection request only when the requester matches an online registered account device and its transport identity matches the authoritative presence entry.
Permanent rejection SHALL take precedence over account-device auto authorization.
Account-device auto authorization SHALL be temporary and SHALL NOT persist a permanent allow or auto-connect decision.

#### Scenario: Verified account device requests access
- **WHEN** an inbound request identifies an online account device and its registered and transport identities match authoritative presence
- **THEN** the system automatically approves the request using the normal authorization response

#### Scenario: Requester is absent from presence
- **WHEN** an inbound request is not represented by an authoritative online presence entry
- **THEN** the system does not auto-approve it through the account-device feature
- **AND** continues through the existing non-account authorization flow

#### Scenario: Requester identity is mismatched
- **WHEN** the requester's registered device identity or TLS identity differs from its presence entry
- **THEN** the system does not auto-approve the request
- **AND** records a sanitized identity-mismatch reason

#### Scenario: Requester is permanently rejected
- **WHEN** a matching online account device has a local permanent reject decision
- **THEN** the system rejects or defers the request according to that permanent decision
- **AND** does not auto-approve it through account membership

#### Scenario: Presence is withdrawn during authorization
- **WHEN** the requester goes offline, is revoked, the setting is disabled, or the account session ends before authorization completes
- **THEN** the system cancels the temporary account-device authorization decision

### Requirement: Existing connection workflows remain available
The account-device feature SHALL be additive to existing manual connection, manual approval, LAN discovery, and permanent per-device policies.
When account-device eligibility or proof is absent, the system SHALL continue using the existing decision flow without granting additional trust.

#### Scenario: Feature is disabled
- **WHEN** the user connects to or receives a request from a device while account-device auto connection is disabled
- **THEN** the system follows the existing connection and authorization behavior unchanged

#### Scenario: Account channel is temporarily unavailable
- **WHEN** the setting is enabled but authoritative account presence is unavailable
- **THEN** the system does not grant account-based automatic trust
- **AND** manual connection and approval remain available
