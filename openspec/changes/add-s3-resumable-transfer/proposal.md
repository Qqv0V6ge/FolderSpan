# Change: Add S3 Resumable Transfer for Ktor Multi-Platform Client

## Why
Large S3 upload/download tasks can be interrupted by unstable networks. The current Ktor S3 client restarts from zero after interruption, causing poor reliability and wasted bandwidth for iOS/JS/Wasm usage paths.

## What Changes
- Add resumable download for Ktor S3 client using HTTP `Range` requests.
- Add resumable multipart upload for Ktor S3 client with local checkpoint state.
- Keep S3 endpoint/path-style/SigV4 behavior unchanged.
- Document resumable transfer behavior and platform constraints.

## Impact
- Affected specs: `s3-network-io`
- Affected code: `shared/src/commonMain/kotlin/app/filemanager/service/network/KtorS3NetworkClient.kt`, `docs/network-protocol-requirements.md`
