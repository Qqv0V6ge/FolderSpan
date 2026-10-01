package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import com.folderspan.plugin.*
import com.folderspan.utils.LogKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import strings.AppStrings

internal fun pluginPermissionLabel(permission: String) = when (permission) {
    "storage" -> AppStrings.plugin_storage
    "files.read" -> AppStrings.plugin_files_read
    "files.write" -> AppStrings.plugin_files_write
    "network" -> AppStrings.plugin_network
    "notifications" -> AppStrings.plugin_notifications
    "alarms" -> AppStrings.plugin_alarms
    else -> permission
}

@Composable
internal fun PluginConsentHost() {
    val controller = koinInject<PluginConsentController>()
    val pending by controller.request.collectAsState()
    DisposableEffect(controller) { controller.attachHost(); onDispose { controller.detachHost() } }
    pending?.let { request ->
        val manifest = request.details.manifest
        AlertDialog(
            onDismissRequest = { controller.respond(request, false) },
            title = { Text(AppStrings.plugin_consent) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(pluginLocalizedText(manifest.name, Locale.current.language), style = MaterialTheme.typography.titleMedium)
                    Text("${manifest.id} · ${manifest.version}")
                    request.details.developmentSource?.let { Text(AppStrings.plugin_dev_source + ": " + it) }
                    manifest.description?.let { Text(pluginLocalizedText(it, Locale.current.language)) }
                    manifest.permissions.forEach { Text(pluginPermissionLabel(it)) }
                    PluginScopeDetails(manifest)
                }
            },
            confirmButton = { TextButton({ controller.respond(request, true) }) { Text(AppStrings.plugin_allow) } },
            dismissButton = { TextButton({ controller.respond(request, false) }) { Text(AppStrings.ui_cancel) } },
        )
    }
}

@Composable
internal fun PluginScopeDetails(manifest: PluginManifest, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (manifest.permissions.any { it.startsWith("files.") }) {
            Text(AppStrings.plugin_endpoints, style = MaterialTheme.typography.labelLarge)
            Text(manifest.files.endpoints.joinToString(", "))
        }
        if ("network" in manifest.permissions) {
            Text(AppStrings.plugin_hosts, style = MaterialTheme.typography.labelLarge)
            Text(manifest.network.hosts.joinToString("\n"))
        }
    }
}

@Composable
internal fun PluginRuntimeEffect() {
    val manager = koinInject<PluginRuntimeManager>()
    val scheduler = koinInject<PluginAlarmScheduler>()
    val development = koinInject<PluginDevelopmentManager>()
    LaunchedEffect(manager) {
        try {
            manager.initialize()
            development.initialize()
            scheduler.start(this)
            awaitCancellation()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { LogKit.w("Plugin initialization failed: ${failure.message}") }
        finally { scheduler.stop(); withContext(NonCancellable) { development.close(); manager.close() } }
    }
}

@Composable
internal fun PluginFeedbackHost() {
    val manager = koinInject<PluginRuntimeManager>()
    val repository = koinInject<PluginRepository>()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(manager) {
        manager.toasts.collect { event ->
            if (event.global) {
                val name = repository.plugins.value[event.pluginId]?.manifest?.name?.let { pluginLocalizedText(it) } ?: event.pluginId
                snackbar.showSnackbar("$name · ${event.message}")
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { SnackbarHost(snackbar) }
}
