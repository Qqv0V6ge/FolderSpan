# plugin-webview-network-guard Specification

## Purpose
TBD - created by archiving change add-plugin-webview-network-guard. Update Purpose after archive.
## Requirements
### Requirement: Plugin WebView MUST Reject External Network Requests By Default
The system SHALL block external network requests from Plugin WebView pages unless a future allowlist explicitly permits them.

#### Scenario: Local plugin page loads successfully
- **WHEN** the plugin page URL uses an allowed local scheme such as `file:`, `about:`, `data:`, or `blob:`
- **THEN** the WebView SHALL allow the page or resource to load

#### Scenario: External navigation is blocked
- **WHEN** a Plugin WebView tries to navigate to an `http:`, `https:`, `ws:`, `wss:`, or `ftp:` URL
- **THEN** the system SHALL reject the request before the external resource is loaded

#### Scenario: Script-level network APIs are blocked
- **WHEN** JavaScript in the Plugin WebView calls `fetch`, `XMLHttpRequest`, `WebSocket`, `EventSource`, `sendBeacon`, or equivalent external resource loaders
- **THEN** the injected guard SHALL prevent the external request from being sent

#### Scenario: Allowlist is not yet implemented
- **WHEN** the request targets an external host that would eventually be eligible for `host_permissions`
- **THEN** the current implementation SHALL still reject the request and leave the allowlist path as a TODO

