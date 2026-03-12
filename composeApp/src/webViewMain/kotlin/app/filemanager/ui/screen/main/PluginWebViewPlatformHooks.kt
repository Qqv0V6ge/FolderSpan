package app.filemanager.ui.screen.main

import androidx.compose.runtime.Composable
import io.github.kdroidfilter.webview.web.NativeWebView
import io.github.kdroidfilter.webview.web.WebViewFactoryParam
import io.github.kdroidfilter.webview.web.WebViewNavigator
import io.github.kdroidfilter.webview.web.WebViewState

internal expect fun pluginWebViewPlatformBlockingMessage(): String?

internal expect fun shouldUsePluginWebViewStartupTimeoutFallback(): Boolean

@Composable
internal expect fun rememberPluginWebViewFactory(
    guardScript: String,
): ((WebViewFactoryParam) -> NativeWebView)?

@Composable
internal expect fun PluginWebViewPlatformEffects(
    nativeWebView: NativeWebView?,
    state: WebViewState,
    navigator: WebViewNavigator,
    onPlatformReady: () -> Unit,
)
