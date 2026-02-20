# Change: Add S3 support for iOS and Web targets

## Why
S3 has been implemented for Android/JVM only. iOS, JS, and Wasm currently show S3 as unsupported, which blocks a consistent multi-platform network experience.

## What Changes
- Add an S3 network client implementation for non-JVM targets (iOS/JS/Wasm) based on Ktor + SigV4 signing.
- Wire `NetworkClientFactory` on iOS/JS/Wasm to return the S3 client.
- Update network add-screen platform gating so S3 is selectable on iOS/JS/Wasm.
- Update protocol requirements documentation for new platform support and implementation notes.

## Impact
- Affected specs: `manage-network-drives`, new `s3-network-io`
- Affected code:
  - `shared/src/commonMain/kotlin/app/filemanager/service/network`
  - `shared/src/{iosMain,jsMain,wasmJsMain}/kotlin/app/filemanager/service/network`
  - `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/network`
  - `docs/network-protocol-requirements.md`
