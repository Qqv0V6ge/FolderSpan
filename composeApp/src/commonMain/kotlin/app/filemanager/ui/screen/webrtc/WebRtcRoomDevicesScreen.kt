package app.filemanager.ui.screen.webrtc

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.device.DeviceType
import app.filemanager.extensions.DeviceIcon
import app.filemanager.service.webrtc.SignalingDevice
import app.filemanager.service.webrtc.WebRtcConnectionStatus
import app.filemanager.service.webrtc.WebRtcPeerSessionDisplayStatus
import app.filemanager.service.webrtc.controller.core.WebRtcPeerSessionSummary
import app.filemanager.service.webrtc.toChineseLabel
import app.filemanager.ui.components.grid.GridListErrorState
import app.filemanager.ui.screen.device.DeviceListScaffold
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.DeviceState
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject

class WebRtcRoomDevicesScreen : Screen {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val deviceState = koinInject<DeviceState>()
        val fileState = koinInject<FileState>()

        val peerSessionStates by deviceState.webRtcPeerSessionStates.collectAsState()

        var showSearchDialog by remember { mutableStateOf(false) }
        var searchQuery by remember { mutableStateOf("") }
        var searchDraft by remember { mutableStateOf("") }
        var deviceType by remember { mutableStateOf<DeviceType?>(null) }

        val keyword = searchQuery.trim()
        val filteredPeerSessionStates = peerSessionStates.filter { peerState ->
            val matchesType = deviceType == null || peerState.peer.resolveDeviceType() == deviceType
            val matchesKeyword = keyword.isBlank() || peerState.peer.displayName().contains(keyword, ignoreCase = true)
            matchesType && matchesKeyword
        }

        DeviceListScaffold(
            showSearchDialog = showSearchDialog,
            searchQuery = searchQuery,
            searchDraft = searchDraft,
            onSearchDraftChange = { searchDraft = it },
            onSearchOpen = {
                searchDraft = searchQuery
                showSearchDialog = true
            },
            onSearchConfirm = {
                searchQuery = searchDraft.trim()
                showSearchDialog = false
            },
            onSearchDismiss = { showSearchDialog = false },
            selectedDeviceType = deviceType,
            onDeviceTypeChange = { deviceType = it },
            onBackClick = navigator::pop,
            emptyErrorState = if (filteredPeerSessionStates.isEmpty()) {
                GridListErrorState.EmptyData()
            } else {
                null
            }
        ) {
            items(filteredPeerSessionStates, key = { item -> item.peer.id }) { peerState ->
                val connectedDevice = deviceState.devices.firstOrNull { item -> item.id == peerState.peer.id }
                RoomPeerCard(
                    peerState = peerState,
                    onClick = {
                        if (connectedDevice != null) {
                            fileState.updateDesk(FileProtocol.Device, connectedDevice)
                            navigator.pop()
                        }
                    },
                    onConnect = { deviceState.connectWebRtcPeer(peerState.peer.id) },
                    onDisconnect = { deviceState.disconnectWebRtcPeer(peerState.peer.id) }
                )
            }
        }
    }
}

@Composable
private fun RoomPeerCard(
    peerState: WebRtcPeerSessionSummary,
    onClick: () -> Unit,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val canOpenDevice = peerState.status == WebRtcConnectionStatus.Connected
    val isBusyPeer = peerState.displayStatus in busyPeerStatuses
    val canClickItem = canOpenDevice || !isBusyPeer
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = canClickItem,
                onClick = {
                    if (canOpenDevice) {
                        onClick()
                    } else {
                        onConnect()
                    }
                }
            ),
        colors = ListItemDefaults.colors(
            containerColor = if (canOpenDevice) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
            headlineColor = if (canOpenDevice) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            supportingColor = if (canOpenDevice) {
                MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            overlineColor = if (canOpenDevice) {
                MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        ),
        overlineContent = { Text(peerState.displayStatus.toChineseLabel()) },
        headlineContent = {
            Text(
                text = peerState.peer.displayName(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = {
            val deviceType = peerState.peer.resolveDeviceType()
            if (deviceType != null) {
                deviceType.DeviceIcon()
            } else {
                Icon(Icons.Default.Devices, contentDescription = null)
            }
        },
        trailingContent = {
            when {
                canOpenDevice -> {
                    IconButton(onClick = onDisconnect) {
                        Icon(Icons.Default.Close, contentDescription = "断开设备")
                    }
                }

                isBusyPeer -> {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(12.dp),
                        strokeWidth = 3.dp
                    )
                }

                else -> {
                    IconButton(onClick = onConnect) {
                        Icon(Icons.Default.Link, contentDescription = "连接设备")
                    }
                }
            }
        }
    )
}

private val busyPeerStatuses = setOf(
    WebRtcPeerSessionDisplayStatus.WaitingForApproval,
    WebRtcPeerSessionDisplayStatus.IceNegotiating,
    WebRtcPeerSessionDisplayStatus.EstablishingDataChannel
)

private fun SignalingDevice.displayName(): String {
    return name?.takeIf { item -> item.isNotBlank() } ?: id
}

private fun SignalingDevice.resolveDeviceType(): DeviceType? {
    return type
        ?.takeIf { item -> item.isNotBlank() }
        ?.let { item -> runCatching { enumValueOf<DeviceType>(item) }.getOrNull() }
}
