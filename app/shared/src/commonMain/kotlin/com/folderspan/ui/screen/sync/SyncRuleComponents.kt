package com.folderspan.ui.screen.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.sync.rules.*
import com.folderspan.ui.components.pagestate.PageStateLayout
import com.folderspan.ui.components.pagestate.PageViewState
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.main.*
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import kotlinx.coroutines.CancellationException
import strings.AppStrings

@Composable
internal fun SyncRulesMenu(onImport: () -> Unit, onVariables: () -> Unit, modifier: Modifier = Modifier) {
    var show by remember { mutableStateOf(false) }
    val navigator = LocalAppNavigator.current
    Box(modifier) {
        IconButton(onClick = { show = true }, modifier = Modifier.testTag("sync-rules-menu")) {
            Icon(Icons.Default.MoreVert, AppStrings.sync_rule_ui_menu)
        }
        DropdownMenu(show, onDismissRequest = { show = false }) {
            rulePurchasesMenu?.invoke { show = false }
            ruleMarketRoute?.let { route ->
                DropdownMenuItem(
                    text = { Text(AppStrings.rule_market_market) },
                    onClick = { show = false; navigator?.push(route(false, null)) },
                    modifier = Modifier.testTag("sync-rule-market"),
                )
                DropdownMenuItem(
                    text = { Text(AppStrings.rule_market_mine) },
                    onClick = { show = false; navigator?.push(route(true, null)) },
                    modifier = Modifier.testTag("sync-rule-mine"),
                )
            }
            DropdownMenuItem(
                text = { Text(AppStrings.sync_rule_ui_import) },
                onClick = { show = false; onImport() },
                modifier = Modifier.testTag("sync-rule-import"),
            )
            DropdownMenuItem(
                text = { Text(AppStrings.sync_rule_ui_variables) },
                onClick = { show = false; onVariables() },
                modifier = Modifier.testTag("sync-rule-variables"),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RuleScreen(title: String, content: @Composable (onExit: () -> Unit) -> Unit) {
    val navigator = LocalAppNavigator.currentOrThrow
    val account by ruleAccount.collectAsState(initial = null)
    val exit: () -> Unit = { navigator.pop() }
    AppScaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = exit) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.sync_preview_back) }
                },
            )
        },
    ) { padding ->
        key(account) {
            PageStateLayout(
                state = if (account == null) PageViewState.Loading else PageViewState.Content,
                modifier = Modifier.fillMaxSize().padding(padding).imePadding(),
            ) { content(exit) }
        }
    }
}

internal fun ruleTwoPane(width: Dp, height: Dp, gap: Dp = 0.dp): Boolean =
    gap > 0.dp || calculateWindowSizeClass(width, height) >= WindowSizeClass.Expanded

@Composable
internal fun RuleForm(
    editor: @Composable () -> Unit,
    review: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    separatingPaneGap: Dp = 0.dp,
) {
    val first = rememberScrollState()
    val second = rememberScrollState()
    val spacing = Arrangement.spacedBy(16.dp)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val pane = Modifier.fillMaxHeight().padding(horizontal = 16.dp)
        if (ruleTwoPane(maxWidth, maxHeight, separatingPaneGap)) {
            Row(Modifier.fillMaxSize()) {
                Column(pane.weight(1f).verticalScroll(first).padding(bottom = 24.dp), spacing) { editor() }
                if (separatingPaneGap > 0.dp) Spacer(Modifier.width(separatingPaneGap))
                else VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(pane.weight(1f).verticalScroll(second).padding(bottom = 24.dp), spacing) { review() }
            }
        } else {
            Column(pane.fillMaxWidth().verticalScroll(first).padding(bottom = 24.dp), spacing) {
                editor()
                review()
            }
        }
    }
}

@Composable
internal fun RuleHeading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun RuleNote(text: String, modifier: Modifier = Modifier, warning: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.fillMaxWidth().semantics {
            liveRegion = if (warning) LiveRegionMode.Assertive else LiveRegionMode.Polite
        },
        shape = MaterialTheme.shapes.medium,
        color = if (warning) colors.errorContainer else colors.surfaceContainerLow,
        contentColor = if (warning) colors.onErrorContainer else colors.onSurface,
    ) {
        Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun RuleToggle(text: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun RuleDetail(title: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

internal fun ruleVariableLabel(name: String): String = when (name) {
    "home" -> AppStrings.sync_rule_ui_home
    "documents" -> AppStrings.sync_rule_ui_documents
    "downloads" -> AppStrings.sync_rule_ui_downloads
    "photos" -> AppStrings.sync_rule_ui_photos
    "pictures" -> AppStrings.sync_rule_ui_pictures
    "videos" -> AppStrings.sync_rule_ui_videos
    "music" -> AppStrings.sync_rule_ui_music
    "audio" -> AppStrings.sync_rule_ui_audio
    "recordings" -> AppStrings.sync_rule_ui_recordings
    "screenshots" -> AppStrings.sync_rule_ui_screenshots
    "projects" -> AppStrings.sync_rule_ui_projects
    "archives" -> AppStrings.sync_rule_ui_archives
    "shared" -> AppStrings.sync_rule_ui_shared
    "temporary" -> AppStrings.sync_rule_ui_temporary
    "local" -> AppStrings.sync_rule_ui_local
    "external" -> AppStrings.sync_rule_ui_external
    "remote" -> AppStrings.sync_rule_ui_remote
    "network" -> AppStrings.sync_rule_ui_network
    "cloud" -> AppStrings.sync_rule_ui_cloud
    "backup" -> AppStrings.sync_rule_ui_backup
    "sync" -> AppStrings.sync_rule_ui_sync
    "workspace" -> AppStrings.sync_rule_ui_workspace
    "receive" -> AppStrings.sync_rule_ui_receive
    "export" -> AppStrings.sync_rule_ui_export_location
    "deviceName" -> AppStrings.sync_rule_ui_device_name
    "deviceType" -> AppStrings.sync_rule_ui_device_type
    "os" -> AppStrings.sync_rule_ui_os
    "osVersion" -> AppStrings.sync_rule_ui_os_version
    "arch" -> AppStrings.sync_rule_ui_arch
    "ruleName" -> AppStrings.sync_rule_ui_rule_name
    "taskName" -> AppStrings.sync_rule_ui_task_name
    "sourceName" -> AppStrings.sync_rule_ui_source_name
    "sourceDeviceName" -> AppStrings.sync_rule_ui_source_device_name
    "targetDeviceName" -> AppStrings.sync_rule_ui_target_device_name
    else -> name
}

internal fun Throwable.ruleError(fallback: String = AppStrings.sync_rule_ui_io_error): String {
    if (this is CancellationException) throw this
    return when ((this as? SyncRulePackageException)?.error) {
        SyncRulePackageError.TooLarge -> AppStrings.sync_rule_ui_large
        SyncRulePackageError.InvalidFormat -> AppStrings.sync_rule_ui_invalid
        SyncRulePackageError.UnsupportedVersion -> AppStrings.sync_rule_ui_version
        SyncRulePackageError.Integrity -> AppStrings.sync_rule_ui_integrity
        SyncRulePackageError.Protected -> AppStrings.sync_rule_ui_protected
        SyncRulePackageError.Unsafe -> AppStrings.sync_rule_ui_unsafe
        SyncRulePackageError.UnsupportedSelection -> AppStrings.sync_rule_ui_selection
        SyncRulePackageError.UnsupportedReference -> AppStrings.sync_rule_ui_reference
        null -> fallback
    }
}

@Composable
internal fun RulePolicy(rule: SyncRule, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RuleHeading(AppStrings.sync_rule_ui_policy)
        RuleDetail(AppStrings.sync_mode_label, syncModeLabel(rule.mode))
        if (rule.mode != SyncMode.Update) {
            val risk = when (rule.mode) {
                SyncMode.Mirror -> AppStrings.sync_rule_ui_mirror
                SyncMode.Bidirectional -> AppStrings.sync_rule_ui_bidi
                else -> AppStrings.sync_mode_backup_clean_hint
            }
            RuleNote(risk + " " + AppStrings.sync_rule_ui_first_run, warning = true)
        }
        val conflict = if (rule.mode == SyncMode.Bidirectional) {
            when (rule.bidiConflictPolicy) {
                SyncBidiConflictPolicy.KeepBoth -> AppStrings.sync_bidi_keep_both
                SyncBidiConflictPolicy.Newer -> AppStrings.sync_bidi_newer
                SyncBidiConflictPolicy.Source -> AppStrings.sync_bidi_source
                SyncBidiConflictPolicy.Target -> AppStrings.sync_bidi_target
            }
        } else {
            when (rule.conflictPolicy) {
                SyncConflictPolicy.Replace -> AppStrings.sync_preview_overwrite
                SyncConflictPolicy.Skip -> AppStrings.ui_skip
                SyncConflictPolicy.Rename -> AppStrings.ui_rename
            }
        }
        RuleDetail(AppStrings.sync_preview_conflicts, conflict)
        if (rule.recycleEnabled) RuleDetail(AppStrings.sync_retention_days, rule.recycleRetentionDays.toString())
        else RuleNote(AppStrings.sync_preview_no_recycle, warning = true)
        RuleDetail(AppStrings.sync_delete_threshold, rule.deleteThreshold.toString())
        RuleDetail(AppStrings.sync_include_rules, buildList {
            if (rule.includeSubdirectories) add(AppStrings.ui_contains_subdirectories)
            if (rule.includeEmptyDirectories) add(AppStrings.ui_synchronize_empty_directories)
            if (rule.includeRaw.isNotBlank()) add(rule.includeRaw)
        }.joinToString("\n").ifBlank { AppStrings.sync_include_rules_hint })
        RuleDetail(AppStrings.ui_filter_rules, rule.filterRaw.ifBlank { AppStrings.sync_rule_ui_none })
        if (rule.useIgnoreFiles) RuleDetail(AppStrings.ui_ignore_files, rule.ignoreFileNames.joinToString(", "))
        RuleDetail(AppStrings.sync_rule_ui_conditions, buildList {
            add(syncScheduleLabel(rule.scheduleType, rule.intervalMinutes, rule.scheduleTimeMinutes, rule.scheduleWeekdays))
            if (rule.triggerOnDeviceConnect) add(AppStrings.sync_event_device)
            if (rule.triggerOnNetworkAvailable) add(AppStrings.sync_event_network)
            if (rule.requireWifi) add(AppStrings.sync_require_wifi)
            if (rule.requireCharging) add(AppStrings.sync_require_charging)
        }.joinToString("\n"))
        RuleDetail(AppStrings.ui_notification, when (rule.notifyLevel) {
            SyncNotifyLevel.All -> AppStrings.sync_notify_all
            SyncNotifyLevel.FailuresAndConfirmations -> AppStrings.sync_notify_failures_confirmations
            SyncNotifyLevel.Off -> AppStrings.sync_notify_off
        })
        RuleDetail(AppStrings.sync_retry_count, rule.retryCount.toString())
        RuleDetail(AppStrings.sync_timeout_seconds, rule.timeoutSeconds.toString())
        RuleDetail(AppStrings.sync_parallelism, rule.parallelism.toString())
    }
}
