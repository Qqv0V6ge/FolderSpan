package com.folderspan.ui.screen.device

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.folderspan.data.main.device.DeviceType
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.extensions.getIcon
import com.folderspan.extensions.timestampToYMDHM
import com.folderspan.extensions.timestampToLocalDateTime
import com.folderspan.extensions.timestampToAdaptiveDateTime
import com.folderspan.service.data.ConnectType
import com.folderspan.service.data.DeviceDiscoveryStatus
import com.folderspan.service.data.SocketDevice
import com.folderspan.service.message.*
import com.folderspan.ui.components.showLatestSnackbar
import com.folderspan.ui.components.layout.groupedListItemShape
import com.folderspan.ui.components.drawer.DeviceAddressDialog
import com.folderspan.ui.components.drawer.DeviceConnectNewDialog
import com.folderspan.ui.components.status.StatusWidget
import com.folderspan.ui.components.pagestate.*
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import com.folderspan.ui.screen.main.NotificationScreen
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import com.folderspan.utils.executeAsListAwait
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import strings.AppStrings

internal const val DEVICE_MESSAGE_PAGE_SIZE = 50L
private const val DEVICE_MESSAGE_COLLAPSED_CHARACTER_COUNT = 480

@Composable
internal fun rememberConversationNames(state: DeviceState, peers: Collection<String>): Map<String, String> =
    rememberConversationDevices(state, peers).mapValues { it.value.name }

internal data class ConversationDevice(val name: String, val type: DeviceType)

@Composable
private fun rememberConversationDevices(state: DeviceState, peers: Collection<String>): Map<String, ConversationDevice> {
    val live = state.socketDevices.filter { it.name.isNotBlank() }.associate { it.id to ConversationDevice(it.name, it.type) }
    val missing = peers.toSet() - live.keys
    if (missing.isEmpty()) return live
    val database = koinInject<FolderSpanDatabase>()
    // An inbound session can outlive its discovery record.
    val stored by produceState(emptyMap<String, ConversationDevice>(), database, missing) {
        value = try {
            withContext(Dispatchers.Default) {
                database.deviceQueries.queryByIds(missing).executeAsListAwait()
                    .filter { it.name.isNotBlank() }.associate { it.id to ConversationDevice(it.name, it.type) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyMap()
        }
    }
    return stored + live
}

internal fun buildDeviceMessagePeerIds(
    summaries: List<DeviceConversationSummary>,
    onlineIds: Set<String>,
): List<String> {
    val lastMessageByPeer = summaries.associate { summary ->
        summary.peerDeviceId to summary.lastMessageAtMillis
    }
    return (lastMessageByPeer.keys + onlineIds)
        .sortedWith(
            compareByDescending<String> { peerDeviceId -> lastMessageByPeer[peerDeviceId] ?: Long.MIN_VALUE }
                .thenBy { peerDeviceId -> peerDeviceId },
        )
}

internal fun ConversationFilter.selectPeers(
    peers: List<String>,
    live: Set<String>,
    devices: Map<String, ConversationDevice>,
    summaries: Map<String, DeviceConversationSummary>,
    matches: Map<String, Long>,
): List<String> {
    val filtered = peers.filter { id ->
        val device = devices[id]
        (online == null || online == (id in live)) &&
            (!unread || (summaries[id]?.unreadCount ?: 0L) > 0L) &&
            (platform == null || platform == device?.type) &&
            (query.isEmpty() || id in matches || id.contains(query, ignoreCase = true) ||
                device?.name?.contains(query, ignoreCase = true) == true)
    }
    val onlineFirst = compareByDescending<String> { it in live }
    val order = when (sort) {
        ConversationSort.Recent -> onlineFirst
        ConversationSort.Unread -> onlineFirst.thenByDescending { summaries[it]?.unreadCount ?: 0L }
        ConversationSort.Name -> onlineFirst.thenBy { (devices[it]?.name ?: it).lowercase() }
    }
    return filtered.sortedWith(order)
}

internal fun resolveDeviceMessageConversationEndpoint(
    selectedEndpoint: DeviceMessageEndpointIdentity?,
    initialEndpoint: DeviceMessageEndpointIdentity?,
    liveEndpoints: List<DeviceMessageEndpointIdentity>,
): DeviceMessageEndpointIdentity? =
    selectedEndpoint?.takeIf(liveEndpoints::contains)
        ?: initialEndpoint?.takeIf(liveEndpoints::contains)
        ?: liveEndpoints.firstOrNull()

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
    private var filter by mutableStateOf(ConversationFilter())
    override val requiresSoftwareConsent: Boolean get() = true

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val deviceState = koinInject<DeviceState>()
        val conversations by deviceState.deviceMessageConversations.collectAsState()
        val endpoints by deviceState.deviceMessageLiveEndpoints.collectAsState()
        val sessions = endpoints.groupBy(DeviceMessageEndpointIdentity::peerDeviceId)
        val onlineIds = sessions.keys + deviceState.socketDevices.filter { it.canShareTextOnce() }.map { it.id }
        val peerIds = buildDeviceMessagePeerIds(conversations, onlineIds)
        val devices = rememberConversationDevices(deviceState, peerIds)
        val summaries = conversations.associateBy(DeviceConversationSummary::peerDeviceId)
        val keyword = filter.query
        var counts by remember(keyword) { mutableStateOf<Map<String, Long>?>(null) }
        var error by remember(keyword) { mutableStateOf<Throwable?>(null) }
        var retry by remember(keyword) { mutableIntStateOf(0) }
        LaunchedEffect(keyword, retry) {
            if (keyword.isEmpty()) return@LaunchedEffect
            error = null
            if (retry == 0) delay(180)
            deviceState.deviceMessageRevision.collect {
                try {
                    counts = deviceState.conversationMatches(keyword)
                    error = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure
                }
            }
        }
        // Publish name and history matches together so a row's destination is stable.
        val loading = keyword.isNotEmpty() && counts == null && error == null
        val matches = counts.orEmpty()
        val visible = if (loading) emptyList() else filter.selectPeers(peerIds, onlineIds, devices, summaries, matches)
        val hasRequest = deviceState.connectionRequest.any { (id, request) ->
            request.first == DeviceConnectType.WAITING && id !in deviceState.connectionRequestsMissingNotification
        }
        var adding by remember { mutableStateOf(false) }
        var lookingUp by remember { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()

        if (adding) {
            DeviceAddressDialog(
                onDismiss = { adding = false },
                onAddress = { ip, port ->
                    adding = false
                    lookingUp = true
                    scope.launch {
                        val device = try {
                            withContext(Dispatchers.Default) { deviceState.connectDeviceByAddress(ip, port) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        } finally {
                            lookingUp = false
                        }
                        if (device == null) {
                            snackbar.showLatestSnackbar(AppStrings.transfer_address_failed)
                        } else if (deviceState.availableDeviceMessageEndpoints(device.id).isEmpty()) {
                            navigator.push(DeviceScreen())
                        }
                    }
                },
            )
        }

        LaunchedEffect(Unit) {
            deviceState.refreshDeviceMessageConversations()
        }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            AppStrings.transfer_assistant, Modifier.semantics { heading() },
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        if (peerIds.isNotEmpty()) {
                            ConversationFilterAction(filter) { filter = it }
                            if (hasRequest) {
                                IconButton(onClick = { navigator.push(NotificationScreen()) }) {
                                    Icon(Icons.Default.Notifications, AppStrings.transfer_setup_review)
                                }
                            }
                            IconButton(onClick = { adding = true }, enabled = !lookingUp) {
                                Icon(Icons.Default.Add, AppStrings.ui_add_device)
                            }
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
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (lookingUp) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
                }
                if (peerIds.isNotEmpty()) {
                    ConversationListSearch(filter, { filter = it }, visible.size.takeUnless { loading })
                }
                val failure = error?.let { AppStrings.transfer_search_history_failed }
                PageStateLayout(
                    state = resolvePageViewState(
                        isLoading = loading,
                        errorState = failure?.takeIf { visible.isEmpty() }?.let {
                            PageErrorState(PageErrorType.General, it)
                        },
                        isEmpty = visible.isEmpty(),
                    ),
                    modifier = Modifier.weight(1f),
                    onRetry = { retry++ },
                    refreshState = failure?.let { PageRefreshState.Error(it) } ?: PageRefreshState.Idle,
                    onRetryRefresh = { retry++ },
                    empty = {
                        if (peerIds.isEmpty()) {
                            ConversationSetup(
                                hasRequest = hasRequest,
                                hasDevices = deviceState.socketDevices.isNotEmpty(),
                                onRequest = { navigator.push(NotificationScreen()) },
                                onChoose = { navigator.push(DeviceScreen()) },
                                onAdd = { adding = true },
                                modifier = Modifier.fillMaxSize(),
                                lookingUp = lookingUp,
                            )
                        } else {
                            NoSearchResults(AppStrings.transfer_no_devices_found) { filter = ConversationFilter() }
                        }
                    },
                ) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val widthClass = calculateWindowSizeClass(maxWidth, maxHeight)
                        val columns = conversationListColumns(widthClass)
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(columns),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            gridItemsIndexed(visible, key = { _, id -> id }) { index, id ->
                                val displayName = devices[id]?.name ?: AppStrings.ui_unknown_device
                                DeviceMessageConversationItem(
                                    icon = devices[id]?.type?.getIcon() ?: Icons.Default.Devices,
                                    displayName = displayName,
                                    summary = summaries[id],
                                    online = id in onlineIds,
                                    matches = matches[id],
                                    wide = widthClass != WindowSizeClass.Compact,
                                    modifier = Modifier.clip(groupedListItemShape(
                                        index = index / columns,
                                        count = (visible.lastIndex - index % columns) / columns + 1,
                                    )),
                                    onClick = {
                                        navigator.push(
                                            DeviceMessageScreen(
                                                peerDeviceId = id,
                                                deviceName = displayName,
                                                initialEndpoint = sessions[id]?.singleOrNull(),
                                                initialSearch = if (id in matches) keyword else "",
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
    }
}

internal fun conversationListColumns(widthClass: WindowSizeClass): Int = when (widthClass) {
    WindowSizeClass.Compact, WindowSizeClass.Medium, WindowSizeClass.Expanded -> 1
    WindowSizeClass.Large, WindowSizeClass.ExtraLarge -> 2
}

@Composable
internal fun ConversationSetup(
    hasRequest: Boolean,
    hasDevices: Boolean,
    onRequest: () -> Unit,
    onChoose: () -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    lookingUp: Boolean = false,
) {
    val (hint, label, action) = when {
        hasRequest -> Triple(AppStrings.transfer_setup_pending, AppStrings.transfer_setup_review, onRequest)
        hasDevices -> Triple(AppStrings.transfer_setup_nearby, AppStrings.transfer_setup_choose, onChoose)
        else -> Triple(AppStrings.transfer_setup_hint, AppStrings.transfer_setup_ip, onAdd)
    }
    Column(
        modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        StatusWidget(
            title = if (hasRequest) AppStrings.notification_device_connect_title else AppStrings.transfer_setup_title,
            supportingText = hint,
            modifier = Modifier.widthIn(max = 440.dp),
            actionLabel = label,
            onAction = action.takeUnless { lookingUp },
        ) {
            Icon(
                if (hasRequest) Icons.Default.Notifications else Icons.Default.Devices,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        if (hasDevices || hasRequest) {
            TextButton(onClick = onAdd, enabled = !lookingUp) { Text(AppStrings.transfer_setup_ip) }
        }
    }
}

@Composable
private fun DeviceMessageConversationItem(
    displayName: String,
    icon: ImageVector,
    summary: DeviceConversationSummary?,
    online: Boolean,
    matches: Long?,
    wide: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val unread = summary?.unreadCount ?: 0L
    val colors = MaterialTheme.colorScheme
    val time = summary?.lastMessageAtMillis?.timestampToAdaptiveDateTime()?.substringBeforeLast(':')
    ListItem(
        modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = colors.surfaceContainerLowest),
        leadingContent = { ConversationDeviceIcon(icon, online) },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        displayName, style = if (unread > 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (!wide || matches != null) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            if (!wide) ConversationPresence(online)
                            if (matches != null) {
                                Text(
                                    AppStrings.transfer_match_count.format(arg0 = matches.toString()),
                                    style = MaterialTheme.typography.labelMedium, color = colors.primary,
                                )
                            }
                        }
                    }
                }
                if (wide) {
                    Box(Modifier.weight(.5f)) { ConversationPresence(online) }
                }
                if (wide || time != null) {
                    Box(if (wide) Modifier.weight(.4f) else Modifier, contentAlignment = Alignment.CenterEnd) {
                        if (time != null) Text(time, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        },
        trailingContent = {
            Box(Modifier.widthIn(min = 24.dp), contentAlignment = Alignment.Center) {
                if (unread > 0L) {
                    Badge(Modifier.clearAndSetSemantics {
                        contentDescription = AppStrings.device_message_unread_count.format(arg0 = unread.toString())
                    }) {
                        Text(if (unread > 99) "99+" else unread.toString())
                    }
                } else {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                }
            }
        },
    )
}

data class DeviceMessageScreen(
    val peerDeviceId: String,
    val deviceName: String,
    val initialEndpoint: DeviceMessageEndpointIdentity? = null,
    val initialSearch: String = "",
) : AppScreenRoute {
    override val requiresSoftwareConsent: Boolean get() = true

    override val routeKey: String = "DeviceMessageScreen:$peerDeviceId"

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val deviceState = koinInject<DeviceState>()
        val liveEndpoints by deviceState.deviceMessageLiveEndpoints.collectAsState()
        val device = rememberConversationDevices(deviceState, listOf(peerDeviceId))[peerDeviceId]
        val name = device?.name ?: deviceName
        val selectedEndpoint by deviceState.selectedDeviceMessageEndpoint.collectAsState()
        val revision by deviceState.deviceMessageRevision.collectAsState()
        val peerEndpoints = liveEndpoints
            .filter { identity -> identity.peerDeviceId == peerDeviceId }
            .sortedWith(compareBy<DeviceMessageEndpointIdentity> { it.transport.name }.thenBy { it.connectionId })
        val activeEndpoint = resolveDeviceMessageConversationEndpoint(
            selectedEndpoint = selectedEndpoint,
            initialEndpoint = initialEndpoint,
            liveEndpoints = peerEndpoints,
        )
        val endpointOnline = activeEndpoint != null
        val nearby = if (endpointOnline) null else deviceState.socketDevices.firstOrNull { it.id == peerDeviceId }
        val scope = rememberCoroutineScope()
        val snackbarHostState = remember { SnackbarHostState() }
        val listState = rememberLazyListState()
        val readingHistory by remember { derivedStateOf { listState.canScrollForward } }
        var messages by remember(peerDeviceId) { mutableStateOf<List<DeviceStoredMessage>>(emptyList()) }
        var loadingMessages by remember(peerDeviceId) { mutableStateOf(true) }
        var messageLoadError by remember(peerDeviceId) { mutableStateOf<Throwable?>(null) }
        var hasOlderMessages by remember(peerDeviceId) { mutableStateOf(false) }
        var forwarding by remember(peerDeviceId) { mutableStateOf<String?>(null) }
        var searching by remember(peerDeviceId) { mutableStateOf(initialSearch.isNotEmpty()) }
        var located by remember(peerDeviceId) { mutableStateOf<DeviceStoredMessage?>(null) }
        var forwardedFile by remember(peerDeviceId) { mutableStateOf<DeviceAttachment?>(null) }
        val capable by deviceState.conversationTransfers.available.collectAsState()
        val attachmentEndpoint = peerEndpoints.firstOrNull { it in capable }
        var retryingMessageIds by remember(peerDeviceId) { mutableStateOf<Set<String>>(emptySet()) }
        var recent by remember(peerDeviceId) { mutableStateOf(emptyList<DeviceStoredMessage>()) }
        var navigation by remember(peerDeviceId) { mutableIntStateOf(0) }
        var appliedNavigation by remember(peerDeviceId) { mutableIntStateOf(-1) }
        var appendState by remember(peerDeviceId) { mutableStateOf<PageAppendState>(PageAppendState.Idle) }
        val colors = MaterialTheme.colorScheme
        val feedback: (String) -> Unit = { scope.launch { snackbarHostState.showLatestSnackbar(it) } }

        fun goTo(message: DeviceStoredMessage?) {
            located = message
            navigation++
        }

        suspend fun reloadMessages() {
            loadingMessages = messages.isEmpty()
            messageLoadError = null
            try {
                val target = located
                val offset = target?.let {
                    (deviceState.deviceMessageOffset(it) - DEVICE_MESSAGE_PAGE_SIZE / 2).coerceAtLeast(0L)
                } ?: 0L
                val page = deviceState.loadDeviceMessagePage(peerDeviceId, DEVICE_MESSAGE_PAGE_SIZE, offset)
                if (offset == 0L) recent = page
                val jump = appliedNavigation != navigation
                val latestChanged = messages.lastOrNull()?.localId != page.firstOrNull()?.localId
                val reading = readingHistory
                // Keep the existing anchor while new arrivals and transfer receipts refresh the latest page.
                val overlap = if (!jump && (reading || !latestChanged)) {
                    messages.indexOfFirst { it.localId == page.lastOrNull()?.localId }
                } else 0
                messages = messages.take(overlap.coerceAtLeast(0)) + page.asReversed()
                if (overlap <= 0) hasOlderMessages = page.size.toLong() == DEVICE_MESSAGE_PAGE_SIZE
                val header = if (hasOlderMessages) 1 else 0
                if (jump && target != null) {
                    val index = messages.indexOfFirst { it.localId == target.localId }
                    if (index >= 0) listState.requestScrollToItem(index + header)
                } else if (target == null && messages.isNotEmpty() && (jump || !reading && latestChanged)) {
                    listState.requestScrollToItem(messages.lastIndex + header)
                }
                appliedNavigation = navigation
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                messageLoadError = error
            } finally {
                loadingMessages = false
            }
        }

        fun loadOlder() {
            val oldest = messages.firstOrNull() ?: return
            if (appendState == PageAppendState.Loading) return
            appendState = PageAppendState.Loading
            scope.launch {
                try {
                    val older = deviceState.loadOlderDeviceMessages(
                        peerDeviceId, oldest.sentAtMillis, oldest.localId, DEVICE_MESSAGE_PAGE_SIZE,
                    )
                    if (messages.firstOrNull()?.localId == oldest.localId) {
                        messages = older.asReversed() + messages
                        hasOlderMessages = older.size.toLong() == DEVICE_MESSAGE_PAGE_SIZE
                    }
                    appendState = PageAppendState.Idle
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    appendState = PageAppendState.Error()
                }
            }
        }

        LaunchedEffect(peerDeviceId, activeEndpoint?.connectionId) {
            deviceState.openDeviceMessageConversation(peerDeviceId, activeEndpoint)
        }
        DisposableEffect(peerDeviceId) {
            onDispose { deviceState.closeDeviceMessageConversation(peerDeviceId) }
        }
        LaunchedEffect(revision, peerDeviceId, navigation) {
            reloadMessages()
        }
        // Keyboard, window and transfer controls can resize the visible tail without adding a new message.
        LaunchedEffect(listState) {
            var previous = IntSize.Zero
            var previousTailHeight = 0
            var following = true
            snapshotFlow {
                val layout = listState.layoutInfo
                val tail = layout.visibleItemsInfo.lastOrNull()?.takeIf { it.index == layout.totalItemsCount - 1 }
                Triple(layout.viewportSize, tail?.size ?: 0, listState.canScrollForward)
            }.collect { (size, tailHeight, canScroll) ->
                val resized = previous != size || tailHeight > previousTailHeight
                val followResize = previous != IntSize.Zero && resized && following &&
                    located == null && messages.isNotEmpty()
                if (followResize && canScroll) {
                    listState.requestScrollToItem(messages.lastIndex + if (hasOlderMessages) 1 else 0)
                }
                previous = size
                previousTailHeight = tailHeight
                following = !canScroll || followResize
            }
        }
        val partialBatches = remember(messages) {
            messages.filter { it.attachment != null }
                .groupBy { it.direction to it.attachment!!.batchId }
                .filterValues { batch ->
                    batch.any { it.attachment?.status == DeviceAttachmentStatus.Saved } &&
                        batch.any { it.attachment?.status in setOf(DeviceAttachmentStatus.Failed,
                            DeviceAttachmentStatus.Rejected, DeviceAttachmentStatus.Cancelled) }
                }.keys
        }

        forwardedFile?.let { file ->
            ForwardAttachmentDialog(
                deviceState, file,
                onSent = { recipient ->
                    if (recipient == peerDeviceId) goTo(null)
                    else feedback(AppStrings.ui_sent_arg0_items.format(arg0 = "1"))
                },
                onDismiss = { forwardedFile = null },
            )
        }

        forwarding?.let { body ->
            DeviceSendSheet(
                initialText = body,
                title = AppStrings.transfer_text_forward,
                onDismiss = { forwarding = null },
                onSent = { message ->
                    forwarding = null
                    scope.launch { snackbarHostState.showLatestSnackbar(message) }
                },
            )
        }

        AppScaffold(
            modifier = Modifier.onPreviewKeyEvent {
                if (it.type == KeyEventType.KeyDown && it.key == Key.F && (it.isCtrlPressed || it.isMetaPressed)) {
                    searching = true
                    true
                } else false
            },
            topBar = {
                ConversationHeader(
                    name = name,
                    icon = device?.type?.getIcon() ?: Icons.Default.Devices,
                    online = endpointOnline || nearby != null,
                    onBack = navigator::pop,
                    onSearch = { searching = true },
                    onLatest = if (readingHistory && located == null) ({ goTo(null) }) else null,
                    onDelete = {
                        scope.launch {
                            try {
                                deviceState.deleteDeviceMessageConversation(peerDeviceId)
                                navigator.pop()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                feedback(AppStrings.ui_operation_failed)
                            }
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) },
        ) { padding ->
            ConversationLayout(
                searching = searching,
                recent = recent,
                selectedId = located?.localId,
                initialSearch = initialSearch,
                version = revision to capable,
                statusLabel = { message ->
                    val item = message.attachment
                    if (item == null) {
                        message.status.takeUnless { it == DeviceMessageStatus.Received }?.let(::deviceMessageStatusLabel)
                    } else {
                        val outgoing = message.direction == DeviceMessageDirection.Outgoing
                        val status = deviceState.conversationTransfers.displayStatus(peerDeviceId, item, outgoing, capable)
                        attachmentStatusLabel(status, outgoing)
                    }
                },
                search = { query, offset, filter ->
                    deviceState.searchDeviceMessages(peerDeviceId, query, offset, filter, DEVICE_MESSAGE_PAGE_SIZE + 1)
                },
                onDismiss = { searching = false },
                onSelect = ::goTo,
                modifier = Modifier.fillMaxSize().padding(padding),
            ) {
                BoxWithConstraints(Modifier.fillMaxSize().background(colors.surfaceContainerLow)) {
                    val inset = if (calculateWindowSizeClass(maxWidth, maxHeight) == WindowSizeClass.Compact) 12.dp else 24.dp
                    val bottomInset = if (maxHeight < 300.dp) 4.dp else 12.dp
                    val previewHeight = minOf(232.dp, maxHeight * .4f)
                    Column(Modifier.fillMaxSize()) {
                        PageStateLayout(
                            state = resolvePageViewState(
                                isLoading = loadingMessages,
                                errorState = messageLoadError?.takeIf { messages.isEmpty() }?.toPageErrorState(),
                                isEmpty = messages.isEmpty(),
                                emptyMessage = AppStrings.device_message_no_history,
                            ),
                            refreshState = if (messages.isNotEmpty() && messageLoadError != null) {
                                PageRefreshState.Error()
                            } else PageRefreshState.Idle,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            onRetry = if (messageLoadError == null) null else ({ scope.launch { reloadMessages() } }),
                            onRetryRefresh = { scope.launch { reloadMessages() } },
                            empty = {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(Icons.Default.Forum, null, Modifier.size(40.dp), tint = colors.primary)
                                    Text(AppStrings.device_message_no_history, color = colors.onSurfaceVariant)
                                }
                            },
                        ) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = inset, end = inset, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (hasOlderMessages) {
                                    item(key = "load-older") {
                                        if (appendState == PageAppendState.Idle) {
                                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                                TextButton(onClick = ::loadOlder) {
                                                    Icon(Icons.Default.History, contentDescription = null)
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(AppStrings.device_message_load_older)
                                                }
                                            }
                                        } else PageAppendFooter(appendState, onRetry = ::loadOlder)
                                    }
                                }
                                itemsIndexed(
                                    items = messages,
                                    key = { _, message -> message.localId },
                                    contentType = { _, message -> message.attachment != null },
                                ) { index, message ->
                                    val previous = messages.getOrNull(index - 1)
                                    val highlighted = message.localId == located?.localId
                                    val attachment = message.attachment
                                    Column(Modifier.fillMaxWidth()) {
                                        if (previous == null || highlighted ||
                                            message.sentAtMillis - previous.sentAtMillis >= 5 * 60_000L ||
                                            previous.sentAtMillis.timestampToLocalDateTime().date != message.sentAtMillis.timestampToLocalDateTime().date
                                        ) {
                                            Text(
                                                message.sentAtMillis.timestampToAdaptiveDateTime().substringBeforeLast(':'),
                                                Modifier.align(Alignment.CenterHorizontally).padding(bottom = 4.dp),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = colors.onSurfaceVariant,
                                            )
                                        }
                                        if (attachment != null) {
                                            if ((message.direction to attachment.batchId) in partialBatches &&
                                                (previous?.attachment?.batchId != attachment.batchId || previous.direction != message.direction)
                                            ) {
                                                Text(
                                                    AppStrings.ui_partially_successful,
                                                    Modifier.padding(bottom = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                                                    style = MaterialTheme.typography.labelLarge, color = colors.error,
                                                )
                                            }
                                            ConversationAttachmentCard(
                                                deviceState, message, attachment,
                                                onForward = { forwardedFile = attachment },
                                                onFeedback = feedback,
                                                highlighted = highlighted,
                                            )
                                        } else DeviceMessageBubble(
                                            message = message,
                                            highlighted = highlighted,
                                            onForward = { forwarding = message.body },
                                            onFeedback = feedback,
                                            canRetry = endpointOnline &&
                                                message.status in setOf(DeviceMessageStatus.Failed, DeviceMessageStatus.Unconfirmed) &&
                                                message.messageId !in retryingMessageIds,
                                            onRetry = {
                                                val endpoint = activeEndpoint ?: return@DeviceMessageBubble
                                                retryingMessageIds += message.messageId
                                                scope.launch {
                                                    try {
                                                        deviceState.retryDeviceMessage(endpoint, message.messageId)
                                                            .exceptionOrNull()?.let { feedback(deviceMessageFailureText(it)) }
                                                    } finally {
                                                        retryingMessageIds -= message.messageId
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (located != null) {
                            TextButton(onClick = { goTo(null) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                Icon(Icons.Default.ArrowDownward, null)
                                Spacer(Modifier.width(8.dp))
                                Text(AppStrings.transfer_latest)
                            }
                        }
                        key(peerDeviceId) {
                            if (nearby != null && nearby.connectType != ConnectType.Connect) {
                                ConversationConnectAction(
                                    deviceState, nearby, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
                                )
                            }
                            ConversationComposer(
                                state = deviceState,
                                endpoint = activeEndpoint,
                                attachmentEndpoint = attachmentEndpoint,
                                peerName = name,
                                previewHeight = previewHeight,
                                onSent = { goTo(null) },
                                onFeedback = feedback,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = inset).padding(bottom = bottomInset),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationConnectAction(state: DeviceState, device: SocketDevice, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var confirm by remember(device.transportType, device.connectType, device.discoveryStatus) { mutableStateOf(false) }
    if (confirm) {
        DeviceConnectNewDialog(
            socketDevice = device,
            onConnect = { auto ->
                confirm = false
                scope.launch { state.confirmNewDeviceConnection(device, auto) }
            },
            onCancel = { confirm = false },
        )
    }
    if (device.connectType == ConnectType.Loading) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(AppStrings.ui_connecting)
            TextButton(onClick = {
                state.disconnectSocketDevice(device)
                state.updateSocketDeviceConnectType(device, ConnectType.UnConnect)
            }) { Text(AppStrings.ui_cancel) }
        }
    } else {
        FilledTonalButton(
            modifier = modifier,
            onClick = {
                if (device.connectType == ConnectType.New && device.discoveryStatus != DeviceDiscoveryStatus.Unverified) {
                    confirm = true
                } else {
                    state.updateSocketDeviceConnectType(device, ConnectType.Loading)
                    state.connectInBackground(device)
                }
            },
        ) { Text(AppStrings.ui_connect) }
    }
}

@Composable
internal fun ConversationBubble(
    message: DeviceStoredMessage,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val outgoing = message.direction == DeviceMessageDirection.Outgoing
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.shapes.extraSmall
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        val who = if (outgoing) AppStrings.ui_me else AppStrings.device_message_peer
        Surface(
            modifier = Modifier.widthIn(max = minOf(maxWidth - 16.dp, 640.dp))
                .semantics { stateDescription = who + " " + message.sentAtMillis.timestampToYMDHM() },
            shape = if (outgoing) MaterialTheme.shapes.large.copy(bottomEnd = small.bottomEnd)
            else MaterialTheme.shapes.large.copy(bottomStart = small.bottomStart),
            color = if (outgoing) colors.conversationContainer() else colors.surfaceContainerLowest,
            contentColor = colors.onSurface,
            border = if (highlighted) BorderStroke(2.dp, colors.primary) else null,
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun DeviceMessageBubble(
    message: DeviceStoredMessage,
    highlighted: Boolean,
    onForward: () -> Unit,
    onFeedback: (String) -> Unit,
    canRetry: Boolean,
    onRetry: () -> Unit,
) {
    val status = message.status
    ConversationBubble(message, highlighted) {
        Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TransferTextActions(
                body = message.body,
                onForward = onForward,
                onFeedback = onFeedback,
                modifier = Modifier.weight(1f, fill = false),
                details = message.sentAtMillis.timestampToYMDHM() + "  " + deviceMessageStatusLabel(status),
            )
            if (status == DeviceMessageStatus.Sending || status == DeviceMessageStatus.Delivered) {
                Icon(
                    if (status == DeviceMessageStatus.Sending) Icons.Default.Schedule else Icons.Default.DoneAll,
                    contentDescription = deviceMessageStatusLabel(status),
                    tint = deviceMessageStatusColor(status),
                    modifier = Modifier.padding(end = 8.dp).size(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
        if (status == DeviceMessageStatus.Failed || status == DeviceMessageStatus.Unconfirmed) {
            FlowRow(
                Modifier.padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    deviceMessageStatusLabel(status),
                    Modifier.semantics {
                        liveRegion = if (status == DeviceMessageStatus.Failed) LiveRegionMode.Assertive else LiveRegionMode.Polite
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = deviceMessageStatusColor(status),
                )
                if (canRetry) TextButton(onClick = onRetry) { Text(AppStrings.device_message_retry) }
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

internal fun deviceMessageStatusLabel(status: DeviceMessageStatus): String = when (status) {
    DeviceMessageStatus.Sending -> AppStrings.device_message_sending
    DeviceMessageStatus.Delivered -> AppStrings.device_message_delivered
    DeviceMessageStatus.Failed -> AppStrings.device_message_failed
    DeviceMessageStatus.Unconfirmed -> AppStrings.device_message_unconfirmed
    DeviceMessageStatus.Received -> AppStrings.device_message_received
}

internal fun deviceMessageFailureText(error: Throwable?): String = when (error) {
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
