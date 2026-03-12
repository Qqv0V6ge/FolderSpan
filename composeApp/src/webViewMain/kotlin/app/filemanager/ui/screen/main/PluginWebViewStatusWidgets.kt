package app.filemanager.ui.screen.main

import app.filemanager.openUrl
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.kdroidfilter.webview.web.WebViewError

@Composable
internal fun PluginWebViewDesktopFallback(
    message: String,
    url: String?,
    modifier: Modifier = Modifier,
    showRetry: Boolean = true,
    onRetry: () -> Unit,
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = message,
                textAlign = TextAlign.Center,
            )
            if (showRetry) {
                Spacer(modifier = Modifier.height(20.dp))
                Button(onClick = onRetry) {
                    Text("重试")
                }
            }
            if (url != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = { openUrl(url) }) {
                    Text("在浏览器打开")
                }
            }
        }
    }
}

@Composable
internal fun PluginWebViewStatusPanel(
    loadingText: String?,
    error: WebViewError?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        error != null -> {
            Column(
                modifier = modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(text = error.toDisplayMessage())
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onRetry) {
                    Text("重试")
                }
            }
        }

        loadingText != null -> {
            Column(
                modifier = modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(text = loadingText)
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

private fun WebViewError.toDisplayMessage(): String =
    buildString {
        append("页面加载失败")
        if (description.isNotBlank()) {
            append('\n')
            append(description)
        }
        append('\n')
        append("错误码: ")
        append(code)
    }
