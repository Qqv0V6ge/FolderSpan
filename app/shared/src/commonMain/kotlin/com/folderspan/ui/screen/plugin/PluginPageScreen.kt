package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.tooling.preview.Preview
import com.folderspan.plugin.*
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.components.error.ErrorBase
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.koin.compose.koinInject
import strings.AppStrings

internal fun AppNavigator.openPluginPage(id: String, page: String) {
    val screen = PluginPageScreen(id, page)
    if (routes.any { it.matchesScreen(screen) }) {
        while (currentRoute?.matchesScreen(screen) != true && canPop) pop()
    } else push(screen)
}

internal class PluginPageScreen(private val id: String, private val page: String) : AppScreenRoute {
    override val routeKey = "Plugin:$id/$page"

    @Composable
    override fun Content() {
        val repository = koinInject<PluginRepository>()
        val manager = koinInject<PluginRuntimeManager>()
        val navigator = LocalAppNavigator.currentOrThrow
        val plugins by repository.plugins.collectAsState()
        val states by manager.states.collectAsState()
        val trees by manager.trees.collectAsState()
        val unavailable by manager.unavailableReason.collectAsState()
        val installed = plugins[id]
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var reload by remember { mutableIntStateOf(0) }
        var images by remember { mutableStateOf<Map<String, ByteArray>>(emptyMap()) }
        var failure by remember { mutableStateOf<String?>(null) }
        val declaredPage = installed?.manifest?.contributes?.toolboxPages?.firstOrNull { it.id == page }
        LaunchedEffect(id, page, installed?.enabled, installed?.manifest?.version, reload, unavailable) {
            failure = null
            if (installed?.enabled != true || declaredPage == null || unavailable != null) return@LaunchedEffect
            try {
                images = repository.readPackage(id).files.filterKeys { it.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp") }
                manager.send(id, buildJsonObject { put("type", "pageOpen"); put("pageId", page) })
                awaitCancellation()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure = error.message }
            finally { withContext(NonCancellable) { manager.closePage(id, page) } }
        }
        LaunchedEffect(manager) { manager.toasts.collect { if (it.pluginId == id && !it.global) snackbar.showSnackbar(it.message) } }
        val tree = trees[id]?.get(page)
        val phase = states[id]?.phase
        val viewState = when {
            installed?.enabled != true || declaredPage == null -> PageViewState.Empty(AppStrings.plugin_disabled)
            unavailable != null -> PageViewState.Error(PageErrorState(PageErrorType.General, AppStrings.plugin_unavailable + ": " + unavailable))
            failure != null || phase == "crashed" || phase == "stopped" -> PageViewState.Error(PageErrorState(PageErrorType.General, failure ?: states[id]?.message))
            phase == null || phase == "starting" -> PageViewState.Loading
            tree == null -> PageViewState.Empty(AppStrings.plugin_no_content)
            else -> PageViewState.Content
        }
        PluginPageContent(
            title = declaredPage?.let { pluginLocalizedText(it.title, Locale.current.language) } ?: id,
            state = viewState, tree = tree, images = images, snackbar = snackbar,
            onBack = { navigator.pop() }, onReload = { scope.launch { manager.stop(id); reload++ } },
            onEvent = { handler, value -> scope.launch {
                try { manager.send(id, buildJsonObject { put("type", "uiEvent"); put("pageId", page); put("handlerId", handler); put("value", value) }) }
                catch (error: Exception) { snackbar.showSnackbar(error.message.orEmpty()) }
            } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginPageContent(
    title: String,
    state: PageViewState,
    tree: PluginUiNode?,
    images: Map<String, ByteArray>,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onEvent: (String, JsonElement) -> Unit,
    modifier: Modifier = Modifier,
) {
    AppScaffold(modifier = modifier, topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Default.ArrowBack, AppStrings.plugin_back) }
        })
    }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        PageStateLayout(state, Modifier.fillMaxSize().padding(padding), onRetry = onReload,
            error = { ErrorBase(text = it.message ?: AppStrings.ui_operation_failed, actionLabel = AppStrings.plugin_reload, onAction = onReload) }) {
            tree?.let { PluginUiRenderer(it, images, onEvent, Modifier.fillMaxSize()) }
        }
    }
}

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginPagePreview() {
    MaterialTheme {
        PluginPageContent("Plugin", PageViewState.Empty(AppStrings.plugin_no_content), null, emptyMap(),
            remember { SnackbarHostState() }, {}, {}, { _, _ -> })
    }
}
