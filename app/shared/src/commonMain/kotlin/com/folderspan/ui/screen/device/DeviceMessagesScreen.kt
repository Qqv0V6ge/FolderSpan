package com.folderspan.ui.screen.device

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.clipboard.writeClipboardText
import com.folderspan.extensions.timestampToAdaptiveDateTime
import com.folderspan.service.message.DEVICE_MESSAGE_MAX_BODY_BYTES
import com.folderspan.service.message.DeviceConversationSummary
import com.folderspan.service.message.DeviceMessageDirection
import com.folderspan.service.message.DeviceMessageEndpointIdentity
import com.folderspan.service.message.DeviceMessagePersistenceException
import com.folderspan.service.message.DeviceMessageStatus
import com.folderspan.service.message.DeviceMessageTransferError
import com.folderspan.service.message.DeviceMessageTransferException
import com.folderspan.service.message.DeviceMessageTransport
import com.folderspan.service.message.DeviceMessageValidationException
import com.folderspan.service.message.DeviceStoredMessage
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.state.main.DeviceState
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import strings.AppStrings

private const val DEVICE_MESSAGE_PAGE_SIZE = 50L
private const val DEVICE_MESSAGE_COLLAPSED_CHARACTER_COUNT = 480

internal fun buildDeviceMessagePeerIds(
    summaries: List<DeviceConversationSummary>,
    endpoints: Set<DeviceMessageEndpointIdentity>,
): List<String> {
    val lastMessageByPeer = summaries.associate { summary ->
        summary.peerDeviceId to summary.lastMessageAtMillis
    }
    return (lastMessageByPeer.keys + endpoints.map(DeviceMessageEndpointIdentity::peerDeviceId))
        .distinct()
        .sortedWith(
            compareByDescending<String> { peerDeviceId -> lastMessageByPeer[peerDeviceId] ?: Long.MIN_VALUE }
                .thenBy { peerDeviceId -> peerDeviceId },
        )
}

internal fun canSendDeviceMessage(
    body: String,
    bodyUtf8Length: Int,
    endpointOnline: Boolean,
    operationInProgress: Boolean,
): Boolean = endpointOnline &&
    !operationInProgress &&
    body.isNotBlank() &&
    bodyUtf8Length in 1..DEVICE_MESSAGE_MAX_BODY_BYTES

internal fun shouldCollapseDeviceMessageBody(body: String): Boolean =
    body.length > DEVICE_MESSAGE_COLLAPSED_CHARACTER_COUNT

class DeviceMessagesScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val deviceState = koinInject<DeviceState>()
        val conversations by deviceState.deviceMessageConversations.collectAsState()
        val endpoints by deviceState.deviceMessageLiveEndpoints.collectAsState()
        val peerIds = buildDeviceMessagePeerIds(conversations, endpoints)
        val summaries = conversations.associateBy(DeviceConversationSummary::peerDeviceId)

        LaunchedEffect(Unit) {
            deviceState.refreshDeviceMessageConversations()
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text(AppStrings.device_messages) },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = AppStrings.ui_return,
                            )
                        }
                    },
                )
            },
        ) { padding ->
            if (peerIds.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = AppStrings.device_message_no_conversations,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(peerIds, key = { peerDeviceId -> peerDeviceId }) { peerDeviceId ->
                        val peerEndpoints = endpoints
                            .filter { identity -> identity.peerDeviceId == peerDeviceId }
                            .sortedBy { identity -> identity.transport.name }
                        val summary = summaries[peerDeviceId]
                        val displayName = deviceState.socketDevices
                            .firstOrNull { device -> device.id == peerDeviceId }
                            ?.name
                            ?.takeIf(String::isNotBlank)
                            ?: peerDeviceId
                        DeviceMessageConversationCard(
                            peerDeviceId = peerDeviceId,
                            displayName = displayName,
                            summary = summary,
                            endpoints = peerEndpoints,
                            onClick = {
                                navigator.push(
                                    DeviceMessageScreen(
                                        peerDeviceId = peerDeviceId,
                                        deviceName = displayName,
                                        initialEndpoint = peerEndpoints.singleOrNull(),
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceMessageConversationCard(
    peerDeviceId: String,
    displayName: String,
    summary: DeviceConversationSummary?,
    endpoints: List<DeviceMessageEndpointIdentity>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (endpoints.isNotEmpty()) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.38f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Message, contentDescription = null)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (displayName != peerDeviceId) {
                        Text(
                            text = peerDeviceId,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if ((summary?.unreadCount ?: 0L) > 0L) {
                    Badge {
                        Text(summary!!.unreadCount.coerceAtMost(99L).toString())
                    }
                }
            }
            Text(
                text = if (endpoints.isNotEmpty()) {
                    AppStrings.device_message_online
                } else {
                    AppStrings.device_message_offline
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (endpoints.isNotEmpty()) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            summary?.let {
                Text(
                    text = it.lastMessageAtMillis.timestampToAdaptiveDateTime(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

data class DeviceMessageScreen(
    val peerDeviceId: String,
    val deviceName: String,
    val initialEndpoint: DeviceMessageEndpointIdentity? = null,
) : AppScreenRoute {
    override val routeKey: String = "DeviceMessageScreen:$peerDeviceId"

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val deviceState = koinInject<DeviceState>()
        val liveEndpoints by deviceState.deviceMessageLiveEndpoints.collectAsState()
        val selectedEndpoint by deviceState.selectedDeviceMessageEndpoint.collectAsState()
        val revision by deviceState.deviceMessageRevision.collectAsState()
        val peerEndpoints = liveEndpoints
            .filter { identity -> identity.peerDeviceId == peerDeviceId }
            .sortedWith(compareBy<DeviceMessageEndpointIdentity> { it.transport.name }.thenBy { it.connectionId })
        val activeEndpoint = selectedEndpoint?.takeIf { identity ->
            identity.peerDeviceId == peerDeviceId && identity in liveEndpoints
        }
        val endpointOnline = activeEndpoint != null
        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }
        val listState = rememberLazyListState()
        var messages by remember(peerDeviceId) { mutableStateOf<List<DeviceStoredMessage>>(emptyList()) }
        var hasOlderMessages by remember(peerDeviceId) { mutableStateOf(false) }
        var loadingOlder by remember(peerDeviceId) { mutableStateOf(false) }
        var draft by remember(peerDeviceId) { mutableStateOf("") }
        var sending by remember(peerDeviceId) { mutableStateOf(false) }
        var retryingMessageIds by remember(peerDeviceId) { mutableStateOf<Set<String>>(emptySet()) }
        var showDeleteDialog by remember(peerDeviceId) { mutableStateOf(false) }
        val bodyUtf8Length = remember(draft) { draft.encodeToByteArray().size }
        val bodyTooLarge = bodyUtf8Length > DEVICE_MESSAGE_MAX_BODY_BYTES
        val canSend = canSendDeviceMessage(draft, bodyUtf8Length, endpointOnline, sending)

        suspend fun reloadMessages(scrollToBottom: Boolean) {
            val page = deviceState.loadDeviceMessagePage(peerDeviceId, DEVICE_MESSAGE_PAGE_SIZE)
            messages = page.asReversed()
            hasOlderMessages = page.size.toLong() == DEVICE_MESSAGE_PAGE_SIZE
            if (scrollToBottom && messages.isNotEmpty()) {
                listState.scrollToItem(messages.lastIndex)
            }
        }

        LaunchedEffect(peerDeviceId, initialEndpoint?.connectionId) {
            deviceState.openDeviceMessageConversation(peerDeviceId, initialEndpoint)
        }
        DisposableEffect(peerDeviceId) {
            onDispose { deviceState.closeDeviceMessageConversation(peerDeviceId) }
        }
        LaunchedEffect(revision, peerDeviceId) {
            reloadMessages(scrollToBottom = true)
        }

        if (showDeleteDialog) {
            AlertDialog(
                onDismissRequest = { showDeleteDialog = false },
                title = { Text(AppStrings.device_message_delete_confirm_title) },
                text = { Text(AppStrings.device_message_delete_confirm_body) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            scope.launch {
                                deviceState.deleteDeviceMessageConversation(peerDeviceId)
                                showDeleteDialog = false
                                navigator.pop()
                            }
                        },
                    ) { Text(AppStrings.ui_delete) }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteDialog = false }) {
                        Text(AppStrings.ui_cancel)
                    }
                },
            )
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(deviceName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = if (endpointOnline) {
                                    AppStrings.device_message_online
                                } else {
                                    AppStrings.device_message_offline
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = navigator::pop) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = AppStrings.ui_return,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = AppStrings.device_message_delete_conversation,
                            )
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                DeviceMessageEndpointSelector(
                    endpoints = peerEndpoints,
                    selectedEndpoint = activeEndpoint,
                    onEndpointSelected = deviceState::selectDeviceMessageEndpoint,
                    modifier = Modifier.fillMaxWidth(),
                )
                HorizontalDivider()
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (hasOlderMessages) {
                        item(key = "load-older") {
                            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                TextButton(
                                    enabled = !loadingOlder,
                                    onClick = {
                                        val oldest = messages.firstOrNull() ?: return@TextButton
                                        loadingOlder = true
                                        scope.launch {
                                            val older = deviceState.loadOlderDeviceMessages(
                                                peerDeviceId = peerDeviceId,
                                                beforeSentAtMillis = oldest.sentAtMillis,
                                                beforeLocalId = oldest.localId,
                                                limit = DEVICE_MESSAGE_PAGE_SIZE,
                                            )
                                            messages = older.asReversed() + messages
                                            hasOlderMessages = older.size.toLong() == DEVICE_MESSAGE_PAGE_SIZE
                                            loadingOlder = false
                                        }
                                    },
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(AppStrings.device_message_load_older)
                                }
                            }
                        }
                    }
                    if (messages.isEmpty()) {
                        item(key = "empty") {
                            Box(
                                modifier = Modifier.fillParentMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = AppStrings.device_message_no_history,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        items(
                            items = messages,
                            key = { message -> message.localId },
                            contentType = { message -> message.direction },
                        ) { message ->
                            DeviceMessageBubble(
                                message = message,
                                canRetry = endpointOnline &&
                                    message.status in setOf(DeviceMessageStatus.Failed, DeviceMessageStatus.Unconfirmed) &&
                                    message.messageId !in retryingMessageIds,
                                onCopy = {
                                    scope.launch {
                                        val copied = writeClipboardText(message.body)
                                        snackbarHostState.showSnackbar(
                                            if (copied) AppStrings.ui_copied else AppStrings.ui_copy_failed,
                                        )
                                    }
                                },
                                onRetry = {
                                    val endpoint = activeEndpoint ?: return@DeviceMessageBubble
                                    retryingMessageIds = retryingMessageIds + message.messageId
                                    scope.launch {
                                        val result = deviceState.retryDeviceMessage(endpoint, message.messageId)
                                        retryingMessageIds = retryingMessageIds - message.messageId
                                        result.exceptionOrNull()?.let { failure ->
                                            snackbarHostState.showSnackbar(deviceMessageFailureText(failure))
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                DeviceMessageComposer(
                    value = draft,
                    onValueChange = { draft = it },
                    bodyUtf8Length = bodyUtf8Length,
                    bodyTooLarge = bodyTooLarge,
                    online = endpointOnline,
                    sending = sending,
                    canSend = canSend,
                    onSend = {
                        val endpoint = activeEndpoint ?: return@DeviceMessageComposer
                        val body = draft
                        sending = true
                        scope.launch {
                            val result = deviceState.sendDeviceMessage(endpoint, body)
                            sending = false
                            if (result.isSuccess) {
                                draft = ""
                            } else {
                                snackbarHostState.showSnackbar(
                                    deviceMessageFailureText(result.exceptionOrNull()),
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun DeviceMessageEndpointSelector(
    endpoints: List<DeviceMessageEndpointIdentity>,
    selectedEndpoint: DeviceMessageEndpointIdentity?,
    onEndpointSelected: (DeviceMessageEndpointIdentity) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = if (endpoints.isEmpty()) {
                AppStrings.device_message_offline_send_disabled
            } else {
                AppStrings.device_message_choose_connection
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (endpoints.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                endpoints.forEach { endpoint ->
                    val duplicates = endpoints.count { it.transport == endpoint.transport } > 1
                    FilterChip(
                        selected = selectedEndpoint == endpoint,
                        onClick = { onEndpointSelected(endpoint) },
                        label = {
                            Text(
                                buildString {
                                    append(deviceMessageTransportLabel(endpoint.transport))
                                    if (duplicates) append(" · ${endpoint.connectionId.takeLast(4)}")
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceMessageBubble(
    message: DeviceStoredMessage,
    canRetry: Boolean,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(message.localId) { mutableStateOf(false) }
    val outgoing = message.direction == DeviceMessageDirection.Outgoing
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.86f).widthIn(max = 720.dp),
            shape = MaterialTheme.shapes.large,
            color = if (outgoing) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SelectionContainer {
                    Text(
                        text = message.body,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = if (expanded) Int.MAX_VALUE else 8,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (shouldCollapseDeviceMessageBody(message.body)) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(
                            if (expanded) {
                                AppStrings.device_message_show_less
                            } else {
                                AppStrings.device_message_show_more
                            },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = message.sentAtMillis.timestampToAdaptiveDateTime(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = deviceMessageStatusLabel(message.status),
                            style = MaterialTheme.typography.labelSmall,
                            color = deviceMessageStatusColor(message.status),
                        )
                    }
                    if (canRetry) {
                        TextButton(onClick = onRetry) {
                            Text(AppStrings.device_message_retry)
                        }
                    }
                    IconButton(
                        onClick = onCopy,
                        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            Icons.Default.ContentCopy,
                            contentDescription = AppStrings.device_message_copy,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceMessageComposer(
    value: String,
    onValueChange: (String) -> Unit,
    bodyUtf8Length: Int,
    bodyTooLarge: Boolean,
    online: Boolean,
    sending: Boolean,
    canSend: Boolean,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier, tonalElevation = 2.dp) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!online) {
                Text(
                    text = AppStrings.device_message_offline_send_disabled,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.weight(1f),
                    enabled = online && !sending,
                    minLines = 1,
                    maxLines = 6,
                    isError = bodyTooLarge,
                    placeholder = { Text(AppStrings.device_message_input_placeholder) },
                    supportingText = {
                        Text(
                            if (bodyTooLarge) {
                                AppStrings.device_message_body_too_large
                            } else {
                                AppStrings.device_message_bytes_count.format(arg0 = bodyUtf8Length.toString())
                            },
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                )
                IconButton(
                    onClick = onSend,
                    enabled = canSend,
                    modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = AppStrings.ui_send,
                    )
                }
            }
            if (sending && bodyUtf8Length > 64 * 1024) {
                Text(
                    text = AppStrings.device_message_long_transfer,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun deviceMessageStatusColor(status: DeviceMessageStatus) = when (status) {
    DeviceMessageStatus.Failed -> MaterialTheme.colorScheme.error
    DeviceMessageStatus.Unconfirmed -> MaterialTheme.colorScheme.tertiary
    DeviceMessageStatus.Delivered,
    DeviceMessageStatus.Received -> MaterialTheme.colorScheme.primary
    DeviceMessageStatus.Sending -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun deviceMessageStatusLabel(status: DeviceMessageStatus): String = when (status) {
    DeviceMessageStatus.Sending -> AppStrings.device_message_sending
    DeviceMessageStatus.Delivered -> AppStrings.device_message_delivered
    DeviceMessageStatus.Failed -> AppStrings.device_message_failed
    DeviceMessageStatus.Unconfirmed -> AppStrings.device_message_unconfirmed
    DeviceMessageStatus.Received -> AppStrings.device_message_received
}

private fun deviceMessageTransportLabel(transport: DeviceMessageTransport): String = when (transport) {
    DeviceMessageTransport.Session -> AppStrings.device_message_session_connection
    DeviceMessageTransport.WebRtc -> AppStrings.device_message_webrtc_connection
}

private fun deviceMessageFailureText(error: Throwable?): String = when (error) {
    is DeviceMessageValidationException -> AppStrings.device_message_body_too_large
    is DeviceMessagePersistenceException -> AppStrings.device_message_storage_failed
    is DeviceMessageTransferException -> when (error.error) {
        DeviceMessageTransferError.Offline,
        DeviceMessageTransferError.Unauthorized -> AppStrings.device_message_offline_send_disabled
        DeviceMessageTransferError.RateLimited -> AppStrings.device_message_rate_limited
        DeviceMessageTransferError.TransportFailure,
        DeviceMessageTransferError.TransferTimedOut -> AppStrings.device_message_connection_lost
        else -> AppStrings.device_message_send_failed
    }
    else -> AppStrings.device_message_send_failed
}
