package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.PluginDevelopmentLinks
import com.folderspan.closeStandalonePluginProject
import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.PluginDevelopmentManager
import com.folderspan.plugin.PluginDevelopmentOpenPage
import com.folderspan.plugin.PluginDevelopmentProject
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.koin.compose.koinInject
import strings.AppStrings

private enum class PluginDevLayoutMode {
    CompactSingleColumn,
    MediumInlineWorkbench,
    ExpandedMasterDetail,
}

private fun resolvePluginDevLayoutMode(width: Dp): PluginDevLayoutMode = when {
    width >= 880.dp -> PluginDevLayoutMode.ExpandedMasterDetail
    width >= 600.dp -> PluginDevLayoutMode.MediumInlineWorkbench
    else -> PluginDevLayoutMode.CompactSingleColumn
}

internal object PluginDevelopmentScreen : AppScreenRoute {
    override val requiresSoftwareConsent = true

    @Composable
    override fun Content() {
        val manager = koinInject<PluginDevelopmentManager>()
        val pendingPages = koinInject<PendingPluginDevelopmentPages>()
        val blockedPages by pendingPages.pages.collectAsState()
        val enabled by manager.enabled.collectAsState()
        val unavailable by manager.unavailableReason.collectAsState()
        val projects by manager.projects.collectAsState()
        val diagnostics by manager.diagnostics.collectAsState()
        val pendingLink by PluginDevelopmentLinks.pending.collectAsState()
        val navigator = LocalAppNavigator.currentOrThrow
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }
        var link by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var partitionProject by remember { mutableStateOf<String?>(null) }
        var resetting by remember { mutableStateOf<String?>(null) }
        fun operation(action: suspend () -> Unit) {
            if (busy) return
            scope.launch {
                busy = true
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (manager.unavailableReason.value != null) return@launch
                    val cloud = link.startsWith("https://") || "?url=" in link
                    snackbar.showSnackbar(
                        if (cloud) {
                            if ((failure as? PluginApiException)?.code == "unsupported") AppStrings.plugin_dev_cloud_unsupported
                            else if (!manager.cloudConfigured) AppStrings.plugin_dev_cloud_unconfigured
                            else AppStrings.plugin_dev_cloud_failed
                        } else {
                            failure.message ?: AppStrings.ui_operation_failed
                        }
                    )
                } finally {
                    busy = false
                }
            }
        }
        LaunchedEffect(pendingLink, enabled, busy) {
            if (enabled && !busy) {
                pendingLink?.let { incoming ->
                    link = incoming
                    PluginDevelopmentLinks.pending.value = null
                    operation { if (manager.pair(incoming.trim())) link = "" }
                }
            }
        }
        LaunchedEffect(manager) {
            try {
                manager.setEnabled(true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (manager.unavailableReason.value == null) {
                    snackbar.showSnackbar(failure.message ?: AppStrings.ui_operation_failed)
                }
            }
        }
        PluginDevelopmentContent(
            enabled = enabled,
            projects = projects.values.toList(),
            diagnostics = diagnostics,
            link = link,
            busy = busy,
            snackbar = snackbar,
            language = currentPluginLanguage(),
            unavailable = unavailable?.message,
            cloudConfigured = manager.cloudConfigured,
            onBack = { navigator.pop() },
            onLink = { link = it },
            onPair = { operation { if (manager.pair(link.trim())) link = "" } },
            onOpen = { project ->
                project.manifest?.let { manifest ->
                    manifest.contributes.visibleToolboxPages.firstOrNull()?.let {
                        pendingPages.open(PluginDevelopmentOpenPage(project.projectId, manifest.id, it.id))
                    }
                }
            },
            onReload = { operation { manager.reload(it) } },
            onRestart = { operation { manager.reload(it, true) } },
            onReset = { resetting = it },
            onPartitions = { partitionProject = it },
            onRevoke = { projectId ->
                operation {
                    manager.revoke(projectId)
                    pendingPages.remove(projectId)
                    closeStandalonePluginProject(projectId)
                }
            },
            blockedPages = blockedPages,
            onOpenBlockedPage = { pendingPages.open(it) },
        )
        partitionProject?.let { projectId ->
            val repo = manager.environment(projectId)?.repository
            val manifest = projects[projectId]?.manifest
            if (repo != null && manifest != null) PluginPartitionDialog(repo, manifest.id, projectId,
                onChange = {}, onDismiss = { partitionProject = null })
        }
        resetting?.let { id ->
            AlertDialog(
                onDismissRequest = { resetting = null },
                title = { Text(AppStrings.plugin_dev_reset) },
                text = { Text(AppStrings.plugin_dev_reset_message) },
                confirmButton = {
                    TextButton({
                        resetting = null
                        operation { manager.resetData(id) }
                    }) {
                        Text(AppStrings.plugin_dev_reset)
                    }
                },
                dismissButton = {
                    TextButton({ resetting = null }) { Text(AppStrings.ui_cancel) }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginDevelopmentContent(
    enabled: Boolean,
    projects: List<PluginDevelopmentProject>,
    diagnostics: Map<String, List<JsonObject>>,
    link: String,
    busy: Boolean,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onLink: (String) -> Unit,
    onPair: () -> Unit,
    onOpen: (PluginDevelopmentProject) -> Unit,
    onReload: (String) -> Unit,
    onRestart: (String) -> Unit,
    onReset: (String) -> Unit,
    onRevoke: (String) -> Unit,
    unavailable: String? = null,
    language: String = "en",
    cloudConfigured: Boolean = false,
    blockedPages: Map<String, PluginDevelopmentOpenPage> = emptyMap(),
    onOpenBlockedPage: (PluginDevelopmentOpenPage) -> Unit = {},
    onPartitions: ((String) -> Unit)? = null,
) {
    val projectErrors = projects.mapNotNull { project -> project.status.error?.let { project.projectId to it } }
    LaunchedEffect(unavailable, projectErrors) {
        unavailable?.let { snackbar.showSnackbar(it, withDismissAction = true) }
        projectErrors.forEach { (_, message) -> snackbar.showSnackbar(message, withDismissAction = true) }
    }

    val sortedProjects = remember(projects, language) {
        projects.sortedBy { project ->
            project.manifest?.let { project.i18n.name(it, language) } ?: project.projectId
        }
    }

    var selectedProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    val activeProject = remember(sortedProjects, selectedProjectId) {
        sortedProjects.firstOrNull { it.projectId == selectedProjectId } ?: sortedProjects.firstOrNull()
    }
    LaunchedEffect(sortedProjects, activeProject?.projectId) {
        if (activeProject?.projectId != selectedProjectId) {
            selectedProjectId = activeProject?.projectId
        }
    }

    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    AppScaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = AppStrings.plugin_dev_title,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.semantics { heading() },
                        )
                    },
                    navigationIcon = {
                        IconButton(onBack) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, AppStrings.plugin_back)
                        }
                    },
                )
                HorizontalDivider(color = dividerColor)
            }
        },
        snackbarHost = { SnackbarHost(snackbar, Modifier.testTag("plugin-development-snackbar")) },
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val layoutMode = resolvePluginDevLayoutMode(maxWidth)
            val railWidth = if (maxWidth >= 1280.dp) 312.dp else 280.dp

            Column(modifier = Modifier.fillMaxSize()) {
                PluginDevPairingBand(
                    enabled = enabled,
                    link = link,
                    busy = busy,
                    unavailable = unavailable,
                    cloudConfigured = cloudConfigured,
                    layoutMode = layoutMode,
                    onLink = onLink,
                    onPair = onPair,
                )
                HorizontalDivider(color = dividerColor)

                if (sortedProjects.isEmpty()) {
                    PluginDevEmptyWorkspace(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                } else if (layoutMode == PluginDevLayoutMode.ExpandedMasterDetail) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        PluginDevProjectRail(
                            projects = sortedProjects,
                            selectedProjectId = activeProject?.projectId,
                            language = language,
                            onSelect = { selectedProjectId = it },
                            modifier = Modifier
                                .width(railWidth)
                                .fillMaxHeight(),
                        )
                        VerticalDivider(
                            modifier = Modifier.fillMaxHeight(),
                            color = dividerColor,
                        )
                        activeProject?.let { current ->
                            PluginDevProjectInspector(
                                project = current,
                                projectDiagnostics = diagnostics[current.projectId].orEmpty().takeLast(12),
                                enabled = enabled,
                                busy = busy,
                                language = language,
                                blockedPage = blockedPages[current.projectId]?.takeIf {
                                    enabled && current.status.phase != "revoked"
                                },
                                onOpen = { onOpen(current) },
                                onOpenBlockedPage = onOpenBlockedPage,
                                onReload = { onReload(current.projectId) },
                                onRestart = { onRestart(current.projectId) },
                                onReset = { onReset(current.projectId) },
                                onRevoke = { onRevoke(current.projectId) },
                                onPartitions = onPartitions,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                        }
                    }
                } else {
                    if (sortedProjects.size > 1) {
                        PluginDevProjectSwitcherStrip(
                            projects = sortedProjects,
                            selectedProjectId = activeProject?.projectId,
                            language = language,
                            horizontalPadding = if (layoutMode == PluginDevLayoutMode.MediumInlineWorkbench) 24.dp else 16.dp,
                            onSelect = { selectedProjectId = it },
                        )
                        HorizontalDivider(color = dividerColor)
                    }
                    activeProject?.let { current ->
                        PluginDevProjectInspector(
                            project = current,
                            projectDiagnostics = diagnostics[current.projectId].orEmpty().takeLast(12),
                            enabled = enabled,
                            busy = busy,
                            language = language,
                            blockedPage = blockedPages[current.projectId]?.takeIf {
                                enabled && current.status.phase != "revoked"
                            },
                            onOpen = { onOpen(current) },
                            onOpenBlockedPage = onOpenBlockedPage,
                            onReload = { onReload(current.projectId) },
                            onRestart = { onRestart(current.projectId) },
                            onReset = { onReset(current.projectId) },
                            onRevoke = { onRevoke(current.projectId) },
                            onPartitions = onPartitions,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginDevPairingBand(
    enabled: Boolean,
    link: String,
    busy: Boolean,
    unavailable: String?,
    cloudConfigured: Boolean,
    layoutMode: PluginDevLayoutMode,
    onLink: (String) -> Unit,
    onPair: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val canPair = enabled && !busy && unavailable == null && link.isNotBlank()
    val hintText = if (cloudConfigured) AppStrings.plugin_dev_cloud_hint else AppStrings.plugin_dev_cloud_unconfigured
    val fieldEnabled = !busy && unavailable == null

    Surface(
        color = colors.surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        when (layoutMode) {
            PluginDevLayoutMode.ExpandedMasterDetail -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(0.38f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Code,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = AppStrings.plugin_dev_pair_title,
                                modifier = Modifier.semantics { heading() },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                            )
                        }
                        Text(
                            text = hintText,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        modifier = Modifier.weight(0.62f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PluginDevLinkTextField(
                            link = link,
                            enabled = fieldEnabled,
                            canPair = canPair,
                            onLink = onLink,
                            onPair = onPair,
                            modifier = Modifier.weight(1f),
                        )
                        PluginDevPairActionButton(
                            canPair = canPair,
                            onPair = onPair,
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .heightIn(min = 48.dp),
                        )
                    }
                }
            }

            PluginDevLayoutMode.MediumInlineWorkbench -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Code,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = AppStrings.plugin_dev_pair_title,
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PluginDevLinkTextField(
                            link = link,
                            enabled = fieldEnabled,
                            canPair = canPair,
                            onLink = onLink,
                            onPair = onPair,
                            modifier = Modifier.weight(1f),
                        )
                        PluginDevPairActionButton(
                            canPair = canPair,
                            onPair = onPair,
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .heightIn(min = 48.dp),
                        )
                    }
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            PluginDevLayoutMode.CompactSingleColumn -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Code,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = AppStrings.plugin_dev_pair_title,
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                    }
                    PluginDevLinkTextField(
                        link = link,
                        enabled = fieldEnabled,
                        canPair = canPair,
                        onLink = onLink,
                        onPair = onPair,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        PluginDevPairActionButton(
                            canPair = canPair,
                            onPair = onPair,
                            modifier = Modifier.heightIn(min = 42.dp),
                        )
                    }
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginDevLinkTextField(
    link: String,
    enabled: Boolean,
    canPair: Boolean,
    onLink: (String) -> Unit,
    onPair: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = link,
        onValueChange = onLink,
        label = { Text(AppStrings.plugin_dev_link) },
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.Code,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        },
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (canPair) onPair() }),
    )
}

@Composable
private fun PluginDevPairActionButton(
    canPair: Boolean,
    onPair: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onPair,
        enabled = canPair,
        shapes = ButtonDefaults.shapes(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        modifier = modifier,
    ) {
        Text(
            text = AppStrings.plugin_dev_pair,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun PluginDevEmptyWorkspace(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = modifier.padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 500.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(colors.secondaryContainer, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Terminal,
                    contentDescription = null,
                    tint = colors.onSecondaryContainer,
                    modifier = Modifier.size(26.dp),
                )
            }
            Text(
                text = AppStrings.plugin_dev_empty,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = AppStrings.plugin_dev_transport,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PluginDevProjectRail(
    projects: List<PluginDevelopmentProject>,
    selectedProjectId: String?,
    language: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surface,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = AppStrings.plugin_dev_projects,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() },
                )
                Surface(
                    color = colors.secondaryContainer.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(
                        text = projects.size.toString(),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSecondaryContainer,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(projects, key = { it.projectId }) { project ->
                    val isSelected = project.projectId == selectedProjectId
                    val displayTitle = project.manifest?.let { project.i18n.name(it, language) } ?: project.projectId
                    val phaseLabel = resolvePluginDevPhaseLabel(project.status.phase)
                    val statusColor = resolvePluginDevPhaseColor(project.status.phase)

                    Surface(
                        color = if (isSelected) colors.secondaryContainer else Color.Transparent,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onSelect(project.projectId) }
                            .testTag("plugin-dev-rail-${project.projectId}")
                            .semantics { this.selected = isSelected },
                    ) {
                        ListItem(
                            leadingContent = {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .background(
                                            color = if (isSelected) colors.primary else colors.primaryContainer,
                                            shape = MaterialTheme.shapes.small,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Terminal,
                                        contentDescription = null,
                                        tint = if (isSelected) colors.onPrimary else colors.onPrimaryContainer,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            },
                            headlineContent = {
                                Text(
                                    text = displayTitle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            },
                            supportingContent = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(statusColor),
                                    )
                                    Text(
                                        text = "$phaseLabel · ${project.projectId}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginDevProjectSwitcherStrip(
    projects: List<PluginDevelopmentProject>,
    selectedProjectId: String?,
    language: String,
    horizontalPadding: Dp,
    onSelect: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surfaceContainerLowest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = horizontalPadding, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${AppStrings.plugin_dev_projects} (${projects.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(end = 4.dp),
            )
            projects.forEach { project ->
                val isSelected = project.projectId == selectedProjectId
                val displayTitle = project.manifest?.let { project.i18n.name(it, language) } ?: project.projectId
                val statusColor = resolvePluginDevPhaseColor(project.status.phase)
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelect(project.projectId) },
                    leadingIcon = {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(statusColor),
                        )
                    },
                    label = {
                        Text(
                            text = displayTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier.testTag("plugin-dev-tab-${project.projectId}"),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginDevProjectInspector(
    project: PluginDevelopmentProject,
    projectDiagnostics: List<JsonObject>,
    enabled: Boolean,
    busy: Boolean,
    language: String,
    blockedPage: PluginDevelopmentOpenPage?,
    onOpen: () -> Unit,
    onOpenBlockedPage: (PluginDevelopmentOpenPage) -> Unit,
    onReload: () -> Unit,
    onRestart: () -> Unit,
    onReset: () -> Unit,
    onRevoke: () -> Unit,
    onPartitions: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val manifest = project.manifest
    val displayTitle = manifest?.let { project.i18n.name(it, language) } ?: project.projectId
    val description = manifest?.let { project.i18n.description(it, language) }?.takeIf(String::isNotBlank)
    val phaseLabel = resolvePluginDevPhaseLabel(project.status.phase)
    val statusColor = resolvePluginDevPhaseColor(project.status.phase)
    val canOpen = enabled && manifest != null && project.status.phase != "revoked"
    val canControl = enabled && !busy && project.status.phase != "revoked"
    val permissionsList = remember(manifest?.permissions) { manifest?.permissions?.toList().orEmpty() }
    val toolboxPages = manifest?.contributes?.toolboxPages.orEmpty()
    val fileActions = manifest?.contributes?.fileActions.orEmpty()
    val parsedDiagnostics = remember(projectDiagnostics) {
        projectDiagnostics.mapNotNull(::parseDiagnosticEntry)
    }

    BoxWithConstraints(modifier) {
        val horizontalPadding = if (maxWidth >= 600.dp) 24.dp else 16.dp
        val isNarrowDetail = maxWidth < 520.dp
        val useSingleRowMetrics = maxWidth >= 560.dp
        val isWideDetail = maxWidth >= 780.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("plugin-dev-inspector-list"),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = horizontalPadding,
                top = 18.dp,
                bottom = 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item(key = "identity") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .background(colors.primaryContainer, RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Terminal,
                                contentDescription = null,
                                tint = colors.onPrimaryContainer,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurface,
                                modifier = Modifier.semantics { heading() },
                            )
                            if (manifest != null) {
                                SelectionContainer {
                                    Text(
                                        text = "${manifest.id} · ${manifest.version}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (!isNarrowDetail) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Button(
                                    onClick = { if (blockedPage == null) onOpen() else onOpenBlockedPage(blockedPage) },
                                    enabled = canOpen,
                                    shapes = ButtonDefaults.shapes(),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(AppStrings.plugin_dev_open)
                                }
                                OutlinedButton(
                                    onClick = onRevoke,
                                    enabled = !busy,
                                    shapes = ButtonDefaults.shapes(),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = colors.error,
                                    ),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(AppStrings.plugin_dev_revoke)
                                }
                            }
                        }
                    }

                    if (description != null) {
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (isNarrowDetail) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { if (blockedPage == null) onOpen() else onOpenBlockedPage(blockedPage) },
                                enabled = canOpen,
                                shapes = ButtonDefaults.shapes(),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(AppStrings.plugin_dev_open)
                            }
                            OutlinedButton(
                                onClick = onRevoke,
                                enabled = !busy,
                                shapes = ButtonDefaults.shapes(),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = colors.error,
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(AppStrings.plugin_dev_revoke)
                            }
                        }
                    }

                    if (blockedPage != null) {
                        Surface(
                            color = colors.errorContainer,
                            contentColor = colors.onErrorContainer,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = if (language.startsWith("zh")) "插件窗口未打开，请点击「打开页面」重试。"
                                    else "The plugin window didn’t open. Click Open page to retry.",
                                    modifier = Modifier
                                        .weight(1f)
                                        .semantics { liveRegion = LiveRegionMode.Polite },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }

            if (manifest != null && onPartitions != null) item(key = "partitions") {
                TextButton(onClick = { onPartitions(project.projectId) }, enabled = canControl,
                    modifier = Modifier.testTag("plugin-development-partitions")) { Text(AppStrings.plugin_partition_title) }
            }
            item(key = "session-control") {
                Surface(
                    color = colors.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (maxWidth >= 660.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PluginDevLiveStatusIndicator(
                                phaseLabel = phaseLabel,
                                revision = project.status.revision,
                                statusColor = statusColor,
                                modifier = Modifier.weight(1f),
                            )
                            PluginDevLifecycleActions(
                                canControl = canControl,
                                onReload = onReload,
                                onRestart = onRestart,
                                onReset = onReset,
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            PluginDevLiveStatusIndicator(
                                phaseLabel = phaseLabel,
                                revision = project.status.revision,
                                statusColor = statusColor,
                            )
                            PluginDevLifecycleActions(
                                canControl = canControl,
                                onReload = onReload,
                                onRestart = onRestart,
                                onReset = onReset,
                            )
                        }
                    }
                }
            }

            item(key = "connection-source") {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PluginDevSectionHeader(
                        title = AppStrings.plugin_dev_source,
                        icon = Icons.Outlined.Code,
                    )
                    Surface(
                        color = colors.surfaceContainerLow,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val projectIdTitle = if (language.startsWith("zh")) "项目标识" else "Project ID"
                        val sdkValue = manifest?.buildSdkVersion?.takeIf(String::isNotBlank)?.let {
                            "$it · API ${manifest.apiVersion}"
                        } ?: "${AppStrings.plugin_dev_revision} ${project.status.revision}"
                        val sdkTitle = if (manifest != null) "SDK / API" else AppStrings.plugin_dev_revision

                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (useSingleRowMetrics) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PluginDevMetricTile(
                                        label = AppStrings.plugin_dev_source,
                                        value = project.endpoint,
                                        monospace = true,
                                        emphasized = true,
                                        modifier = Modifier.weight(1.4f),
                                    )
                                    if (manifest != null) {
                                        PluginDevMetricTile(
                                            label = projectIdTitle,
                                            value = project.projectId,
                                            monospace = true,
                                            modifier = Modifier.weight(0.85f),
                                        )
                                    }
                                    PluginDevMetricTile(
                                        label = sdkTitle,
                                        value = sdkValue,
                                        monospace = true,
                                        modifier = Modifier.weight(0.75f),
                                    )
                                }
                            } else {
                                PluginDevMetricTile(
                                    label = AppStrings.plugin_dev_source,
                                    value = project.endpoint,
                                    monospace = true,
                                    emphasized = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (manifest != null) {
                                        PluginDevMetricTile(
                                            label = projectIdTitle,
                                            value = project.projectId,
                                            monospace = true,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    PluginDevMetricTile(
                                        label = sdkTitle,
                                        value = sdkValue,
                                        monospace = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val hasPermissions = permissionsList.isNotEmpty()
            val hasContributions = toolboxPages.isNotEmpty() || fileActions.isNotEmpty()
            if (hasPermissions || hasContributions) {
                item(key = "manifest-capabilities") {
                    if (isWideDetail && hasPermissions && hasContributions) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            PluginDevPermissionsBlock(
                                permissions = permissionsList,
                                modifier = Modifier.weight(1f),
                            )
                            PluginDevContributionsBlock(
                                project = project,
                                language = language,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            if (hasPermissions) {
                                PluginDevPermissionsBlock(
                                    permissions = permissionsList,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (hasContributions) {
                                PluginDevContributionsBlock(
                                    project = project,
                                    language = language,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "diagnostics-header") {
                PluginDevSectionHeader(
                    title = AppStrings.plugin_logs,
                    icon = Icons.Outlined.Terminal,
                    badgeText = parsedDiagnostics.size.takeIf { it > 0 }?.toString(),
                )
            }

            if (parsedDiagnostics.isEmpty()) {
                item(key = "diagnostics-empty") {
                    Surface(
                        color = colors.surfaceContainerLow,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = AppStrings.plugin_logs_empty,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                        )
                    }
                }
            } else {
                itemsIndexed(
                    items = parsedDiagnostics,
                    key = { index, _ -> "diag-${project.projectId}-$index" },
                ) { _, entry ->
                    PluginDevDiagnosticConsoleCard(
                        entry = entry,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginDevLiveStatusIndicator(
    phaseLabel: String,
    revision: Long,
    statusColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(statusColor),
        )
        Text(
            text = "$phaseLabel · ${AppStrings.plugin_dev_revision} $revision",
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginDevLifecycleActions(
    canControl: Boolean,
    onReload: () -> Unit,
    onRestart: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledTonalButton(
            onClick = onReload,
            enabled = canControl,
            shapes = ButtonDefaults.shapes(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier.heightIn(min = 34.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = AppStrings.plugin_reload,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        FilledTonalButton(
            onClick = onRestart,
            enabled = canControl,
            shapes = ButtonDefaults.shapes(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier.heightIn(min = 34.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Code,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = AppStrings.plugin_dev_restart,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        FilledTonalButton(
            onClick = onReset,
            enabled = canControl,
            shapes = ButtonDefaults.shapes(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            modifier = Modifier.heightIn(min = 34.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.CleaningServices,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = AppStrings.plugin_dev_reset,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun PluginDevSectionHeader(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 30.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (badgeText != null) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(
                    text = badgeText,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@Composable
private fun PluginDevMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    monospace: Boolean = false,
    emphasized: Boolean = false,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SelectionContainer {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = if (monospace) FontFamily.Monospace else null,
                    fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (emphasized) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PluginDevPermissionsBlock(
    permissions: List<String>,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PluginDevSectionHeader(
            title = AppStrings.plugin_permissions,
            icon = Icons.Default.Security,
            badgeText = permissions.size.toString(),
        )
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                permissions.forEachIndexed { index, permission ->
                    Text(
                        text = pluginPermissionLabel(permission),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                    )
                    if (index < permissions.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colors.outlineVariant.copy(alpha = 0.45f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginDevContributionsBlock(
    project: PluginDevelopmentProject,
    language: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val manifest = project.manifest ?: return
    val pages = manifest.contributes.toolboxPages
    val actions = manifest.contributes.fileActions
    val entries = remember(project, language) {
        pages.map { page ->
            Triple(Icons.Outlined.Widgets, project.i18n.pageTitle(page, language), page.id)
        } + actions.map { action ->
            Triple(Icons.Outlined.TouchApp, project.i18n.actionTitle(action, language), action.id)
        }
    }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PluginDevSectionHeader(
            title = AppStrings.plugin_extensions,
            icon = Icons.Outlined.Extension,
            badgeText = entries.size.toString(),
        )
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column {
                entries.forEachIndexed { index, (icon, title, id) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .background(colors.secondaryContainer, RoundedCornerShape(9.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = colors.onSecondaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = id,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (index < entries.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = colors.outlineVariant.copy(alpha = 0.45f),
                        )
                    }
                }
            }
        }
    }
}

private data class ParsedDiagnosticEntry(
    val scopeHeader: String?,
    val message: String?,
    val traceDetail: String?,
)

@Composable
private fun PluginDevDiagnosticConsoleCard(
    entry: ParsedDiagnosticEntry,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isStackError = !entry.traceDetail.isNullOrBlank() && "Error" in entry.traceDetail
    Surface(
        color = if (isStackError) colors.errorContainer.copy(alpha = 0.35f) else colors.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        SelectionContainer {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!entry.scopeHeader.isNullOrBlank()) {
                    Text(
                        text = entry.scopeHeader,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isStackError) colors.error else colors.primary,
                    )
                }
                if (!entry.message.isNullOrBlank()) {
                    Text(
                        text = entry.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurface,
                    )
                }
                if (!entry.traceDetail.isNullOrBlank()) {
                    Surface(
                        color = colors.surfaceContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = entry.traceDetail,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun resolvePluginDevPhaseLabel(phase: String): String = when (phase) {
    "connected" -> AppStrings.plugin_dev_connected
    "updating" -> AppStrings.plugin_dev_updating
    "connecting", "reconnecting" -> AppStrings.plugin_dev_connecting
    "disabled" -> AppStrings.plugin_dev_off
    "paused" -> AppStrings.plugin_dev_paused
    "revoked" -> AppStrings.plugin_dev_revoked
    else -> AppStrings.plugin_dev_disconnected
}

@Composable
private fun resolvePluginDevPhaseColor(phase: String): Color {
    val colors = MaterialTheme.colorScheme
    return when (phase) {
        "connected" -> colors.primary
        "updating", "connecting", "reconnecting" -> colors.tertiary
        "revoked", "paused" -> colors.error
        else -> colors.onSurfaceVariant
    }
}

private fun parseDiagnosticEntry(diagnostic: JsonObject): ParsedDiagnosticEntry? {
    val scopeHeader = listOfNotNull(
        diagnostic["pageId"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() },
        diagnostic["pageInstance"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() },
        diagnostic["componentPath"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() },
        diagnostic["phase"]?.jsonPrimitive?.content?.takeIf { it.isNotEmpty() },
    ).takeIf { it.isNotEmpty() }?.joinToString(" / ")

    val message = diagnostic["message"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }

    val invocations = (diagnostic["invocations"] as? JsonArray)?.take(16)?.mapNotNull { value ->
        val invocation = value as? JsonObject ?: return@mapNotNull null
        val owner = (invocation["owner"] as? JsonPrimitive)?.content ?: return@mapNotNull null
        val name = (invocation["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
        val operation = (invocation["operation"] as? JsonPrimitive)?.content ?: return@mapNotNull null
        val id = (invocation["declarationId"] as? JsonPrimitive)?.content ?: return@mapNotNull null
        "$operation $owner.$name [$id]"
    }?.takeIf { it.isNotEmpty() }?.joinToString("\n")

    val stack = diagnostic["stack"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    val traceDetail = listOfNotNull(invocations, stack).takeIf { it.isNotEmpty() }?.joinToString("\n")

    if (scopeHeader == null && message == null && traceDetail == null) return null
    return ParsedDiagnosticEntry(
        scopeHeader = scopeHeader,
        message = message,
        traceDetail = traceDetail,
    )
}

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginDevelopmentPreview() {
    MaterialTheme {
        PluginDevelopmentContent(
            enabled = true,
            projects = emptyList(),
            diagnostics = emptyMap(),
            link = "",
            busy = false,
            snackbar = remember { SnackbarHostState() },
            onBack = {},
            onLink = {},
            onPair = {},
            onOpen = {},
            onReload = {},
            onRestart = {},
            onReset = {},
            onRevoke = {},
        )
    }
}
