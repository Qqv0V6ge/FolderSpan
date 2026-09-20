# store-web-inmemory-files Specification

## Purpose
TBD - created by archiving change add-web-inmemory-uploads. Update Purpose after archive.
## Requirements
### Requirement: Web drag-and-drop uploads stored in memory
Standalone JS/Wasm builds that are not attached to a headless runtime SHALL accept document-level drag-and-drop of files and folders and store them in an in-memory file tree without uploading to a server or writing to disk. Dropped items SHALL be written under the current directory path, defaulting to `/` when no directory is selected, SHALL overwrite existing entries with the same name, and SHALL record file sizes without reading file content. Attached Web SHALL NOT write dropped items into the browser in-memory tree as the host Local desk.

#### Scenario: Drop into root when no directory selected
- **WHEN** a standalone Web user drops files while no directory is selected
- **THEN** the files are stored under `/`
- **AND** the file list refresh shows the dropped items

#### Scenario: Drop into current directory
- **WHEN** a standalone Web user navigates into `/docs`
- **AND** drops files or folders
- **THEN** the items are stored under `/docs`
- **AND** the file list refresh shows the dropped items in `/docs`

#### Scenario: Folder structure preserved
- **WHEN** a standalone Web user drops a folder containing nested files
- **THEN** the in-memory tree preserves the folder structure under the target path

#### Scenario: Name collision overwrites
- **WHEN** a standalone dropped item has the same name as an existing entry in the target path
- **THEN** the existing entry is overwritten by the dropped item

### Requirement: Web PathUtils reads from in-memory uploads
Standalone JS/Wasm PathUtils SHALL read from the in-memory upload tree for directory listing, traversal, existence checks, and directory create/delete operations. Attached Web SHALL NOT use PathUtils in-memory listing as the source of truth for the host Local desk.

#### Scenario: List directory from memory
- **WHEN** standalone PathUtils lists `/docs`
- **THEN** it returns the in-memory children stored under `/docs`

#### Scenario: Traverse directory from memory
- **WHEN** standalone PathUtils traverses `/`
- **THEN** it emits the in-memory directory contents for each directory in the tree

### Requirement: Attached Web Local is the runtime host filesystem
When Compose Web is attached to a headless runtime, the Local desk SHALL list, create, rename, delete, and read paths on the runtime host using that host's path separator, roots, home, and cache paths. The browser in-memory tree SHALL NOT be shown as Local in attached mode.

#### Scenario: Attached Local lists host roots
- **WHEN** a logged-in attached user opens the Local desk
- **THEN** the listing shows the runtime host roots
- **AND** it does not show only the in-memory `/` tree

#### Scenario: Attached Local uses host separators
- **WHEN** the runtime host is Windows
- **AND** an attached user lists a Local path
- **THEN** child paths use the host path separator
- **AND** they are not forced to POSIX `/` solely because the renderer is JS or Wasm

### Requirement: Attached drag-and-drop uploads to the runtime
When Compose Web is attached to a headless runtime, document-level drag-and-drop of files and folders onto the Local desk SHALL upload those items to the current Local directory on the runtime host, preserving relative folder structure, and SHALL overwrite same-name entries at the target. Dropped items SHALL NOT remain only in browser memory.

#### Scenario: Drop uploads into the current host directory
- **WHEN** an attached user is browsing a Local directory on the runtime
- **AND** drops files or folders onto the page
- **THEN** the items appear in that host directory after the upload completes
- **AND** a standalone in-memory tree is not used as Local

#### Scenario: Attached drop overwrite
- **WHEN** an attached user drops a file whose name already exists in the current host directory
- **THEN** the host file at that name is replaced by the uploaded bytes
