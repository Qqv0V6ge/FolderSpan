# plugin-webview-network-guard Specification

## Purpose
TBD - created by archiving change add-plugin-webview-network-guard. Update Purpose after archive.
## Requirements
### Requirement: Plugin WebView MUST Reject External Network Requests By Default
The system SHALL block external network requests from Plugin WebView pages unless the request matches an explicit `host_permissions` URL prefix declared by the plugin manifest and granted by the host.

#### Scenario: Local plugin page loads successfully
- **WHEN** the plugin page URL uses an allowed local scheme such as `file:`, `about:`, `data:`, or `blob:`
- **THEN** the WebView SHALL allow the page or resource to load

#### Scenario: External navigation is blocked without permission
- **WHEN** a Plugin WebView tries to navigate to an external URL that does not match any granted `host_permissions` prefix
- **THEN** the system SHALL reject the request before the external resource is loaded

#### Scenario: Explicit host permission prefix is allowed
- **WHEN** the plugin manifest grants a `host_permissions` prefix such as `http://test.com/test/`
- **AND** the request URL starts with that normalized prefix
- **THEN** the system SHALL allow that external request

#### Scenario: Script-level network APIs respect granted host permissions
- **WHEN** JavaScript in the Plugin WebView calls `fetch`, `XMLHttpRequest`, `WebSocket`, `EventSource`, `sendBeacon`, or equivalent loaders
- **THEN** the injected guard SHALL block requests that do not match a granted `host_permissions` prefix
- **AND** allow requests that do match one

