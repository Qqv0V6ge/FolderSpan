## 1. Implementation
- [x] 1.1 Route JVM/Android S3 factory creation to `KtorS3NetworkClient`.
- [x] 1.2 Remove `aws-sdk-kotlin:s3` dependencies and obsolete JVM/Android S3 client files.
- [x] 1.3 Update protocol requirements document for Ktor-only S3 implementation.

## 2. Validation
- [x] 2.1 Run `./gradlew :shared:compileKotlinJvm`
- [x] 2.2 Run `./gradlew :shared:compileKotlinJs`
- [x] 2.3 Run `./gradlew :shared:compileKotlinWasmJs`
- [x] 2.4 Run `./gradlew :composeApp:compileKotlinJvm`
