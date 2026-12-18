## MODIFIED Requirements

### Requirement: Approval-gated WebRTC device connect
The system SHALL require an explicit connect approval step before establishing a QUIC peer connection and Device Session for device access. An approval SHALL authorize only the corresponding peer connection attempt, and no offer or Device Session business traffic SHALL start before approval.

#### Scenario: Initiator requests WebRTC device connect
- **WHEN** a joined room member chooses to connect to another room member over QUIC
- **THEN** the initiator sends a QUIC connect request instead of creating an offer immediately
- **AND** no QUIC negotiation or Device Session is created until the target approves

#### Scenario: Target approves request
- **WHEN** the target device approves a pending QUIC connect request
- **THEN** the initiator receives an approval response bound to that connection attempt
- **AND** the initiator may begin the authenticated ICE parameter exchange and subsequent Device Session setup

#### Scenario: Target rejects request
- **WHEN** the target device rejects a pending QUIC connect request
- **THEN** the initiator receives a rejection response
- **AND** the QUIC device stays disconnected without creating a Device Session

### Requirement: WebRTC connect requests reuse device approval notifications
The system SHALL reuse the existing device-connect notification flow for QUIC connect requests on the target side.

#### Scenario: Manual approval required
- **WHEN** a QUIC connect request reaches a target device that is not configured for auto-approval
- **THEN** the target device enters the existing `WAITING` device-connect state
- **AND** the system emits the existing device-connect notification

#### Scenario: Auto-approval enabled
- **WHEN** the target device is configured to auto-approve device connections
- **THEN** the QUIC connect request is approved without entering manual review
- **AND** the initiator can continue with peer connection setup

#### Scenario: Request times out
- **WHEN** a pending QUIC connect request is not approved before timeout
- **THEN** the request is rejected
- **AND** both sides clear the pending approval state

### Requirement: WebRTC device RPC SHALL use Device Session envelopes
QUIC device RPC SHALL use the same Device Session request, response, stream, error and lifecycle contracts as a TLS Session. The system SHALL NOT maintain a parallel QUIC-specific business RPC dispatcher after Session establishment.

#### Scenario: Exchange a device RPC
- **WHEN** a peer invokes a device operation over an established QUIC connection
- **THEN** the operation is encoded and dispatched through the Device Session protocol
- **AND** the result semantics match the same operation over TLS Session

#### Scenario: Session is not established
- **WHEN** a peer attempts a business RPC before the QUIC-backed Device Session is ready
- **THEN** the operation fails without reaching a device handler
