# Change: Add Plugin WebView Network Guard

## Why
插件 WebView 目前可以加载本地页面，但没有统一的跨平台外部网络拦截。插件页一旦包含外链资源或主动发起请求，就可能绕过宿主的安全边界。

## What Changes
- 为 `PluginWebView` 增加默认拒绝外部请求的统一 URL 判定策略
- 在 Android、iOS、Desktop 接入启动前网络封锁脚本
- Android 补充原生子资源请求拦截
- 预留 `PluginWebViewManifest.hostPermissions` 白名单接线 `TODO`

## Impact
- Affected specs: `plugin-webview-network-guard`
- Affected code: `composeApp/src/commonMain/.../pluginwebview/`, `composeApp/src/webViewMain/.../PluginWebViewPage.kt`, `composeApp/src/androidMain/...`, `composeApp/src/iosMain/...`, `composeApp/src/jvmMain/...`
