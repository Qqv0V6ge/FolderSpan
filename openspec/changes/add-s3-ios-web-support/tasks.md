## 1. Implementation
- [x] 1.1 Add a non-JVM S3 client implementation (Ktor + SigV4) supporting list/download/upload/rename/delete/create folder/create file.
- [x] 1.2 Wire iOS/JS/Wasm `NetworkClientFactory` to create the S3 client.
- [x] 1.3 Update network add-screen platform support logic to enable S3 on iOS/JS/Wasm.
- [x] 1.4 Update protocol requirements documentation for iOS/JS/Wasm S3 support.

## 2. Validation
- [x] 2.1 Run `./gradlew :shared:compileKotlinJvm`
- [x] 2.2 Run `./gradlew :shared:compileKotlinJs`
- [x] 2.3 Run `./gradlew :shared:compileKotlinWasmJs`
- [x] 2.4 Run `./gradlew :composeApp:compileKotlinJvm`
