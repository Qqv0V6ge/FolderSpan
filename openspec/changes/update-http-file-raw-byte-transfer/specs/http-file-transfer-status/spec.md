## MODIFIED Requirements
### Requirement: HTTP file byte routes SHALL expose transfer status headers
The system SHALL include transfer tuning status headers on HTTP responses for `/api/files/write-bytes`, `/api/files/read-bytes`, `/api/files/append-content`, and `/api/share/read-bytes`. `/api/files/read-bytes` and `/api/share/read-bytes` SHALL return encrypted framed `application/octet-stream` bodies on successful byte reads; `/api/files/write-bytes` SHALL accept encrypted framed `application/octet-stream` request bodies with encrypted protobuf metadata in `X-FileManager-Write-Bytes-Request`; encrypted file byte streams SHALL use bounded plaintext frames no larger than 4MB; failure responses SHALL remain protobuf failures.

#### Scenario: Successful byte read response includes status
- **WHEN** `/api/files/read-bytes` or `/api/share/read-bytes` returns a file range successfully
- **THEN** the response body is an encrypted frame stream whose decrypted plaintext bytes equal the requested range
- **AND** each non-empty decrypted plaintext frame is no larger than 4MB
- **AND** the response includes `X-FileManager-Encrypted-Stream: v1`, `X-FileManager-Plain-Content-Length`, `Cache-Control: no-cache`, and `X-FileManager-Transfer-*` headers with recommended chunk size, recommended parallel requests, maximum limits, active request count, busy flag, retry delay, and sample time.

#### Scenario: Successful byte write request includes metadata header
- **WHEN** a client writes a file range through `/api/files/write-bytes`
- **THEN** the request body is an encrypted frame stream whose decrypted plaintext bytes equal the declared block length
- **AND** the request includes `X-FileManager-Write-Bytes-Request` containing `Base64(CryptoProtoBuf.encode(WriteBytesStreamRequest))`
- **AND** the request includes `X-FileManager-Encrypted-Stream: v1` and `X-FileManager-Plain-Content-Length`
- **AND** the response includes `X-FileManager-Transfer-*` headers while preserving the existing boolean protobuf success body.

#### Scenario: Failure remains protobuf decodable
- **WHEN** a selected byte route rejects authentication, permission, parameters, or range length
- **THEN** the response uses the existing protobuf failure envelope so HTTP clients can decode it with `readHttpResponseException()`.

### Requirement: HTTP file clients SHALL adapt later requests from transfer status
The HTTP file clients SHALL parse transfer status headers when present and use the latest valid values to tune later chunk requests.

#### Scenario: Valid status tunes later chunks
- **WHEN** a client receives valid transfer status headers
- **THEN** later HTTP chunk scheduling uses the recommended chunk size and parallel request count within safe local limits
- **AND** a busy response with a retry delay postpones scheduling only subsequent chunks.

#### Scenario: Missing or invalid status falls back safely
- **WHEN** transfer status headers are missing or invalid
- **THEN** the client uses the existing fixed defaults for chunk size and concurrency.

### Requirement: Device HTTP business parameters SHALL be encrypted in request bodies
The system SHALL put device HTTP API and device-to-device Share API business parameters in encrypted protobuf request bodies instead of URL path or query strings. Parameterless business requests SHALL still include an encrypted protobuf empty request body, and responses SHALL remain encrypted protobuf bodies unless the endpoint explicitly uses the encrypted framed octet-stream file data plane.

#### Scenario: Bookmark operations avoid URL parameters
- **WHEN** the HTTP bookmark client lists, updates, or deletes bookmarks
- **THEN** it sends a POST request whose encrypted protobuf body contains either `EmptyRequest`, `UpdateBookmarkRequest`, or `DeleteBookmarkRequest`
- **AND** the server reads the bookmark id only from the decrypted request body, not from URL path or query parameters.

#### Scenario: Parameterless path and share operations include encrypted body
- **WHEN** the HTTP path client requests root paths or the Share client disconnects
- **THEN** the request includes `CryptoProtoBuf.encode(EmptyRequest)` as the body
- **AND** the server rejects malformed or missing encrypted protobuf request bodies through the existing protobuf failure path.
