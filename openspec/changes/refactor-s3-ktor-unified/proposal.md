# Change: Refactor S3 Client to Unified Ktor Implementation

## Why
The project currently keeps two S3 implementations: JVM/Android on `aws-sdk-kotlin:s3` and non-JVM on Ktor SigV4. This increases maintenance cost and introduces behavior drift across platforms.

## What Changes
- Unify S3 client implementation across all platforms to `KtorS3NetworkClient`.
- Remove `aws-sdk-kotlin:s3` from build dependencies.
- Remove JVM/Android dedicated `S3NetworkClient` source files.
- Update documentation to reflect Ktor-only S3 implementation.

## Impact
- Affected specs: `s3-network-io`
- Affected code: `shared/build.gradle.kts`, `shared/src/*Main/kotlin/.../NetworkClientFactory.*.kt`, `shared/src/commonMain/kotlin/.../KtorS3NetworkClient.kt`, docs
