# browse-share-network Specification

## Purpose
TBD - created by archiving change add-share-network-disk. Update Purpose after archive.
## Requirements
### Requirement: ShareNetwork disk entry
The system SHALL expose a `ShareNetwork` DiskBase entry that represents a link-share HTTP endpoint and can be selected from the network disk switch list.

#### Scenario: Select ShareNetwork from disk switch
- **WHEN** a ShareNetwork entry is present in `NetworkState` and the user selects it
- **THEN** the current desk is set to that ShareNetwork entry

### Requirement: ShareNetwork list requests
When the current desk is ShareNetwork, the system SHALL request directory listings from the link-share Route server using `X-API-Request: true`, a `pwd` query parameter sourced from `ShareNetwork.password`, and a User-Agent derived from `getSocketDevice()`.
The system SHALL tag returned entries with `FileProtocol.Network` and a stable `protocolId` for the ShareNetwork instance.

#### Scenario: List root directory with credentials
- **WHEN** the user opens the ShareNetwork root path
- **THEN** the client issues a Route-mode HTTP GET with `X-API-Request: true`
- **AND** the request includes `pwd` when `ShareNetwork.password` is not blank
- **AND** the User-Agent is derived from `getSocketDevice()`
- **AND** the returned file entries are labeled as `FileProtocol.Network`

### Requirement: ShareNetwork file download
When a user downloads or opens a file from ShareNetwork, the system SHALL download the file bytes from the link-share Route server using `X-API-Request: true`, optional `pwd`, and User-Agent derived from `getSocketDevice()`.

#### Scenario: Download a ShareNetwork file
- **WHEN** the user triggers a download/open for a ShareNetwork file
- **THEN** the client downloads the file via a Route-mode HTTP GET with `X-API-Request: true`
- **AND** the request includes `pwd` when `ShareNetwork.password` is not blank

### Requirement: Link-share server Disk permissions
The link-share HTTP server SHALL expose only shared files whose source Disk has `DiskMenuPermission.share == true`.

#### Scenario: Shareable Disk files are served
- **WHEN** an authorized link-share request targets a file from a Disk with `share=true`
- **THEN** the server resolves the file through that Disk protocol
- **AND** the server returns listing or download content using the existing link-share response format

#### Scenario: Non-shareable Disk files are rejected
- **WHEN** a link-share authorization snapshot contains a file from a Disk with `share=false`
- **THEN** the file is omitted from link-share listings
- **AND** direct route access to that file is rejected without reading its path as a local file

### Requirement: Link-share browser streamed batch download
The link-share browser page SHALL provide a batch download action that streams the current shared path into a ZIP archive in the browser, using `folder-zip-worker.js` with `fflate.min.js` and a streaming browser save path without buffering the full archive in memory.

#### Scenario: Stream current share path as ZIP
- **GIVEN** the browser has an authorized link-share session
- **AND** the current path contains files or directories
- **WHEN** the user starts streamed batch download
- **THEN** the page recursively requests directory listings using the existing link-share JSON listing contract
- **AND** streams each included file into the ZIP worker under its relative archive path
- **AND** writes ZIP chunks to the browser save stream as they are produced
- **AND** the resulting archive preserves nested directory structure.

#### Scenario: Streamed batch download unavailable
- **GIVEN** the browser cannot use the secure streamed save path, StreamSaver cannot initialize, or the ZIP worker cannot initialize before archive output starts
- **WHEN** the user starts streamed batch download
- **THEN** the page explains that streamed batch download is unavailable
- **AND** keeps the existing script download option available as a fallback.

#### Scenario: Streamed batch download locks the progress dialog
- **GIVEN** a streamed batch download is running
- **WHEN** the user clicks outside the ZIP progress dialog, presses Escape, or uses visible dialog controls
- **THEN** the page keeps the progress dialog open
- **AND** does not expose a cancel action until the download finishes or fails.

### Requirement: Link-share batch downloads preserve share boundaries
Streamed batch downloads SHALL enforce the same link-share authorization, hidden-file visibility, and Disk share permission boundaries as normal link-share browsing and direct file downloads.

#### Scenario: Hidden or unauthorized entries are excluded
- **GIVEN** the active link-share session is not allowed to view hidden files
- **WHEN** the user starts streamed batch download from a shared directory that contains hidden children
- **THEN** hidden children are not listed into the ZIP traversal
- **AND** direct reads for hidden paths are rejected if requested manually.

#### Scenario: Share permission changes during traversal
- **GIVEN** an entry was visible when traversal began
- **AND** the source Disk becomes unavailable or loses link-share permission before that file is read
- **WHEN** the batch download attempts to read the file
- **THEN** the server rejects the read using the existing link-share response semantics
- **AND** the page reports the batch download failure or partial failure without bypassing the permission check.

### Requirement: Link-share custom server compatibility
The link-share browser server SHALL preserve the existing browser and API contract when served by the first-party HTTP server instead of Ktor server engines.

#### Scenario: Browser page and static assets remain compatible
- **GIVEN** a user has an authorized link-share session
- **WHEN** the user opens the shared root or a shared directory in a browser
- **THEN** the server returns the same HTML page contract, static asset routes, content types, security headers, and cache headers required by the current link-share page
- **AND** browser navigation, search, breadcrumbs, script download, and ZIP-download controls continue to work.

#### Scenario: JSON listing remains compatible
- **GIVEN** a ShareNetwork or browser ZIP traversal client sends `X-API-Request: true`
- **WHEN** the client requests the shared root or a shared directory
- **THEN** the server returns the existing JSON listing shape and status-code semantics
- **AND** hidden-file and Disk share permission filtering are applied exactly as normal link-share browsing applies them.

#### Scenario: File download remains compatible
- **GIVEN** an authorized link-share request targets a shared file
- **WHEN** the client downloads the file with or without a valid `Range` header
- **THEN** the server returns the same download headers, content type, byte body, partial-content behavior, and error semantics that existing link-share clients expect.

#### Scenario: Upload remains compatible
- **GIVEN** uploads are enabled for the active link-share session
- **WHEN** the browser calls upload-check or upload routes using the existing query parameters, headers, and request body format
- **THEN** the server accepts, rejects, overwrites, and reports upload results with the same status codes and response bodies as the current link-share upload flow.

### Requirement: Link-share per-device upload authorization
The link-share server SHALL enforce upload permission per authorized device/session, independently from browse and download authorization.

#### Scenario: Authorized device without upload permission checks upload
- **GIVEN** a link-share device has valid browse/download authorization
- **AND** that device does not have upload permission
- **WHEN** the device calls upload-check for a shared path
- **THEN** the server rejects the upload capability check without changing browse/download access

#### Scenario: Authorized device with upload permission uploads
- **GIVEN** a link-share device has valid browse/download authorization
- **AND** that device has upload permission
- **WHEN** the device calls upload-check or upload routes for an allowed shared path
- **THEN** the server accepts the request using the existing upload route contract

#### Scenario: Host revokes one device upload permission
- **GIVEN** two link-share devices are authorized to browse the same share
- **AND** both devices initially have upload permission
- **WHEN** the host revokes upload permission for one device
- **THEN** upload routes for that device are rejected
- **AND** upload routes for the other device continue to use its own upload permission

### Requirement: Link-share upload permission requests
The link-share server SHALL allow an already authorized browse/download device to request upload permission, and the request SHALL be reviewable by the host.

#### Scenario: Device requests upload permission
- **GIVEN** a link-share device has valid browse/download authorization
- **AND** the device does not have upload permission
- **WHEN** the device sends an upload permission request
- **THEN** the server records a pending upload request for that device
- **AND** the host can see the device as requesting upload permission

#### Scenario: Duplicate upload permission request
- **GIVEN** a link-share device already has a pending upload permission request
- **WHEN** the same device sends another upload permission request
- **THEN** the server keeps one pending request for that device
- **AND** the response indicates the request is already pending

#### Scenario: Device requests after upload rejection
- **GIVEN** a link-share device has valid browse/download authorization
- **AND** the host has rejected upload permission for that device
- **WHEN** the device sends an upload permission request
- **THEN** the server does not create a pending upload request
- **AND** the response indicates upload permission was rejected

#### Scenario: Host approves upload request
- **GIVEN** a link-share device has a pending upload permission request
- **WHEN** the host approves the request
- **THEN** the device gains upload permission
- **AND** the pending upload request is cleared

#### Scenario: Host rejects upload request
- **GIVEN** a link-share device has a pending upload permission request
- **WHEN** the host rejects the request
- **THEN** the device remains authorized for browse/download
- **AND** the device does not have upload permission
- **AND** the pending upload request is cleared

### Requirement: 链接分享必须执行真实路径边界校验

链接分享的浏览、单文件下载、批量下载和上传 MUST 将用户选定共享根解析为信任边界，并在每次 IO 前验证请求目标仍位于该根内。共享根之下的符号链接不得作为递归入口；任何经过链接解析到根外的请求 MUST 被拒绝。

#### Scenario: 浏览根内的外部目录链接

- **WHEN** 共享根内存在指向根外目录的符号链接，访客请求浏览该路径
- **THEN** 服务端拒绝进入链接目标
- **AND** 响应不泄露目标目录清单或元数据

#### Scenario: 下载经过链接解析到根外的文件

- **WHEN** 访客请求下载的表面路径在共享根内，但解析后文件位于根外
- **THEN** 服务端在打开文件之前拒绝请求

#### Scenario: 上传目标包含目录链接

- **WHEN** 上传目标的任一父组件是共享根内的目录符号链接
- **THEN** 服务端在创建临时文件或写入内容前拒绝请求
- **AND** 根外目标保持不变

#### Scenario: 批量下载包含链接

- **WHEN** 批量下载选中的目录树包含符号链接
- **THEN** 服务端不会把链接目标的后代加入归档或下载流
- **AND** 批量操作在有限时间和有界遍历状态下结束

