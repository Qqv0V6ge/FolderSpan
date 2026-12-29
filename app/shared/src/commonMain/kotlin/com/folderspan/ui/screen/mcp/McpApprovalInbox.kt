package com.folderspan.ui.screen.mcp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.folderspan.service.mcp.operations.McpApproval
import com.folderspan.service.mcp.operations.McpApprovalQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

@Composable
internal fun mcpPendingCount(): Int = koinInject<McpApprovalQueue>().pending.collectAsState().value.size

@Composable
internal fun McpApprovalInbox() {
    val queue = koinInject<McpApprovalQueue>()
    val pending by queue.pending.collectAsState()
    McpApprovalInbox(pending, queue::respond)
}

@Composable
internal fun McpApprovalInbox(pending: List<McpApproval>, respond: suspend (String, Boolean) -> Boolean) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    if (pending.isNotEmpty()) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("mcp_approval_inbox"),
        ) {
            Text(AppStrings.ui_mcp_audit_pending_arg0.format(arg0 = pending.size.toString()))
        }
    }
    if (!open) return

    fun close() {
        if (submitting) return
        open = false
        selectedId = null
        error = null
    }
    val request = pending.firstOrNull { it.operationId == selectedId }
    fun submit(approved: Boolean) {
        if (request == null || submitting) return
        submitting = true
        scope.launch {
            try {
                if (respond(request.operationId, approved)) {
                    selectedId = null
                    open = false
                } else {
                    error = AppStrings.ui_mcp_audit_expired
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = AppStrings.ui_mcp_action_failed
            } finally {
                submitting = false
            }
        }
    }
    AlertDialog(
        onDismissRequest = ::close,
        title = { Text(AppStrings.ui_mcp_audit_review) },
        text = {
            when {
                submitting -> Text(AppStrings.ui_loading)
                error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                pending.isEmpty() || (selectedId != null && request == null) -> Text(AppStrings.ui_mcp_audit_expired)
                request == null -> LazyColumn {
                    items(pending, key = { it.operationId }) { item ->
                        ListItem(
                            headlineContent = { Text(item.caller) },
                            supportingContent = { Text(item.action) },
                            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { selectedId = item.operationId },
                        )
                    }
                }
                else -> Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(AppStrings.ui_mcp_audit_caller_arg0.format(arg0 = request.caller))
                    Text(request.action, style = MaterialTheme.typography.titleMedium)
                    Text(request.summary)
                    Text(AppStrings.ui_mcp_audit_expires_arg0.format(arg0 = mcpExpiryText(request.expiresAt)))
                    Text(AppStrings.ui_mcp_audit_once_hint, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (request != null && error == null) {
                Button(onClick = { submit(true) }, enabled = !submitting) {
                    Text(AppStrings.ui_mcp_audit_allow_once)
                }
            } else {
                TextButton(onClick = ::close, enabled = !submitting) { Text(AppStrings.ui_close) }
            }
        },
        dismissButton = {
            if (request != null && error == null) {
                TextButton(onClick = { submit(false) }, enabled = !submitting) { Text(AppStrings.ui_reject) }
            }
        },
    )
}
