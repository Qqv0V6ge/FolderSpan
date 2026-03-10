package app.filemanager.ui.screen.main

import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewBridge
import app.filemanager.ui.screen.main.pluginwebview.page.PluginFileJsBridgeHandler
import app.filemanager.ui.screen.main.pluginwebview.page.PluginPathJsBridgeHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import io.github.kdroidfilter.webview.jsbridge.rememberWebViewJsBridge
import io.github.kdroidfilter.webview.web.LoadingState
import io.github.kdroidfilter.webview.web.WebView
import io.github.kdroidfilter.webview.web.rememberWebViewNavigator
import io.github.kdroidfilter.webview.web.rememberWebViewState

@Composable
actual fun PluginWebViewPage(
    title: String,
    url: String,
    modifier: Modifier,
) {
    val themeBackgroundColor = MaterialTheme.colorScheme.background
    val state = rememberWebViewState(url = url) {
        backgroundColor = themeBackgroundColor
        desktopWebSettings.transparent = false
    }
    val navigator = rememberWebViewNavigator()
    val jsBridge = rememberWebViewJsBridge(navigator)
    val scope = rememberCoroutineScope()
    val handlers = remember(scope) {
        listOf(
            PluginPathJsBridgeHandler(scope),
            PluginFileJsBridgeHandler(scope),
        )
    }

    DisposableEffect(jsBridge, handlers) {
        handlers.forEach(jsBridge::register)
        onDispose {
            handlers.forEach(jsBridge::unregister)
        }
    }

    LaunchedEffect(state.loadingState) {
        if (state.loadingState is LoadingState.Finished) {
            navigator.evaluateJavaScript(PluginWebViewBridge.pluginWebViewBridgeInjectionScript())
        }
    }

    WebView(
        state = state,
        modifier = modifier,
        navigator = navigator,
        webViewJsBridge = jsBridge,
    )
}
