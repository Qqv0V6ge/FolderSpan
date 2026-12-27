@file:Suppress("UNUSED_PARAMETER")

package com.folderspan


import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.notification.NotificationPayload
import com.folderspan.ui.components.file.FileMenuAction
import com.folderspan.ui.screen.main.ToolboxEntry
import com.folderspan.ui.screen.file.FileListExtensionLabel
import com.folderspan.ui.screen.task.PluginTaskItem
import com.folderspan.ui.state.main.MainState
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import org.koin.core.Koin
import org.koin.core.module.Module
import org.koin.mp.KoinPlatformTools

internal fun pluginModules(): List<Module> = emptyList()

@Composable
internal fun PluginContentHosts() = Unit

@Composable
internal fun PluginRuntimeEffect() = Unit

fun ensurePluginProcessRuntimeStarted(koin: Koin = KoinPlatformTools.defaultContext().get()) = Unit

suspend fun shutdownPluginProcessRuntime(koin: Koin = KoinPlatformTools.defaultContext().get()) = Unit

fun openStandalonePluginPage(target: PluginWindowTarget): Boolean = false

fun closeStandalonePluginPage(target: PluginWindowTarget) = Unit

fun closeStandalonePluginProject(projectId: String) = Unit

fun navigateMainAppForPluginRecovery(mainState: MainState, route: PluginMainRecoveryRoute) = Unit

@Composable
fun PluginStandaloneWindowContent(
    target: PluginWindowTarget,
    hostId: String,
    isWindowFocused: Boolean = true,
    onCloseContainer: () -> Unit,
    onOpenMainRecovery: (PluginMainRecoveryRoute) -> Unit,
    onMetadataChanged: (title: String, pluginName: String, iconBytes: ByteArray?) -> Unit = { _, _, _ -> },
) = Unit

@Composable
internal fun PluginFileFeedbackEffect(snackbar: SnackbarHostState) = Unit

@Composable
internal fun pluginFileMenuActionsProvider(
    scope: CoroutineScope,
    toolbar: Boolean = false,
    onFailure: suspend (String) -> Unit,
): (List<FileSimpleInfo>, DiskBase, String) -> List<FileMenuAction> = { _, _, _ -> emptyList() }

@Composable
internal fun pluginToolboxEntries(): List<ToolboxEntry> = emptyList()

@Composable
internal fun pluginTaskCenterItems(): List<PluginTaskItem> = emptyList()

@Composable
internal fun pluginApplicationEntries(
    point: String,
    arguments: JsonElement = JsonNull,
    onResult: (suspend (JsonElement) -> Unit)? = null,
): List<ToolboxEntry> = emptyList()

@Composable
internal fun pluginFileExtensionLanguage(): String = "en"

@Composable
internal fun pluginFileExtensionGeneration(): Any = emptyList<String>()

internal suspend fun loadPluginFileExtensionLabelsForHost(
    files: List<FileSimpleInfo>,
    revision: Long,
    language: String,
): Map<String, List<FileListExtensionLabel>> = emptyMap()

@Composable
internal fun pluginCommandKeys(): Modifier = Modifier

@Composable
internal fun PluginFileDetails(file: FileSimpleInfo) = Unit

internal fun handlePluginNotificationClick(data: NotificationPayload, scope: CoroutineScope, koin: () -> Koin): Boolean =
    data["pluginId"] != null

internal fun acceptPluginDevelopmentLink(value: String?): Boolean = false
