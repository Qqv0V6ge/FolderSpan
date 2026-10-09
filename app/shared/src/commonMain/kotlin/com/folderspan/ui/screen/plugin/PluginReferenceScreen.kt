package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import com.folderspan.plugin.PluginReferenceEntry
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.utils.calculateWindowSizeClass
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import strings.AppStrings

internal object PluginReferenceScreen : AppScreenRoute {
    @Composable
    override fun Content() {
        val controller = koinInject<PluginReferenceController>()
        val state by controller.state.collectAsState()
        val navigator = LocalAppNavigator.currentOrThrow
        var query by remember { mutableStateOf("") }
        var page by remember { mutableIntStateOf(0) }
        var selected by remember { mutableStateOf<PluginReferenceEntry?>(null) }
        var retry by remember { mutableIntStateOf(0) }
        LaunchedEffect(query, page, retry) { delay(150); controller.loadPage(query, page) }
        LaunchedEffect(selected, retry) { controller.loadDetail(selected) }
        PluginReferenceContent(state, query, page, selected, onQuery = { query = it.take(256); page = 0; selected = null },
            onPage = { page = it; selected = null }, onSelect = { selected = it }, onBack = { navigator.pop() }, onRetry = { retry++ })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginReferenceContent(
    state: PluginReferenceUiState, query: String, page: Int, selected: PluginReferenceEntry?,
    onQuery: (String) -> Unit, onPage: (Int) -> Unit, onSelect: (PluginReferenceEntry?) -> Unit,
    onBack: () -> Unit, onRetry: () -> Unit, modifier: Modifier = Modifier, separatingPaneGap: Dp = 0.dp,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val twoPanes = pluginUsesTwoPanes(calculateWindowSizeClass(maxWidth, maxHeight))
        AppScaffold(topBar = {
            TopAppBar(title = { Text(AppStrings.plugin_reference_title, Modifier.semantics { heading() }) }, navigationIcon = {
                IconButton({ if (!twoPanes && selected != null) onSelect(null) else onBack() }) {
                    Icon(Icons.AutoMirrored.Default.ArrowBack, AppStrings.plugin_back)
                }
            })
        }) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                if (twoPanes || selected == null) PluginReferenceList(state, query, page, selected, onQuery, onPage, onSelect, onRetry,
                    if (twoPanes) Modifier.width(320.dp).fillMaxHeight() else Modifier.fillMaxSize())
                if (twoPanes) {
                    if (separatingPaneGap > 0.dp) Spacer(Modifier.width(separatingPaneGap).fillMaxHeight()) else VerticalDivider()
                }
                if (twoPanes || selected != null) PluginReferenceDetails(state, selected, onRetry, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun PluginReferenceList(
    state: PluginReferenceUiState, query: String, page: Int, selected: PluginReferenceEntry?,
    onQuery: (String) -> Unit, onPage: (Int) -> Unit, onSelect: (PluginReferenceEntry) -> Unit,
    onRetry: () -> Unit, modifier: Modifier = Modifier,
) {
    LazyColumn(modifier) {
        item("search") {
            OutlinedTextField(query, onQuery, label = { Text(AppStrings.plugin_reference_search) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        }
        item("page-state") {
            PageStateLayout(resolvePageViewState(state.loading, state.error?.let { PageErrorState(PageErrorType.General, it) }, state.entries.isEmpty()),
                onRetry = onRetry, fillMaxSize = false) {}
        }
        if (!state.loading && state.error == null) items(state.entries, key = { it.id }) { entry ->
            ListItem(headlineContent = { Text(entry.name) }, supportingContent = { Text(entry.`package` + " · " + entry.kind) },
                colors = ListItemDefaults.colors(containerColor = if (selected?.id == entry.id) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface),
                modifier = Modifier.selectable(selected?.id == entry.id, role = Role.Button) { onSelect(entry) })
        }
        item("pages") {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ onPage(page - 1) }, enabled = page > 0 && !state.loading) { Text(AppStrings.ui_previous_page) }
                TextButton({ onPage(page + 1) }, enabled = state.hasMore && !state.loading) { Text(AppStrings.ui_next_page) }
            }
        }
    }
}

@Composable
private fun PluginReferenceDetails(state: PluginReferenceUiState, selected: PluginReferenceEntry?, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    var codePage by remember(selected?.id) { mutableIntStateOf(0) }
    val detail = state.detail
    val viewState = resolvePageViewState(state.detailLoading, state.detailError?.let { PageErrorState(PageErrorType.General, it) },
        selected == null, AppStrings.plugin_reference_select)
    PageStateLayout(viewState, modifier, onRetry = onRetry) {
        if (detail != null) SelectionContainer {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item("heading") { Text(detail.entry.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge) }
                item("metadata") { Text(detail.entry.owner + "\n" + detail.entry.kind + "\n" + detail.entry.id, style = MaterialTheme.typography.bodySmall) }
                item("status") { Text(AppStrings.plugin_reference_runtime_note + "\n" + detail.status, style = MaterialTheme.typography.bodySmall) }
                item("code") { Text(detail.codeParts.drop(codePage * 8).take(8).joinToString(""), style = MaterialTheme.typography.bodyMedium) }
                item("code-pages") { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({ codePage-- }, enabled = codePage > 0) { Text(AppStrings.ui_previous_page) }
                    TextButton({ codePage++ }, enabled = (codePage + 1) * 8 < detail.codeParts.size) { Text(AppStrings.ui_next_page) }
                } }
            }
        }
    }
}

@Preview(name = "Compact", widthDp = 360, heightDp = 800)
@Preview(name = "Short", widthDp = 640, heightDp = 360)
@Preview(name = "Medium", widthDp = 720, heightDp = 900)
@Preview(name = "Expanded", widthDp = 1024, heightDp = 768)
@Preview(name = "Large", widthDp = 1366, heightDp = 900)
@Preview(name = "ExtraLarge", widthDp = 1600, heightDp = 900)
@Composable
private fun PluginReferencePreview() {
    val entry = PluginReferenceEntry("reference-preview", "clipRect", "androidx.compose.ui.graphics.drawscope", "androidx.compose.ui.graphics.drawscope", "function", "preview.json")
    MaterialTheme {
        PluginReferenceContent(PluginReferenceUiState(entries = listOf(entry), loading = false), "", 0, null, {}, {}, {}, {}, {})
    }
}
