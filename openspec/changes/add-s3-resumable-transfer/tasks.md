## 1. Implementation
- [x] 1.1 Add S3 Range-based resumable download in `KtorS3NetworkClient`.
- [x] 1.2 Add S3 multipart resumable upload with local checkpoint persistence in `KtorS3NetworkClient`.
- [x] 1.3 Update network protocol requirements documentation for resumable transfer behavior.

## 2. Validation
- [x] 2.1 Run `./gradlew :shared:compileKotlinJvm`
- [x] 2.2 Run `./gradlew :shared:compileKotlinJs`
- [x] 2.3 Run `./gradlew :shared:compileKotlinWasmJs`
- [x] 2.4 Run `./gradlew :composeApp:compileKotlinJvm`
