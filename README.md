这是一个面向 Android、iOS、Web、Desktop (JVM) 的 Kotlin 多平台项目。

* [/composeApp](./composeApp/src) 用于存放将在 Compose Multiplatform 应用程序之间共享的代码。
  它包含几个子文件夹：
  - [commonMain](./composeApp/src/commonMain/kotlin) 用于存放所有目标平台通用的代码。
  - 其他文件夹用于存放仅针对文件夹名称所指示平台编译的 Kotlin 代码。
    例如，如果你想在 Kotlin 应用的 iOS 部分使用 Apple 的 CoreCrypto，
    [iosMain](./composeApp/src/iosMain/kotlin) 文件夹将是此类调用的合适位置。
    同样，如果你想编辑 Desktop (JVM) 特定部分，[jvmMain](./composeApp/src/jvmMain/kotlin)
    文件夹是合适的位置。

* [/iosApp](./iosApp/iosApp) 包含 iOS 应用程序。即使你使用 Compose Multiplatform 共享 UI，
  你仍然需要这个 iOS 应用的入口点。这也是你应该为项目添加 SwiftUI 代码的地方。

* [/server](./server) 保留服务端模块目录，用于存放相关文档与配置；当前源码已移除。

* [/shared](./shared/src) 用于存放项目中所有目标平台之间共享的代码。
  最重要的子文件夹是 [commonMain](./shared/src/commonMain/kotlin)。如果需要，你也可以
  在这里的平台特定文件夹中添加代码。

### 构建和运行 Android 应用

要构建和运行 Android 应用的开发版本，请使用 IDE 工具栏中运行小部件的运行配置，或直接从终端构建：
- 在 macOS/Linux 上
  ```shell
  ./gradlew :composeApp:assembleDebug
  ```
- 在 Windows 上
  ```shell
  .\gradlew.bat :composeApp:assembleDebug
  ```

要安装并启动到指定 Android 设备，先通过 `adb devices` 确认设备 ID，然后指定 `ANDROID_SERIAL` 安装，并用 `adb -s` 启动：
- 在 macOS/Linux 上
  ```shell
  ANDROID_SERIAL=1a094bab ./gradlew :composeApp:installDebug && adb -s 1a094bab shell monkey -p app.filemanager 1
  ```
- 在 Windows 上
  ```shell
  set ANDROID_SERIAL=1a094bab && .\gradlew.bat :composeApp:installDebug && adb -s 1a094bab shell monkey -p app.filemanager 1
  ```

### 构建和运行桌面 (JVM) 应用

要构建和运行桌面应用的开发版本，请使用 IDE 工具栏中运行小部件的运行配置，或直接从终端运行：
- 在 macOS/Linux 上
  ```shell
  ./gradlew :composeApp:run
  ```
- 在 Windows 上
  ```shell
  .\gradlew.bat :composeApp:run
  ```

要使用 Compose Hot Reload 运行 JVM 桌面应用：
- 在 macOS/Linux 上
  ```shell
  ./gradlew :composeApp:hotRunJvm
  ```
- 在 Windows 上
  ```shell
  .\gradlew.bat :composeApp:hotRunJvm
  ```

### 构建和运行 Web 应用

要构建和运行 Web 应用的开发版本，请使用 IDE 工具栏中运行小部件的运行配置，或直接从终端运行：
- 对于 Wasm 目标（更快，适用于现代浏览器）：
  - 在 macOS/Linux 上
    ```shell
    ./gradlew :composeApp:wasmJsBrowserDevelopmentRun
    ```
  - 在 Windows 上
    ```shell
    .\gradlew.bat :composeApp:wasmJsBrowserDevelopmentRun
    ```
- 对于 JS 目标（较慢，支持旧版浏览器）：
  - 在 macOS/Linux 上
    ```shell
    ./gradlew :composeApp:jsBrowserDevelopmentRun
    ```
  - 在 Windows 上
    ```shell
    .\gradlew.bat :composeApp:jsBrowserDevelopmentRun
    ```

### 构建和运行 iOS 应用

要构建和运行 iOS 应用的开发版本，请使用 IDE 工具栏中运行小部件的运行配置，或在 Xcode 中打开 [/iosApp](./iosApp) 目录并从那里运行。

---

了解更多关于 [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html)、
[Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform/#compose-multiplatform)、
[Kotlin/Wasm](https://kotl.in/wasm/) 的信息…

我们非常希望在公共 Slack 频道 [#compose-web](https://slack-chats.kotlinlang.org/c/compose-web) 中听到你对 Compose/Web 和 Kotlin/Wasm 的反馈。
如果你遇到任何问题，请在 [YouTrack](https://youtrack.jetbrains.com/newIssue?project=CMP) 上报告。
