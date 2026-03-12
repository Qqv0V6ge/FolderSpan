package app.filemanager.ui.screen.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import io.github.kdroidfilter.webview.web.NativeWebView
import io.github.kdroidfilter.webview.web.WebViewFactoryParam
import io.github.kdroidfilter.webview.web.WebViewNavigator
import io.github.kdroidfilter.webview.web.WebViewState
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.CoreGraphics.CGRectZero
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView

internal actual fun pluginWebViewPlatformBlockingMessage(): String? = null

internal actual fun shouldUsePluginWebViewStartupTimeoutFallback(): Boolean = false

@OptIn(ExperimentalForeignApi::class)
@Composable
internal actual fun rememberPluginWebViewFactory(
    guardScript: String,
): ((WebViewFactoryParam) -> NativeWebView)? {
    return remember(guardScript) {
        { param ->
            param.config.userContentController.addUserScript(
                WKUserScript(
                    source = guardScript,
                    injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                    forMainFrameOnly = false,
                ),
            )
            WKWebView(
                frame = CGRectZero.readValue(),
                configuration = param.config,
            )
        }
    }
}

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
