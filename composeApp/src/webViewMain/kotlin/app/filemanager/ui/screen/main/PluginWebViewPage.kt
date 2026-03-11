package app.filemanager.ui.screen.main

import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewBridge
import app.filemanager.ui.screen.main.pluginwebview.PLUGIN_WEBVIEW_MAIN_FRAME_INTERCEPT_CALLBACK
import app.filemanager.ui.screen.main.pluginwebview.PLUGIN_WEBVIEW_MAIN_FRAME_TEST_URL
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
import io.github.kdroidfilter.webview.request.RequestInterceptor
import io.github.kdroidfilter.webview.request.WebRequest
import io.github.kdroidfilter.webview.request.WebRequestInterceptResult
import io.github.kdroidfilter.webview.web.LoadingState
import io.github.kdroidfilter.webview.web.NativeWebView
import io.github.kdroidfilter.webview.web.WebView
import io.github.kdroidfilter.webview.web.WebViewNavigator
import io.github.kdroidfilter.webview.web.rememberWebViewNavigator
import io.github.kdroidfilter.webview.web.rememberWebViewState
import io.github.kdroidfilter.webview.web.rememberWebViewStateWithHTMLData
import kotlinx.coroutines.delay

private const val DESKTOP_BACKEND_INIT_TIMEOUT_MILLIS = 6000L

@Composable
@Suppress("UNUSED_PARAMETER")
internal actual fun PluginWebViewPage(
    title: String,
    content: PluginWebViewContent,
    modifier: Modifier,
) {
    var sessionId by remember(content) { mutableIntStateOf(0) }
    var desktopFallbackMessage by remember(content) { mutableStateOf<String?>(null) }
    val backgroundColor = MaterialTheme.colorScheme.background
    val openExternallyUrl = content.openExternallyUrlOrNull()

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

    key(content, sessionId) {
        PluginWebViewSession(
            content = content,
            modifier = modifier,
            onDesktopBackendFailure = { message -> desktopFallbackMessage = message },
        )
    }
}

@Composable
private fun PluginWebViewSession(
    content: PluginWebViewContent,
    modifier: Modifier,
    onDesktopBackendFailure: (String) -> Unit,
) {
    val themeBackgroundColor = MaterialTheme.colorScheme.background
    var allowInitialMainFrameNavigation by remember(content) { mutableStateOf(true) }
    val state =
        when (content) {
            is PluginWebViewContent.Url -> rememberWebViewState(url = content.url)
            is PluginWebViewContent.Html -> rememberWebViewStateWithHTMLData(data = content.html)
        }.apply {
            webSettings.backgroundColor = themeBackgroundColor
            webSettings.desktopWebSettings.transparent = false
        }
    val requestInterceptor = remember(content) {
        object : RequestInterceptor {
            override fun onInterceptUrlRequest(
                request: WebRequest,
                navigator: WebViewNavigator,
            ): WebRequestInterceptResult {
                LogKit.w("onInterceptUrlRequest ${request.url}")
                if (!request.isForMainFrame) {
                    return WebRequestInterceptResult.Allow
                }
                if (allowInitialMainFrameNavigation || request.url.isBlank() || request.url == "about:blank") {
                    return WebRequestInterceptResult.Allow
                }
                if (request.url.isPluginWebViewMainFrameTestUrl()) {
                    LogKit.w(
                        "PluginWebView blocked test main-frame request " +
                                "method=${request.method} url=${request.url}"
                    )
                    navigator.reportPluginWebViewMainFrameInterception(request)
                    return WebRequestInterceptResult.Reject
                }
                LogKit.w(
                    "PluginWebView blocked main-frame request " +
                            "method=${request.method} url=${request.url}"
                )
                return WebRequestInterceptResult.Reject
            }
        }
    }
    val navigator = rememberWebViewNavigator(requestInterceptor = requestInterceptor)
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
        if (
            allowInitialMainFrameNavigation &&
            state.loadingState is LoadingState.Finished &&
            content.isDisplayReady(state.lastLoadedUrl)
        ) {
            allowInitialMainFrameNavigation = false
        }
        if (state.loadingState is LoadingState.Finished) {
            navigator.evaluateJavaScript(PluginWebViewBridge.pluginWebViewBridgeInjectionScript())
        }
    }

    val mainFrameError = state.errorsForCurrentRequest.lastOrNull { it.isFromMainFrame }
    val isContentReady =
        mainFrameError == null &&
                state.loadingState is LoadingState.Finished &&
                content.isDisplayReady(state.lastLoadedUrl)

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

    LaunchedEffect(nativeWebView, state.loadingState, content) {
        val webView = nativeWebView ?: return@LaunchedEffect
        if (state.loadingState !is LoadingState.Initializing) return@LaunchedEffect

        delay(DESKTOP_BACKEND_INIT_TIMEOUT_MILLIS)

        if (
            nativeWebView === webView &&
            state.errorsForCurrentRequest.none { it.isFromMainFrame } &&
            state.loadingState is LoadingState.Initializing
        ) {
            val message =
                if (content.openExternallyUrlOrNull() != null) {
                    "桌面内嵌页面启动失败，请重试或在浏览器中打开。"
                } else {
                    "桌面内嵌页面启动失败，请重试。"
                }
            LogKit.w(
                "PluginWebView desktop backend init timed out " +
                        "after ${DESKTOP_BACKEND_INIT_TIMEOUT_MILLIS}ms for content=${content.displayText()}"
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

private fun WebViewNavigator.reportPluginWebViewMainFrameInterception(request: WebRequest) {
    val script =
        """
        if (typeof window.${PLUGIN_WEBVIEW_MAIN_FRAME_INTERCEPT_CALLBACK} === 'function') {
            window.${PLUGIN_WEBVIEW_MAIN_FRAME_INTERCEPT_CALLBACK}({
                url: ${request.url.toJavaScriptStringLiteral()},
                method: ${request.method.toJavaScriptStringLiteral()},
                isForMainFrame: ${request.isForMainFrame},
                isRedirect: ${request.isRedirect},
                reason: ${"Blocked by Kotlin RequestInterceptor".toJavaScriptStringLiteral()}
            });
        }
        """.trimIndent()
    evaluateJavaScript(script)
}

private fun String.isPluginWebViewMainFrameTestUrl(): Boolean {
    if (this == PLUGIN_WEBVIEW_MAIN_FRAME_TEST_URL) {
        return true
    }
    return startsWith("$PLUGIN_WEBVIEW_MAIN_FRAME_TEST_URL?") || startsWith("$PLUGIN_WEBVIEW_MAIN_FRAME_TEST_URL#")
}

private fun String.toJavaScriptStringLiteral(): String {
    val builder = StringBuilder(length + 2)
    builder.append('\'')
    for (character in this) {
        when (character) {
            '\\' -> builder.append("\\\\")
            '\'' -> builder.append("\\'")
            '\n' -> builder.append("\\n")
            '\r' -> builder.append("\\r")
            '\t' -> builder.append("\\t")
            '\b' -> builder.append("\\b")
            '\u000C' -> builder.append("\\f")
            else -> {
                if (character.code < 0x20) {
                    builder.append("\\u").append(character.code.toString(16).padStart(4, '0'))
                } else {
                    builder.append(character)
                }
            }
        }
    }
    builder.append('\'')
    return builder.toString()
}

private fun PluginWebViewContent.isDisplayReady(lastLoadedUrl: String?): Boolean =
    when (this) {
        is PluginWebViewContent.Url -> lastLoadedUrl.isRealPageUrl()
        is PluginWebViewContent.Html -> true
    }

private fun String?.isRealPageUrl(): Boolean = !isNullOrBlank() && this != "about:blank"
