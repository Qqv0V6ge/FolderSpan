## ADDED Requirements
### Requirement: In-app request notifications
The app SHALL create an in-app notification for each incoming device connect, device share, and link-share request and list it in NotificationScreen as unread. The notification SHALL include metadata for request type, device name, and device id and SHALL support opening the detail view.
 
#### Scenario: Device connect request appears
- **WHEN** a device connection request enters the waiting state
- **THEN** NotificationScreen shows a new unread notification with device metadata and request type

#### Scenario: Open request detail
- **WHEN** the user taps a request notification
- **THEN** the notification detail view opens for that request

### Requirement: In-app request actions
The app SHALL provide action buttons on request notifications that mirror the existing UI for each request type. For device connect and device share requests, actions SHALL include Approve, Reject, Auto-approve, and Auto-reject. For link-share requests, actions SHALL include Allow and Reject. Actions SHALL update the underlying request state and remove the notification.

#### Scenario: Approve device connect request
- **WHEN** the user selects Approve on a device connect notification
- **THEN** the request is approved and the notification is removed

#### Scenario: Auto-reject device share request
- **WHEN** the user selects Auto-reject on a device share notification
- **THEN** the request is permanently rejected and the notification is removed

#### Scenario: Allow link-share request
- **WHEN** the user selects Allow on a link-share notification
- **THEN** the device is authorized and the notification is removed

### Requirement: Request timeout handling
The app SHALL expire request notifications using the same countdown and rejection behavior as existing request banners.

#### Scenario: Request times out
- **WHEN** the request countdown reaches zero without user action
- **THEN** the request is rejected using the banner flow and the notification is removed

### Requirement: System request notifications
The app SHALL use platform-native notification APIs to issue system notifications for device connect, device share, and link-share requests when enabled by the notification factory configuration. System notifications SHALL include Allow and Reject actions where supported by the platform. Tapping a system notification SHALL open NotificationScreen and show the corresponding request detail.

#### Scenario: System notification posted
- **WHEN** a request enters the waiting state
- **THEN** a system notification is posted with Allow and Reject actions

#### Scenario: Open detail from system notification
- **WHEN** the user taps a system notification
- **THEN** NotificationScreen opens and focuses the related request detail

#### Scenario: System notification disabled by factory
- **WHEN** the notification factory disables system notification delivery for a request
- **THEN** only the in-app notification is created and no system notification is posted

### Requirement: Platform-native notification support
The app SHALL initialize platform-native notification handling for all supported platforms in this project so system notifications can be dispatched and clicks/actions are routed to the app where supported. On Linux, the app SHALL use the Freedesktop Notifications DBus API to post notifications with default/approve/reject actions and route `ActionInvoked` callbacks into the app.

#### Scenario: System notification on supported platform
- **WHEN** a request is received on a supported platform with system notifications enabled
- **THEN** the platform-native notification API posts the system notification and routes clicks/actions to the app

#### Scenario: macOS notification click
- **WHEN** a user clicks a macOS system notification for a request
- **THEN** the app receives the request payload and routes to the corresponding NotificationScreen detail

#### Scenario: Linux notification action
- **WHEN** a user selects an action on a Linux system notification for a request
- **THEN** the app receives the action identifier and routes to the corresponding NotificationScreen detail or action handler

### Requirement: Notification factory
The app SHALL provide a notification factory that builds both in-app Notification models and system notification payloads for request events, using a consistent request identifier.

#### Scenario: Factory builds request notification
- **WHEN** a request event is received
- **THEN** the factory produces an in-app notification and a system notification with the same request identifier

### Requirement: Extensible notification types
The notification factory SHALL support non-request notification kinds by accepting a kind identifier and metadata payload, and NotificationScreen SHALL list those notifications using the common layout and detail view.

#### Scenario: New notification kind appears
- **WHEN** a new notification kind is introduced using the factory entry point
- **THEN** the notification appears in NotificationScreen and opens in the existing detail view

### Requirement: Notification documentation
The project SHALL include developer-facing documentation that explains how to add or modify notification types, including factory usage, required metadata, and system notification configuration.

#### Scenario: Developer adds a notification type
- **WHEN** a developer follows the notification documentation
- **THEN** they can add or modify a notification type using the factory without modifying unrelated modules
