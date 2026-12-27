package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.MAIN_PLUGIN_HOST_ID
import com.folderspan.PlatformType
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.Local
import com.folderspan.data.main.device.DeviceType
import com.folderspan.plugin.*
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

internal fun InstalledPlugin.supportsBrowserCopy(target: PluginTarget): Boolean {
    if ("file" !in target.`when`.targets || "local" !in target.`when`.endpoints || target.selection != null) return false
    return when (target.point) {
        "file.contextMenu", "file.openWith" -> extensions.commands[target.command]?.let {
            it.page != null && !it.background && !it.external && "menu" in it.triggers && it.input in setOf("object", "json")
        } == true
        "file.details" -> extensions.providers[target.provider]?.kind == "MetadataProvider"
        "file.preview" -> extensions.providers[target.provider]?.kind == "PreviewProvider"
        else -> false
    }
}

internal fun InstalledPlugin.canOpenBrowserCopies(): Boolean =
    enabled && developmentBuild == null && "files.read" in grants && "files.read" in manifest.permissions &&
        "local" in manifest.files.endpoints && extensions.targets.values.any { group -> group.any(::supportsBrowserCopy) }

@Composable
internal fun rememberBrowserCopiesEntry(
    repository: PluginRepository,
    runtime: PluginRuntimeManager,
    plugins: Map<String, InstalledPlugin>,
    unavailable: String?,
    authorizationGeneration: Long?,
    selected: String?,
    language: String,
): ((InstalledPlugin) -> Unit)? {
    if (PlatformType != DeviceType.JS || unavailable != null) return null
    val accepted by SettingsUtils.welcomeAgreementAccepted.collectAsState()
    if (!accepted || !WebUiAttachment.hasSession || !WebUiAttachment.connected || WebUiAttachment.stale) return null
    val picker = koinInject<PluginFilePickerController>()
    var target by remember(authorizationGeneration, WebUiAttachment.sessionGeneration, selected) {
        mutableStateOf<InstalledPlugin?>(null)
    }
    target?.let { original ->
        val current = plugins[original.manifest.id]
        if (current != null && current.sameAuthorizationAs(original) && current.canOpenBrowserCopies()) {
            key(original.installationId, original.accessRevision, WebUiAttachment.sessionGeneration, authorizationGeneration) {
                BrowserCopiesHost(original, repository, runtime, picker, language) { target = null }
            }
        } else {
            SideEffect { target = null }
        }
    }
    return { target = it }
}

@Composable
private fun BrowserCopiesHost(
    installed: InstalledPlugin,
    repository: PluginRepository,
    runtime: PluginRuntimeManager,
    picker: PluginFilePickerController,
    language: String,
    dismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var copies by remember { mutableStateOf<BrowserPluginCopies?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val window = PluginWindowLaunchDispatcher.fileWindow
    val session by window.session.collectAsState()
    val active = copies
    DisposableEffect(Unit) {
        onDispose { copies?.close() }
    }
    if (active != null) {
        val closed by active.closed.collectAsState()
        if (closed || !active.isCurrent) {
            SideEffect { dismiss() }
            return
        }
        val child = session
        if (child != null && child.target.pluginId == installed.manifest.id && child.target.projectId == null) {
            // Keep the lease alive while the same-tab window is visible, without a second modal above it.
            DisposableEffect(child) {
                onDispose {
                    window.close(child)
                    active.close()
                }
            }
            return
        }
    }
    val choose = {
        if (!working && active == null) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            working = true
            error = null
            try {
                val origin = checkNotNull(picker.videoPreview.capture(MAIN_PLUGIN_HOST_ID))
                val opened = repository.openBrowserCopies(installed, origin)
                try {
                    ensureActive()
                    if (opened == null) dismiss() else copies = opened
                } finally {
                    if (copies !== opened) opened?.close()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = AppStrings.plugin_browser_copies_failed
            } finally {
                working = false
            }
        }
        Unit
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(AppStrings.plugin_browser_copies_choose) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(installed.i18n.name(installed.manifest, language), style = MaterialTheme.typography.titleMedium)
                Text(installed.manifest.id, style = MaterialTheme.typography.bodySmall)
                if (active == null) {
                    Text(AppStrings.plugin_browser_copies_scope)
                    if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    BrowserCopySelection(active.files) { selected ->
                        val plugin = active.plugin
                        val actions = pluginFileMenuActions(
                            listOf(plugin), active.isCurrent, selected, Local(pathSeparator = "/"), active.directory,
                            runtime, scope, onFailure = { error = it },
                            capturePreviewOrigin = { picker.videoPreview.capture(MAIN_PLUGIN_HOST_ID) },
                            isActive = { active.isCurrent }, language = language,
                        )
                        val file = selected.singleOrNull()
                        val views = file?.let { pluginFileViews(listOf(plugin), it) }.orEmpty()
                        if (actions.isEmpty() && views.isEmpty()) {
                            Text(AppStrings.plugin_browser_copies_no_match, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
                        actions.forEach { action ->
                            OutlinedButton(
                                onClick = { error = null; if (active.isCurrent) action.onClick(false) },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(action.title) }
                        }
                        if (file != null && views.isNotEmpty()) key(file.path) {
                            PluginFileViewPanel(views, mapOf(plugin.manifest.id to plugin), language, runtime) {
                                check(active.isCurrent)
                                runtime.loadFileView(it, file, language)
                            }
                        }
                    }
                }
                error?.let {
                    Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            if (active == null) {
                TextButton(onClick = choose, enabled = !working, modifier = Modifier.testTag("plugin-browser-copies-pick")) {
                    Text(AppStrings.ui_select_file)
                }
            } else {
                TextButton(onClick = dismiss) { Text(AppStrings.ui_close) }
            }
        },
        dismissButton = { if (active == null) TextButton(onClick = dismiss) { Text(AppStrings.ui_cancel) } },
    )
}

@Composable
internal fun BrowserCopySelection(files: List<FileSimpleInfo>, content: @Composable (List<FileSimpleInfo>) -> Unit) {
    var selected by remember(files) { mutableStateOf(files.map { it.path }.toSet()) }
    Text(AppStrings.plugin_browser_copies_selection)
    files.forEach { file ->
        val checked = file.path in selected
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(checked, role = Role.Checkbox) { selected = if (it) selected + file.path else selected - file.path },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked, onCheckedChange = null)
            Spacer(Modifier.width(8.dp))
            Text(file.name)
        }
    }
    content(files.filter { it.path in selected })
}
