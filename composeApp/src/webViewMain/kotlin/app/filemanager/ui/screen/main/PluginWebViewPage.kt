package app.filemanager.ui.screen.main

import app.filemanager.PlatformType
import app.filemanager.data.main.device.DeviceType
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewBridge
import app.filemanager.ui.screen.main.pluginwebview.PLUGIN_WEBVIEW_NETWORK_GUARD_MARKER
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewRequestPolicy
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewSessionContext
import app.filemanager.ui.screen.main.pluginwebview.buildPluginWebViewNetworkGuardScript
import app.filemanager.ui.screen.main.pluginwebview.resolveInlinePluginHtml
import app.filemanager.ui.screen.main.pluginwebview.page.PluginNetworkGuardLogJsBridgeHandler
import app.filemanager.ui.screen.main.pluginwebview.page.PluginDeviceJsBridgeHandler
import app.filemanager.ui.screen.main.pluginwebview.page.PluginFileJsBridgeHandler
import app.filemanager.ui.screen.main.pluginwebview.page.PluginPathJsBridgeHandler
import app.filemanager.ui.screen.main.pluginwebview.page.PluginPreferencesJsBridgeHandler
import app.filemanager.ui.screen.main.pluginwebview.page.PluginRuntimeLogJsBridgeHandler
import app.filemanager.ui.screen.main.pluginwebview.page.PluginThemeJsBridgeHandler
import app.filemanager.ui.state.main.ToolboxPluginState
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
import io.github.kdroidfilter.webview.web.WebContent
import io.github.kdroidfilter.webview.web.WebView
import io.github.kdroidfilter.webview.web.WebViewNavigator
import io.github.kdroidfilter.webview.web.WebViewState
import io.github.kdroidfilter.webview.web.rememberWebViewNavigator
import kotlinx.coroutines.delay
import org.koin.compose.koinInject

private const val DESKTOP_BACKEND_INIT_TIMEOUT_MILLIS = 6000L

private class PluginWebViewNavigationInterceptor(
    private val sessionContext: PluginWebViewSessionContext?,
    private val pluginState: ToolboxPluginState,
) : RequestInterceptor {
    override fun onInterceptUrlRequest(
        request: WebRequest,
        navigator: WebViewNavigator,
    ): WebRequestInterceptResult {
        val allowedPrefixes = sessionContext?.grantedUrlPrefixes.orEmpty()
        val pluginLabel = sessionContext?.pluginId ?: "standalone"
        return if (PluginWebViewRequestPolicy.isAllowed(request.url, allowedPrefixes)) {
            WebRequestInterceptResult.Allow
        } else {
            sessionContext
                ?.findOptionalUrlPermission(request.url)
                ?.let { permission -> pluginState.enqueueOptionalPermissionPrompt(sessionContext, permission) }
            LogKit.w(
                "Plugin WebView 已拦截外部请求: plugin=$pluginLabel " +
                    "kind=native:${request.method}:${if (request.isForMainFrame) "main-frame" else "sub-resource"}, " +
                    "target=${request.url}"
            )
            WebRequestInterceptResult.Reject
        }
    }
}

@Composable
@Suppress("UNUSED_PARAMETER")
internal actual fun PluginWebViewPage(
    title: String,
    url: String,
    sessionContext: PluginWebViewSessionContext?,
    modifier: Modifier,
) {
    var sessionId by remember(url) { mutableIntStateOf(0) }
    var fallbackMessage by remember(url) { mutableStateOf<String?>(null) }
    val backgroundColor = MaterialTheme.colorScheme.background
    val openExternallyUrl = url.takeUnless(::isLocalFileUrl)
    val platformBlockingMessage = remember { pluginWebViewPlatformBlockingMessage() }
    val pluginLabel = remember(sessionContext) { sessionContext?.pluginId ?: "standalone" }

    if (fallbackMessage != null || platformBlockingMessage != null) {
        LogKit.w(
            "Plugin WebView 使用降级页: plugin=$pluginLabel url=$url " +
                "reason=${fallbackMessage ?: platformBlockingMessage.orEmpty()}"
        )
        PluginWebViewDesktopFallback(
            message = fallbackMessage ?: platformBlockingMessage.orEmpty(),
            url = openExternallyUrl,
            modifier = modifier
                .fillMaxSize()
                .background(backgroundColor),
            showRetry = platformBlockingMessage == null,
            onRetry = {
                if (platformBlockingMessage == null) {
                    fallbackMessage = null
                    sessionId += 1
                }
            },
        )
        return
    }

    key(url, sessionId) {
        PluginWebViewSession(
            url = url,
            sessionContext = sessionContext,
            modifier = modifier,
            onPlatformFailure = { message -> fallbackMessage = message },
        )
    }
}

@Composable
private fun PluginWebViewSession(
    url: String,
    sessionContext: PluginWebViewSessionContext?,
    modifier: Modifier,
    onPlatformFailure: (String) -> Unit,
) {
    val pluginState = koinInject<ToolboxPluginState>()
    val themeBackgroundColor = MaterialTheme.colorScheme.background
    val grantedUrlPrefixes = sessionContext?.grantedUrlPrefixes.orEmpty()
    val pluginLabel = remember(sessionContext) { sessionContext?.pluginId ?: "standalone" }
    val inlineHtml = remember(url) {
        if (PlatformType == DeviceType.JVM) {
            resolveInlinePluginHtml(url)
        } else {
            null
        }
    }
    val isJvmInlineHtmlMode = inlineHtml != null
    val bridgeEnabled = true
    val startupScriptEnabled = bridgeEnabled && !isJvmInlineHtmlMode
    val guardScript = remember(grantedUrlPrefixes, startupScriptEnabled) {
        if (startupScriptEnabled) buildPluginWebViewNetworkGuardScript(grantedUrlPrefixes) else ""
    }
    val runtimeGuardScript = remember(grantedUrlPrefixes, bridgeEnabled) {
        if (bridgeEnabled) buildPluginWebViewNetworkGuardScript(grantedUrlPrefixes) else ""
    }
    val state = remember { WebViewState(WebContent.NavigatorOnly) }.apply {
        webSettings.backgroundColor = themeBackgroundColor
        webSettings.desktopWebSettings.transparent = false
        webSettings.allowUniversalAccessFromFileURLs = false
        webSettings.desktopWebSettings.initScript = if (startupScriptEnabled) {
            mergeDesktopInitScript(
                existing = webSettings.desktopWebSettings.initScript,
                guardScript = guardScript,
            )
        } else {
            webSettings.desktopWebSettings.initScript
        }
    }
    val requestInterceptor = remember(sessionContext, pluginState) {
        PluginWebViewNavigationInterceptor(sessionContext, pluginState)
    }
    val navigator = rememberWebViewNavigator(requestInterceptor = requestInterceptor)
    val jsBridge = if (bridgeEnabled) rememberWebViewJsBridge(navigator) else null
    val scope = rememberCoroutineScope()
    var nativeWebView by remember { mutableStateOf<NativeWebView?>(null) }
    var isPlatformReady by remember { mutableStateOf(false) }
    var hasLoadedInitialUrl by remember { mutableStateOf(false) }
    val platformFactory = rememberPluginWebViewFactory(guardScript)
    val handlers = remember(scope, sessionContext, bridgeEnabled) {
        if (!bridgeEnabled) {
            emptyList()
        } else {
            listOf(
                PluginNetworkGuardLogJsBridgeHandler(),
                PluginRuntimeLogJsBridgeHandler(),
                PluginDeviceJsBridgeHandler(scope),
                PluginPathJsBridgeHandler(scope, sessionContext),
                PluginFileJsBridgeHandler(scope, sessionContext),
                PluginPreferencesJsBridgeHandler(scope, sessionContext),
                PluginThemeJsBridgeHandler(scope),
            )
        }
    }
    if (bridgeEnabled && jsBridge != null) {
        DisposableEffect(jsBridge, handlers) {
            handlers.forEach(jsBridge::register)
            onDispose {
                handlers.forEach(jsBridge::unregister)
            }
        }
    }

    LaunchedEffect(isPlatformReady, url) {
        if (!isPlatformReady || hasLoadedInitialUrl) return@LaunchedEffect
        hasLoadedInitialUrl = true
        LogKit.i("Plugin WebView 开始加载: plugin=$pluginLabel url=$url")
        if (inlineHtml != null) {
            navigator.loadHtml(inlineHtml)
        } else if (pluginWebViewPlatformLoadInitialUrl(navigator, nativeWebView, url, sessionContext)) {
            Unit
        } else {
            navigator.loadUrl(url)
        }
    }

    LaunchedEffect(state.loadingState, state.lastLoadedUrl, bridgeEnabled, inlineHtml) {
        if (state.loadingState is LoadingState.Finished && (state.lastLoadedUrl.isRealPageUrl() || inlineHtml != null)) {
            LogKit.i("Plugin WebView 页面加载完成: plugin=$pluginLabel loadedUrl=${state.lastLoadedUrl}")
            if (inlineHtml != null) {
                navigator.evaluateJavaScript(runtimeGuardScript)
            }
            navigator.evaluateJavaScript(PluginWebViewBridge.pluginWebViewBridgeInjectionScript())
        }
    }

    val mainFrameError = state.errorsForCurrentRequest.lastOrNull { it.isFromMainFrame }
    LaunchedEffect(mainFrameError) {
        val error = mainFrameError ?: return@LaunchedEffect
        LogKit.e(
            "Plugin WebView 主框架加载失败: plugin=$pluginLabel url=$url loadedUrl=${state.lastLoadedUrl} description=${error.description}"
        )
    }
    val isContentReady =
        mainFrameError == null &&
            state.loadingState is LoadingState.Finished &&
            (state.lastLoadedUrl.isRealPageUrl() || inlineHtml != null)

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
        if (!shouldUsePluginWebViewStartupTimeoutFallback()) return@LaunchedEffect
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
            onPlatformFailure(message)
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

        if (platformFactory == null) {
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
        } else {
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
                factory = platformFactory,
            )
        }
    }

    PluginWebViewPlatformEffects(
        nativeWebView = nativeWebView,
        state = state,
        navigator = navigator,
        onPlatformReady = { isPlatformReady = true },
    )
}

private fun mergeDesktopInitScript(
    existing: String?,
    guardScript: String,
): String {
    if (existing.isNullOrBlank()) {
        return guardScript
    }
    if (existing.contains(PLUGIN_WEBVIEW_NETWORK_GUARD_MARKER)) {
        return existing
    }
    return buildString {
        append(guardScript)
        append('\n')
        append(existing)
    }
}

private fun Float.toLoadingPercent(): Int = (this * 100).toInt().coerceIn(0, 99)

private fun String?.isRealPageUrl(): Boolean = !isNullOrBlank() && this != "about:blank"

private fun isLocalFileUrl(url: String): Boolean = url.startsWith("file://", ignoreCase = true)
