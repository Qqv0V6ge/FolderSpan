package app.filemanager.ui.screen.main

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.kdroidfilter.webview.web.WebView
import io.github.kdroidfilter.webview.web.rememberWebViewState

@Composable
actual fun ToolboxWebViewPage(
    title: String,
    url: String,
    modifier: Modifier,
) {
    val webViewState = rememberWebViewState(url = url)
    WebView(
        state = webViewState,
        modifier = modifier,
    )
}
