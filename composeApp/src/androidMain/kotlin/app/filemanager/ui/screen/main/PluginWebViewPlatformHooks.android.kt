package app.filemanager.ui.screen.main

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.filemanager.ui.screen.main.pluginwebview.PluginWebViewSessionContext
import io.github.kdroidfilter.webview.request.WebRequest
import io.github.kdroidfilter.webview.request.WebRequestInterceptResult
import io.github.kdroidfilter.webview.web.NativeWebView
import io.github.kdroidfilter.webview.web.WebViewFactoryParam
import io.github.kdroidfilter.webview.web.WebViewNavigator
import io.github.kdroidfilter.webview.web.WebViewState
import java.io.ByteArrayInputStream

internal actual fun pluginWebViewPlatformBlockingMessage(): String? {
    return if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        null
    } else {
        "当前 Android WebView 不支持启动前脚本注入，已阻止加载插件页以避免外部请求。"
    }
}

internal actual fun shouldUsePluginWebViewStartupTimeoutFallback(): Boolean = false

internal actual fun pluginWebViewPlatformLoadInitialUrl(
    navigator: WebViewNavigator,
    nativeWebView: NativeWebView?,
    url: String,
    sessionContext: PluginWebViewSessionContext?,
): Boolean = false

@Composable
internal actual fun rememberPluginWebViewFactory(
    guardScript: String,
): ((WebViewFactoryParam) -> NativeWebView)? {
    return remember(guardScript) {
        { param ->
            WebView(param.context).apply {
                settings.allowFileAccess = true
                settings.allowContentAccess = false
                WebViewCompat.addDocumentStartJavaScript(this, guardScript, setOf("*"))
            }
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
    if (nativeWebView == null) return

    DisposableEffect(nativeWebView, state, navigator) {
        val previousClient = nativeWebView.webViewClient
        nativeWebView.webViewClient = PluginAndroidInterceptingWebViewClient(previousClient, navigator)
        onPlatformReady()
        onDispose {
            nativeWebView.webViewClient = previousClient
        }
    }
}

private class PluginAndroidInterceptingWebViewClient(
    private val delegate: WebViewClient?,
    private val navigator: WebViewNavigator,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean {
        if (request == null || navigator.requestInterceptor == null) {
            return delegate?.shouldOverrideUrlLoading(view, request)
                ?: super.shouldOverrideUrlLoading(view, request)
        }

        return when (val result = navigator.intercept(request.toWebRequest(request.isRedirect))) {
            WebRequestInterceptResult.Allow -> {
                delegate?.shouldOverrideUrlLoading(view, request)
                    ?: super.shouldOverrideUrlLoading(view, request)
            }
            WebRequestInterceptResult.Reject -> true
            is WebRequestInterceptResult.Modify -> {
                result.request.let { modified ->
                    navigator.stopLoading()
                    navigator.loadUrl(modified.url, modified.headers)
                }
                true
            }
        }
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
        if (request == null) return null

        return when (val result = navigator.intercept(request.toWebRequest(request.isRedirect))) {
            WebRequestInterceptResult.Allow -> {
                delegate?.shouldInterceptRequest(view, request)
                    ?: super.shouldInterceptRequest(view, request)
            }
            WebRequestInterceptResult.Reject -> blockedResponse()
            is WebRequestInterceptResult.Modify -> {
                if (request.isForMainFrame && view != null) {
                    view.post {
                        navigator.stopLoading()
                        navigator.loadUrl(result.request.url, result.request.headers)
                    }
                }
                // TODO: 若未来白名单需要对子资源改写 URL，这里要改成真正的代理转发而不是直接拒绝。
                blockedResponse()
            }
        }
    }
}

private fun WebViewNavigator.intercept(request: WebRequest): WebRequestInterceptResult {
    val interceptor = requestInterceptor ?: return WebRequestInterceptResult.Allow
    return interceptor.onInterceptUrlRequest(request, this)
}

private fun WebResourceRequest.toWebRequest(isRedirectRequest: Boolean): WebRequest {
    return WebRequest(
        url = url.toString(),
        headers = requestHeaders?.toMutableMap() ?: mutableMapOf(),
        isForMainFrame = isForMainFrame,
        isRedirect = isRedirectRequest,
        method = method ?: "GET",
    )
}

private fun blockedResponse(): WebResourceResponse {
    return WebResourceResponse(
        "text/plain",
        "utf-8",
        403,
        "Blocked",
        mapOf("Cache-Control" to "no-store"),
        ByteArrayInputStream(ByteArray(0)),
    )
}
