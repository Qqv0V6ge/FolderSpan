package app.filemanager.ui.screen.main

import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewBridge
import app.filemanager.ui.screen.main.pluginwebview.page.PluginFileJsBridgeHandler
import app.filemanager.ui.screen.main.pluginwebview.page.PluginPathJsBridgeHandler
import app.filemanager.ui.screen.main.pluginwebview.page.PluginThemeJsBridgeHandler
import app.filemanager.utils.LogKit
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.kdroidfilter.webview.jsbridge.rememberWebViewJsBridge
import io.github.kdroidfilter.webview.web.LoadingState
import io.github.kdroidfilter.webview.web.NativeWebView
import io.github.kdroidfilter.webview.web.WebView
import io.github.kdroidfilter.webview.web.rememberWebViewNavigator
import io.github.kdroidfilter.webview.web.rememberWebViewState
import kotlinx.coroutines.delay

private const val DESKTOP_BACKEND_INIT_TIMEOUT_MILLIS = 6000L

@Composable
@Suppress("UNUSED_PARAMETER")
internal actual fun PluginWebViewPage(
    title: String,
    url: String,
    modifier: Modifier,
) {
    var sessionId by remember(url) { mutableIntStateOf(0) }
    var desktopFallbackMessage by remember(url) { mutableStateOf<String?>(null) }
    val backgroundColor = MaterialTheme.colorScheme.background
    val openExternallyUrl = url.takeUnless(::isLocalFileUrl)

    if (desktopFallbackMessage != null) {
        PluginWebViewDesktopFallback(
            message = desktopFallbackMessage.orEmpty(),
            url = openExternallyUrl,
            modifier = modifier
                .fillMaxSize()
                .background(backgroundColor),
            onRetry = {
                desktopFallbackMessage = null
                sessionId += 1
            },
        )
        return
    }

    key(url, sessionId) {
        PluginWebViewSession(
            url = url,
            modifier = modifier,
            onDesktopBackendFailure = { message -> desktopFallbackMessage = message },
        )
    }
}

@Composable
private fun PluginWebViewSession(
    url: String,
    modifier: Modifier,
    onDesktopBackendFailure: (String) -> Unit,
) {
    val themeBackgroundColor = MaterialTheme.colorScheme.background
    val state = rememberWebViewState(url = url).apply {
        webSettings.backgroundColor = themeBackgroundColor
        webSettings.desktopWebSettings.transparent = false
    }
    val navigator = rememberWebViewNavigator()
    val jsBridge = rememberWebViewJsBridge(navigator)
    val scope = rememberCoroutineScope()
    var nativeWebView by remember { mutableStateOf<NativeWebView?>(null) }
    val handlers = remember(scope) {
        listOf(
            PluginPathJsBridgeHandler(scope),
            PluginFileJsBridgeHandler(scope),
            PluginThemeJsBridgeHandler(scope),
        )
    }

    DisposableEffect(jsBridge, handlers) {
        handlers.forEach(jsBridge::register)
        onDispose {
            handlers.forEach(jsBridge::unregister)
        }
    }

    LaunchedEffect(state.loadingState, state.lastLoadedUrl) {
        if (state.loadingState is LoadingState.Finished) {
            navigator.evaluateJavaScript(PluginWebViewBridge.pluginWebViewBridgeInjectionScript())
        }
    }

    val mainFrameError = state.errorsForCurrentRequest.lastOrNull { it.isFromMainFrame }
    val isContentReady =
        mainFrameError == null &&
                state.loadingState is LoadingState.Finished &&
                state.lastLoadedUrl.isRealPageUrl()

    val loadingText =
        when {
            mainFrameError != null -> null
            isContentReady -> null
            else -> when (val loadingState = state.loadingState) {
                LoadingState.Initializing -> "页面初始化中..."
                is LoadingState.Loading -> "页面加载中 ${loadingState.progress.toLoadingPercent()}%"
                LoadingState.Finished -> "页面准备中..."
            }
        }

    LaunchedEffect(nativeWebView, state.loadingState, url) {
        val webView = nativeWebView ?: return@LaunchedEffect
        if (state.loadingState !is LoadingState.Initializing) return@LaunchedEffect

        delay(DESKTOP_BACKEND_INIT_TIMEOUT_MILLIS)

        if (
            nativeWebView === webView &&
            state.errorsForCurrentRequest.none { it.isFromMainFrame } &&
            state.loadingState is LoadingState.Initializing
        ) {
            val message =
                if (!isLocalFileUrl(url)) {
                    "桌面内嵌页面启动失败，请重试或在浏览器中打开。"
                } else {
                    "桌面内嵌页面启动失败，请重试。"
                }
            LogKit.w(
                "PluginWebView desktop backend init timed out " +
                        "after ${DESKTOP_BACKEND_INIT_TIMEOUT_MILLIS}ms for url=$url"
            )
            onDesktopBackendFailure(message)
        }
    }

    val showStatusPanel = !isContentReady
    val hiddenWebViewSize = 1.dp

    Column(modifier = modifier.fillMaxSize()) {
        if (showStatusPanel) {
            PluginWebViewStatusPanel(
                loadingText = loadingText,
                error = mainFrameError,
                onRetry = navigator::reload,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(themeBackgroundColor)
                    .padding(horizontal = 24.dp, vertical = 24.dp),
            )
        }

        WebView(
            state = state,
            modifier =
                if (showStatusPanel) {
                    Modifier.size(hiddenWebViewSize)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                },
            navigator = navigator,
            webViewJsBridge = jsBridge,
            onCreated = { webView: NativeWebView -> nativeWebView = webView },
            onDispose = { _: NativeWebView -> nativeWebView = null },
        )
    }
}

private fun Float.toLoadingPercent(): Int = (this * 100).toInt().coerceIn(0, 99)

private fun String?.isRealPageUrl(): Boolean = !isNullOrBlank() && this != "about:blank"

private fun isLocalFileUrl(url: String): Boolean = url.startsWith("file://", ignoreCase = true)
