## Context
Device connect/share requests are shown as banners, and link-share requests are managed in share screens. NotificationScreen already renders in-app notifications, but request events are not persisted there and no system notifications exist.

## Goals / Non-Goals
- Goals:
  - Provide in-app notifications for device connect/share and link-share requests with details and actions.
  - Deliver system notifications with Allow/Reject actions using platform-native notification APIs across supported platforms, with factory-controlled dispatch.
  - Centralize request notification creation in a reusable factory.
  - Keep the factory extensible for future notification kinds through a common entry point and metadata.
  - Provide concise developer documentation for adding/modifying notification types and factory settings.
  - Match request timeout behavior with existing banners.
- Non-Goals:
  - Persist notifications to disk or sync across devices.
  - Redesign NotificationScreen layout or add preferences UI.
  - Introduce new request types beyond the three specified.

## Decisions
- Introduce a NotificationFactory that creates both in-app Notification models and system notification payloads using a stable request identifier (request type + device id).
- Create notifications when a request enters the WAITING state and remove them when handled or timed out, keeping NotificationState as the in-app source of truth.
- System notification taps deep link into NotificationScreen and open the detail view for the matching request identifier; actions invoke the same handlers as in-app buttons.
- On JVM, use KNotify to post system notifications and route click/action callbacks where supported (macOS requires .app bundle).

## Alternatives considered
- Create notifications directly inside Banner and LinkShare UI components: rejected due to duplicated logic and limited reuse.
- Use KMPNotifier 1.6.1 for cross-platform notifications: rejected because action buttons and click handling need platform-native support.

## Risks / Trade-offs
- System notification behavior varies by platform; non-supported targets may require a no-op implementation.
- KNotify support varies by OS; macOS requires .app bundle and otherwise falls back to in-app notifications only.
- Concurrent updates between banners, request state maps, and notifications require careful ordering to avoid stale UI.

## Migration Plan
- Add dependency and factory first, then wire request sources, then update NotificationScreen and system notification routing, then integrate KNotify for JVM notifications.
- No data migration required.

## Open Questions
- None.
