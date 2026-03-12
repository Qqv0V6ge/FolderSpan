## Context
`PluginWebView` 在仓库中只对 `Android / iOS / JVM Desktop` 提供嵌入式 WebView。现有 `composewebview` 封装对 Android 与 iOS 提供主框架导航回调，对 Desktop 只暴露导航监听，无法在 Kotlin 层统一拿到所有子资源请求。

## Decision
- 统一采用“两层防线”：
  - Kotlin URL 判定：负责主框架导航与 Android 子资源请求的统一拒绝策略
  - 启动前脚本：负责在页面 JavaScript 执行前封锁主动联网入口，并注入 CSP 限制静态外链
- Android 使用 `androidx.webkit` document-start 注入，避免页面内联脚本在守卫脚本前抢跑
- iOS 使用 `WKUserScript(atDocumentStart)`，Desktop 使用 `wry` init script
- 白名单本次不实现，只在 Kotlin 策略入口保留 `TODO`

## Consequences
- Android 可以同时覆盖主框架导航、子资源请求和 JS 主动联网
- iOS 与 Desktop 对子资源联网主要依赖启动前脚本与 CSP，而不是 Kotlin 子资源回调
- 若 Android WebView 不支持 document-start 注入，则 fail-closed，不加载插件页
