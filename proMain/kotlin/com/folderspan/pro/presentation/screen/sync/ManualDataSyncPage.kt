package com.folderspan.pro.presentation.screen.sync

import strings.AppStrings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.folderspan.pro.core.ui.components.AuthStatusTone
import com.folderspan.pro.core.ui.components.ProSnackbarEffect
import com.folderspan.pro.core.ui.components.ProSnackbarHost
import com.folderspan.pro.core.ui.components.proSnackbarPrompt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualDataSyncPage(
    modifier: Modifier = Modifier,
    state: ManualDataSyncUiState,
    categories: List<ManualDataSyncCategoryItem> = ManualDataSyncCategoryItem.defaultItems(),
    onNavigateBack: () -> Unit = {},
    onToggleCategory: (com.folderspan.pro.domain.usecase.ManualSyncCategory) -> Unit = {},
    onSync: () -> Unit = {},
) {
    val canSync = !state.isSyncing && state.selectedCategories.isNotEmpty()
    val snackbarHostState = remember { SnackbarHostState() }
    ProSnackbarEffect(
        hostState = snackbarHostState,
        prompt = proSnackbarPrompt(
            message = state.feedback?.text,
            tone = state.feedback?.tone ?: AuthStatusTone.Info,
        ),
    )

    Scaffold(
        modifier = modifier,
        snackbarHost = {
            ProSnackbarHost(hostState = snackbarHostState)
        },
        topBar = {
            TopAppBar(
                title = { Text(AppStrings.ui_data_synchronization) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack, enabled = !state.isSyncing) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = AppStrings.ui_return)
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (canSync) onSync()
                },
                modifier = Modifier.semantics {
                    if (!canSync) disabled()
                },
                containerColor = if (canSync) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                contentColor = if (canSync) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                icon = {
                    Icon(Icons.Filled.Sync, contentDescription = null)
                },
                text = {
                    Text(if (state.isSyncing) AppStrings.ui_syncing else AppStrings.ui_start_syncing)
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            categories.forEach { item ->
                ManualDataSyncCategoryRow(
                    item = item,
                    checked = item.category in state.selectedCategories,
                    enabled = !state.isSyncing,
                    onToggle = { onToggleCategory(item.category) },
                )
            }

            Spacer(Modifier.weight(1f))

            if (state.isSyncing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ManualDataSyncCategoryRow(
    item: ManualDataSyncCategoryItem,
    checked: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
) {
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onToggle),
        headlineContent = {
            Text(
                text = item.title,
                fontWeight = FontWeight.Medium,
            )
        },
        supportingContent = { Text(item.subtitle) },
        trailingContent = {
            Checkbox(
                checked = checked,
                enabled = enabled,
                onCheckedChange = { onToggle() },
            )
        },
    )
}
