package app.filemanager.ui.screen.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewSessionContext
import io.github.kdroidfilter.webview.web.NativeWebView
import io.github.kdroidfilter.webview.web.WebViewFactoryParam
import io.github.kdroidfilter.webview.web.WebViewNavigator
import io.github.kdroidfilter.webview.web.WebViewState

internal actual fun pluginWebViewPlatformBlockingMessage(): String? = null

internal actual fun shouldUsePluginWebViewStartupTimeoutFallback(): Boolean = true

internal actual fun pluginWebViewPlatformLoadInitialUrl(
    navigator: WebViewNavigator,
    nativeWebView: NativeWebView?,
    url: String,
    sessionContext: PluginWebViewSessionContext?,
): Boolean = false

@Composable
internal actual fun rememberPluginWebViewFactory(
    guardScript: String,
): ((WebViewFactoryParam) -> NativeWebView)? = null

@Composable
internal actual fun PluginWebViewPlatformEffects(
    nativeWebView: NativeWebView?,
    state: WebViewState,
    navigator: WebViewNavigator,
    onPlatformReady: () -> Unit,
) {
    LaunchedEffect(nativeWebView) {
        if (nativeWebView != null) {
            onPlatformReady()
        }
    }
}
