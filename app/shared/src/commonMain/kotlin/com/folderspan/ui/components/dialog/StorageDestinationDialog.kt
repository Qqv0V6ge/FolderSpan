package com.folderspan.ui.components.dialog

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.network.NetworkEntry
import com.folderspan.ui.state.main.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import com.folderspan.extensions.timestampToYMDHM
import kotlin.time.Clock
import org.koin.compose.koinInject
import strings.AppStrings

@Composable
fun StorageCopyDialogContainer(sources: List<FileSimpleInfo>, onDismiss: () -> Unit) {
    val state = koinInject<SyncState>()
    StorageDestinationDialogContainer(
        sizes = sources.filterNot { it.isDirectory }.map { it.size },
        onDismiss = onDismiss,
        onConfirm = { destinations ->
            state.submitStorageCopy(AppStrings.ui_storage_group, sources, destinations).getOrThrow()
            onDismiss()
        },
    )
}

@Composable
fun StorageDestinationDialogContainer(
    initial: List<StorageDestination>? = null,
    sizes: List<Long> = emptyList(),
    allowMultiple: Boolean = true,
    onDismiss: () -> Unit,
    onConfirm: suspend (List<StorageDestination>) -> Unit,
) {
    val networkState = koinInject<NetworkState>()
    val scope = rememberCoroutineScope()
    val default = networkState.defaultDestination
    var selected by remember { mutableStateOf(initial ?: listOfNotNull(default)) }
    var recommendations by remember { mutableStateOf(emptyList<StorageRecommendation>()) }
    var browsing by remember { mutableStateOf<NetworkEntry?>(null) }
    var pendingPath by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(networkState.defaultDestinationError) }
    var refresh by remember { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = Clock.System.now().toEpochMilliseconds()
        }
    }
    val displayed = recommendStorageTargets(recommendations.map { it.metadata }, sizes,
        listOfNotNull(default?.networkEntryId), now)
    val entries = networkState.entries.toList()
    LaunchedEffect(entries, selected, refresh) {
        busy = true
        try {
            val candidates = (selected + entries.map { entry ->
                entry.storageDestination(entry.network.pathSeparator,
                    entry.network.getFile(entry.network.pathSeparator).getOrNull()?.storageReference)
            }).distinct()
            val metadata = candidates.map { networkState.refreshStorageMetadata(it) }
            recommendations = recommendStorageTargets(metadata, sizes, listOfNotNull(default?.networkEntryId))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message }
        finally { busy = false }
    }

    FullSizeFileSelectorDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(AppStrings.ui_storage_recommendations, style = MaterialTheme.typography.headlineSmall) },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text(AppStrings.ui_cancel) }
        },
        confirmButton = {
            TextButton(
                enabled = selected.isNotEmpty() && !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            selected.forEach { networkState.validateStorageDestination(it).getOrThrow() }
                            val checked = recommendStorageTargets(selected.map { networkState.refreshStorageMetadata(it) }, sizes)
                            check(checked.all { it.eligible }) { AppStrings.ui_storage_no_candidate }
                            onConfirm(selected.toList())
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { error = failure.message ?: AppStrings.ui_storage_no_candidate }
                        finally { busy = false }
                    }
                },
            ) { Text(AppStrings.ui_confirm) }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            TextButton(onClick = { refresh++ }, enabled = !busy) { Text(AppStrings.ui_storage_refresh) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
            error?.let {
                Text(it, Modifier.fillMaxWidth().padding(horizontal = 24.dp).semantics {
                    liveRegion = LiveRegionMode.Assertive
                }, color = MaterialTheme.colorScheme.error)
            }
            if (default != null && recommendations.any { it.metadata.destination == default && !it.eligible }) {
                Text(AppStrings.ui_storage_default_invalid, Modifier.padding(horizontal = 24.dp),
                    color = MaterialTheme.colorScheme.error)
            }
            if (recommendations.isEmpty() && !busy) Text(AppStrings.ui_storage_no_candidate, Modifier.padding(24.dp))
            StorageDestinationList(
                recommendations = displayed,
                selected = selected,
                names = entries.associate { it.id to it.network.name },
                onToggle = { destination, checked ->
                    if (!busy) selected = if (!checked) selected - destination
                        else if (allowMultiple) selected + destination else listOf(destination)
                },
                onBrowse = { destination -> if (!busy) browsing = entries.firstOrNull { it.id == destination.networkEntryId } },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
    browsing?.let { entry ->
        SyncPathSelectorDialog(
            title = AppStrings.ui_select_target_path,
            deskType = entry.network,
            selectedPath = entry.network.pathSeparator,
            onConfirm = { pendingPath = it },
            onConfirmFile = { file ->
                val destination = entry.storageDestination(pendingPath, file?.storageReference)
                selected = if (allowMultiple) (selected + destination).distinct() else listOf(destination)
                browsing = null
            },
            onDismiss = { browsing = null },
        )
    }
}

@Composable
internal fun StorageDestinationList(
    recommendations: List<StorageRecommendation>,
    selected: List<StorageDestination>,
    names: Map<Long?, String>,
    onToggle: (StorageDestination, Boolean) -> Unit,
    onBrowse: (StorageDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier) {
        items(recommendations, key = { it.metadata.destination.toString() }) { recommendation ->
            val destination = recommendation.metadata.destination
            val label = names[destination.networkEntryId] ?: AppStrings.ui_storage_default_invalid
            ListItem(
                headlineContent = { Text(label) },
                supportingContent = {
                    Column {
                        Text(destination.path)
                        Text(recommendation.reasons.joinToString(" · ") { it.label() })
                        Text(AppStrings.ui_storage_metadata_updated + ": " +
                            recommendation.metadata.refreshedAt.timestampToYMDHM(),
                            style = MaterialTheme.typography.bodySmall)
                    }
                },
                leadingContent = {
                    Checkbox(
                        checked = destination in selected,
                        enabled = recommendation.eligible || destination in selected,
                        onCheckedChange = { checked ->
                            onToggle(destination, checked)
                        },
                        modifier = Modifier.semantics { contentDescription = label + " " + destination.path },
                    )
                },
                trailingContent = {
                    if (names.containsKey(destination.networkEntryId)) IconButton(
                        onClick = { onBrowse(destination) },
                    ) { Icon(Icons.Default.FolderOpen, AppStrings.ui_select_target_path) }
                },
            )
        }
    }
}

private fun StorageRecommendationReason.label(): String = when (this) {
    StorageRecommendationReason.Preferred -> AppStrings.ui_storage_preferred
    StorageRecommendationReason.Eligible -> AppStrings.ui_storage_eligible
    StorageRecommendationReason.Unavailable -> AppStrings.ui_storage_unavailable
    StorageRecommendationReason.ReadOnly -> AppStrings.ui_storage_readonly
    StorageRecommendationReason.FileTooLarge -> AppStrings.ui_storage_file_large
    StorageRecommendationReason.InsufficientSpace -> AppStrings.ui_storage_space
    StorageRecommendationReason.UnknownCapacity -> AppStrings.ui_storage_unknown_capacity
    StorageRecommendationReason.Stale -> AppStrings.ui_storage_stale
}
