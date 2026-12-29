package com.folderspan.ui.screen.mcp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.folderspan.service.mcp.auth.McpTokenRecord
import com.folderspan.service.mcp.operations.McpAuditEntry
import com.folderspan.service.mcp.operations.McpOperationStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.time.Clock
import strings.AppStrings

private const val PageSize = 50

@Composable
internal fun McpAuditDialog(
    tokens: List<McpTokenRecord>,
    store: McpOperationStore,
    onDismiss: () -> Unit,
) {
    var entries by remember { mutableStateOf(emptyList<McpAuditEntry>()) }
    var offset by remember { mutableStateOf(0) }
    var until by remember { mutableStateOf(Clock.System.now().toEpochMilliseconds() + 1) }
    var lookupId by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var action by remember { mutableStateOf("") }
    var days by remember { mutableStateOf(30) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val statuses = mapOf(
        "" to AppStrings.ui_all,
        "accepted" to AppStrings.ui_mcp_audit_accepted,
        "pending_approval" to AppStrings.ui_mcp_audit_pending_approval,
        "pending_business" to AppStrings.ui_mcp_audit_pending_business,
        "queued" to AppStrings.ui_queue,
        "waiting_conditions" to AppStrings.ui_mcp_audit_waiting_conditions,
        "running" to AppStrings.ui_mcp_audit_running,
        "succeeded" to AppStrings.ui_success,
        "partial" to AppStrings.ui_mcp_audit_partial,
        "failed" to AppStrings.ui_failed,
        "denied" to AppStrings.ui_rejected,
        "expired" to AppStrings.ui_mcp_policy_expired,
        "canceled" to AppStrings.ui_canceled,
        "uncertain" to AppStrings.ui_mcp_audit_uncertain,
    )
    val periods = mapOf(1 to AppStrings.ui_mcp_audit_day, 7 to AppStrings.ui_mcp_audit_week, 30 to AppStrings.ui_mcp_audit_month)
    val callers = tokens.associate { it.lookupId to "${it.name} · ${it.lookupId}" } + ("" to AppStrings.ui_all)
    LaunchedEffect(offset, until, lookupId, status, action, days) {
        loading = true
        failed = false
        try {
            entries = store.audit(
                lookupId = lookupId.ifEmpty { null },
                from = until - days * 86_400_000L,
                until = until,
                action = action.trim().ifEmpty { null },
                status = status.ifEmpty { null },
                offset = offset,
                limit = PageSize + 1,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            entries = emptyList()
            failed = true
        } finally {
            loading = false
        }
    }
    fun page(nextOffset: Int) {
        offset = nextOffset
        scope.launch { listState.scrollToItem(0) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AppStrings.ui_mcp_audit_title) },
        text = {
            LazyColumn(
                modifier = Modifier.testTag("mcp_audit_entries"),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(AppStrings.ui_mcp_audit_retention)
                        Text(AppStrings.ui_mcp_audit_filters, style = MaterialTheme.typography.titleSmall)
                        McpOptionField(
                            AppStrings.ui_mcp_audit_caller,
                            (callers.keys + entries.map { it.lookupId } + lookupId).toList(),
                            lookupId,
                            { callers[it] ?: it },
                        ) { lookupId = it; offset = 0 }
                        McpOptionField(AppStrings.ui_mcp_audit_period, periods.keys.toList(), days, periods::getValue) {
                            days = it
                            offset = 0
                        }
                        McpOptionField(AppStrings.ui_status, statuses.keys.toList(), status, statuses::getValue) {
                            status = it
                            offset = 0
                        }
                        OutlinedTextField(
                            value = action,
                            onValueChange = { action = it.take(120); offset = 0 },
                            modifier = Modifier.fillMaxWidth().testTag("mcp_audit_filter"),
                            label = { Text(AppStrings.ui_mcp_audit_action) },
                            singleLine = true,
                        )
                    }
                }
                when {
                    loading -> item { Text(AppStrings.ui_loading) }
                    failed -> item { Text(AppStrings.ui_mcp_action_failed, color = MaterialTheme.colorScheme.error) }
                    entries.isEmpty() -> item { Text(AppStrings.ui_mcp_audit_empty) }
                    else -> items(entries.take(PageSize)) { entry ->
                        Column {
                            HorizontalDivider()
                            Text("${mcpExpiryText(entry.createdAt)} · ${statuses[entry.status] ?: entry.status}")
                            Text(callers[entry.lookupId] ?: entry.lookupId)
                            Text(entry.action, style = MaterialTheme.typography.titleSmall)
                            Text(AppStrings.ui_mcp_audit_request_id_arg0.format(arg0 = entry.operationId))
                            entry.code?.let { Text(it) }
                        }
                    }
                }
                if (!loading && (offset > 0 || entries.size > PageSize)) {
                    item {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { page(offset - PageSize) }, enabled = offset > 0) {
                                Text(AppStrings.ui_mcp_audit_previous)
                            }
                            TextButton(onClick = { page(offset + PageSize) }, enabled = entries.size > PageSize) {
                                Text(AppStrings.ui_mcp_audit_next)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(AppStrings.ui_close) } },
        dismissButton = {
            TextButton(onClick = { confirmClear = true }, enabled = !clearing) {
                Text(AppStrings.ui_mcp_audit_clear, color = MaterialTheme.colorScheme.error)
            }
        },
    )
    if (confirmClear) {
        McpConfirmationDialog(
            title = AppStrings.ui_mcp_audit_clear,
            message = AppStrings.ui_mcp_audit_clear_hint,
            confirmText = AppStrings.ui_clear,
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                clearing = true
                scope.launch {
                    try {
                        store.clearAudit()
                        entries = emptyList()
                        offset = 0
                        until = Clock.System.now().toEpochMilliseconds() + 1
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        clearing = false
                    }
                }
            },
        )
    }
}
