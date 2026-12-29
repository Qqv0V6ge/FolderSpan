@file:Suppress("UNUSED_PARAMETER")

package com.folderspan


import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.notification.NotificationPayload
import com.folderspan.ui.components.file.FileMenuAction
import com.folderspan.ui.screen.main.ToolboxEntry
import com.folderspan.ui.state.main.MainState
import kotlinx.coroutines.CoroutineScope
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
    onFailure: suspend (String) -> Unit,
): (List<FileSimpleInfo>, DiskBase, String) -> List<FileMenuAction> = { _, _, _ -> emptyList() }

@Composable
internal fun pluginToolboxEntries(): List<ToolboxEntry> = emptyList()

internal fun handlePluginNotificationClick(data: NotificationPayload, scope: CoroutineScope, koin: () -> Koin): Boolean =
    data["pluginId"] != null

internal fun acceptPluginDevelopmentLink(value: String?): Boolean = false
