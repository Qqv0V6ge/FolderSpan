package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.folderspan.extensions.formatBytes
import com.folderspan.plugin.PluginDevicePartition
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginStorageUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import strings.AppStrings

private fun PluginDevicePartition.label() = when (this) {
    PluginDevicePartition.Local -> AppStrings.plugin_partition_local
    PluginDevicePartition.Cache -> AppStrings.plugin_partition_cache
    PluginDevicePartition.Database -> AppStrings.plugin_partition_database
    PluginDevicePartition.Credentials -> AppStrings.plugin_partition_credentials
    PluginDevicePartition.Automation -> AppStrings.plugin_partition_automation
    PluginDevicePartition.SyncCheckpoints -> AppStrings.plugin_partition_sync
}

@Composable
internal fun PluginPartitionDialog(
    repository: PluginRepository, id: String, title: String, onChange: () -> Unit, onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var usage by remember(repository, id) { mutableStateOf<PluginStorageUsage?>(null) }
    var selected by remember(repository, id) { mutableStateOf<PluginDevicePartition?>(null) }
    var busy by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    suspend fun refresh() {
        usage = repository.storageUsage(id)
        failed = usage == null
    }
    LaunchedEffect(repository, id) {
        try { refresh() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { busy = false }
    }
    val partition = selected
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(partition?.label() ?: AppStrings.plugin_partition_title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                when {
                    failed -> Text(AppStrings.plugin_partition_error, color = MaterialTheme.colorScheme.error)
                    busy -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    partition != null -> Text(AppStrings.plugin_partition_confirm.format(arg0 = partition.label(),
                        arg1 = (usage?.partitions?.get(partition) ?: 0L).formatBytes()))
                    else -> {
                        Text(AppStrings.plugin_partition_hint, style = MaterialTheme.typography.bodySmall)
                        for (item in PluginDevicePartition.entries) {
                            val bytes = usage?.partitions?.get(item) ?: 0L
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.label())
                                    Text(bytes.formatBytes(), style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(onClick = { selected = item }, enabled = bytes > 0,
                                    modifier = Modifier.testTag("plugin-clear-$item")) { Text(AppStrings.plugin_partition_clear) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (partition == null || failed) TextButton(onClick = onDismiss, enabled = !busy) { Text(AppStrings.ui_close) }
            else TextButton(enabled = !busy, modifier = Modifier.testTag("plugin-confirm-partition"), onClick = {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            repository.clearStorageData(id, confirmed = true, partition = partition, installationId = requireNotNull(usage?.installationId))
                            selected = null
                            onChange()
                            refresh()
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { busy = false }
                    }
                }
            }) { Text(AppStrings.plugin_partition_clear) }
        },
        dismissButton = {
            if (partition != null && !failed) TextButton(onClick = { selected = null }, enabled = !busy) { Text(AppStrings.ui_cancel) }
        },
    )
}
