package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.folderspan.ui.components.layout.groupedListItemShape
import com.folderspan.ui.components.pagestate.PageStateTestTags
import com.folderspan.ui.navigation.LocalAppNavigator
import strings.AppStrings

internal fun splitSyncStart(width: Dp, height: Dp, gap: Dp = 0.dp): Boolean =
    ruleTwoPane(width, height, gap) || (width >= 600.dp && height < 440.dp)

@Composable
internal fun SyncStart(
    onCreate: () -> Unit,
    onImport: () -> Unit,
    onVariables: () -> Unit,
    modifier: Modifier = Modifier,
    separatingPaneGap: Dp = 0.dp,
) {
    BoxWithConstraints(modifier.fillMaxSize().testTag(PageStateTestTags.Empty)) {
        val split = splitSyncStart(maxWidth, maxHeight, separatingPaneGap)
        val pane = Modifier.padding(horizontal = if (maxWidth < 600.dp) 16.dp else 24.dp)
        val tools = @Composable { content: Modifier ->
            Column(content, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                RuleHeading(AppStrings.sync_rule_ui_menu)
                SyncRuleActions(onImport, onVariables)
            }
        }
        if (split) {
            Row(Modifier.fillMaxSize()) {
                val column = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                Box(column, contentAlignment = Alignment.Center) {
                    NewSyncTask(onCreate, pane)
                }
                Spacer(Modifier.width(separatingPaneGap))
                Box(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center) {
                    tools(pane.padding(bottom = 16.dp))
                }
            }
        } else {
            val compact = maxHeight < 560.dp
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).then(pane)
                    .padding(bottom = if (compact) 16.dp else 24.dp),
                verticalArrangement = Arrangement.spacedBy(if (compact) 20.dp else 32.dp, Alignment.CenterVertically),
            ) {
                NewSyncTask(onCreate, compact = compact)
                tools(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun NewSyncTask(onCreate: () -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val folderSize = if (compact) 56.dp else 80.dp
        Box(Modifier.size(width = folderSize * 2, height = folderSize + 8.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Folder, null, Modifier.align(Alignment.CenterStart).size(folderSize).rotate(-8f),
                tint = colors.primaryContainer)
            Icon(Icons.Default.Folder, null, Modifier.align(Alignment.CenterEnd).size(folderSize).rotate(8f),
                tint = colors.tertiaryContainer)
            Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.surface) {
                Icon(Icons.Default.Sync, null, Modifier.padding(8.dp).size(if (compact) 24.dp else 32.dp),
                    tint = colors.primary)
            }
        }
        Text(AppStrings.ui_no_sync_tasks_yet, Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(AppStrings.sync_start_hint, style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
        if (!compact) Spacer(Modifier.height(4.dp))
        Button(onClick = onCreate, modifier = Modifier.testTag("sync-start-new")) {
            Icon(Icons.Default.Add, null, Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(AppStrings.ui_add_new_task)
        }
    }
}

@Composable
internal fun SyncRulesMenu(onImport: () -> Unit, onVariables: () -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    FilledTonalButton(onClick = { open = true }, modifier = modifier.testTag("sync-rules-menu")) {
        Text(AppStrings.sync_rule_ui_menu)
    }
    if (open) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(Modifier.padding(16.dp).widthIn(max = 480.dp), shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(AppStrings.sync_rule_ui_menu, Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleLarge)
                        IconButton({ open = false }) { Icon(Icons.Default.Close, AppStrings.ui_close) }
                    }
                    SyncRuleActions(onImport, onVariables, onDismiss = { open = false })
                }
            }
        }
    }
}

@Composable
private fun SyncRuleActions(
    onImport: () -> Unit,
    onVariables: () -> Unit,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit = {},
) {
    val navigator = LocalAppNavigator.current
    val market = ruleMarketRoute
    val count = if (market != null) 3 else 2
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (market != null) {
            RuleShortcut(0, count, Icons.Default.Storefront, AppStrings.rule_market_browse,
                AppStrings.rule_market_browse_hint, Modifier.testTag("sync-rule-market")) {
                onDismiss()
                navigator?.push(market(false, null))
            }
        }
        RuleShortcut(count - 2, count, Icons.Default.FileOpen, AppStrings.sync_start_file,
            AppStrings.sync_start_file_hint, Modifier.testTag("sync-rule-import")) {
            onDismiss()
            onImport()
        }
        RuleShortcut(count - 1, count, Icons.Default.FolderSpecial, AppStrings.sync_rule_ui_variables,
            AppStrings.sync_start_locations_hint, Modifier.testTag("sync-rule-variables")) {
            onDismiss()
            onVariables()
        }
    }
}

@Composable
private fun RuleShortcut(
    index: Int, count: Int, icon: ImageVector, title: String, description: String,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth().semantics { role = Role.Button },
        shape = groupedListItemShape(index, count), color = colors.surfaceContainerLowest) {
        ListItem(
            headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
            supportingContent = { Text(description, style = MaterialTheme.typography.bodyMedium) },
            leadingContent = { Icon(icon, null, tint = colors.primary) },
            trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
            colors = ListItemDefaults.colors(containerColor = colors.surfaceContainerLowest),
        )
    }
}

