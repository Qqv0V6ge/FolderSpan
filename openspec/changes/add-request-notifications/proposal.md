# Change: Add request notifications and notification factory

## Why
Request prompts currently surface as banners or inside share views and can be missed. We need persistent in-app and system notifications for device connect, device share, and link-share requests, plus a factory to standardize creation and deep linking.

## What Changes
- Add in-app notifications for device connect/share/link-share requests in NotificationScreen with detail view and action buttons.
- Add system notifications for these requests using platform-native notification APIs with Allow/Reject actions and deep links to notification detail, configurable by the notification factory.
- Add a macOS native notification helper to deliver notifications and relay click/action callbacks to the JVM app.
- Add Linux Freedesktop (DBus) notification support with click and action callbacks for supported desktop environments.
- Add a notification factory to build request notifications consistently for reuse.
- Keep the notification factory extensible for future notification kinds with metadata-driven creation.
- Add developer documentation for adding or modifying notification types and factory configuration.
- Match request timeout behavior to the existing banner flow.

## Impact
- Affected specs: request-notifications (new)
- Affected code: NotificationScreen, NotificationState, request handlers (device connect/share and link-share), notification routing, build dependencies, JVM notification helpers
