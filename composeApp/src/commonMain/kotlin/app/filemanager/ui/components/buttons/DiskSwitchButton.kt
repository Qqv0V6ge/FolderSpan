package app.filemanager.ui.components.buttons

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.Local
import app.filemanager.data.main.device.Device
import app.filemanager.data.main.network.Network
import app.filemanager.data.main.network.NetworkProtocol
import app.filemanager.data.main.share.Share
import app.filemanager.data.main.share.ShareProtocol
import app.filemanager.extensions.getIcon
import app.filemanager.ui.state.main.DeviceState
import app.filemanager.ui.state.main.NetworkState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.ui.tooling.preview.Preview
import org.koin.compose.koinInject


@Composable
fun DiskSwitchButton(
    deskType: DiskBase,
    isSmallMode: Boolean = false,
    onSelectDesk: (FileProtocol, DiskBase) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var expandedDevice by remember { mutableStateOf(false) }
    var expandedShare by remember { mutableStateOf(false) }
    var expandedNetwork by remember { mutableStateOf(false) }

    val deviceState = koinInject<DeviceState>()
    val networkState = koinInject<NetworkState>()

    val devices = deviceState.devices
    val shares = deviceState.shares
    val connectedNetworks = networkState.connectedNetworks

    var lastDeskType by remember { mutableStateOf<DiskBase?>(null) }
    var currentDeskType by remember { mutableStateOf(deskType) }
    var suppressClick by remember { mutableStateOf(false) }
    var suppressResetJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(deskType) {
        if (currentDeskType != deskType) {
            lastDeskType = currentDeskType
            currentDeskType = deskType
        }
    }

    fun isSameDesk(previous: DiskBase, current: DiskBase): Boolean {
        return when {
            previous is Local && current is Local -> true
            previous is Device && current is Device -> previous.id == current.id
            previous is Share && current is Share ->
                previous.id == current.id && previous.protocol == current.protocol
            previous is Network && current is Network -> previous.protocolId == current.protocolId
            else -> false
        }
    }

    fun resolvePreviousDesk(): Pair<FileProtocol, DiskBase>? {
        val previous = lastDeskType ?: return null
        if (isSameDesk(previous, deskType)) return null
        return when (previous) {
            is Local -> FileProtocol.Local to previous
            is Device -> devices.firstOrNull { item -> item.id == previous.id }?.let { item ->
                FileProtocol.Device to item
            }

            is Share -> shares.firstOrNull {
                item -> item.id == previous.id && item.protocol == previous.protocol
            }?.let { item ->
                FileProtocol.Share to item
            }

            is Network -> connectedNetworks.firstOrNull { item -> item.protocolId == previous.protocolId }
                ?.let { item ->
                    FileProtocol.Network to item
                }

            else -> null
        }
    }

    fun suppressNextClick() {
        suppressResetJob?.cancel()
        suppressClick = true
    }

    fun handleLongPress() {
        suppressNextClick()
        val target = resolvePreviousDesk() ?: return
        onSelectDesk(target.first, target.second)
        expanded = false
        expandedDevice = false
        expandedShare = false
        expandedNetwork = false
    }

    fun toggleMenu() {
        if (suppressClick) {
            suppressClick = false
            return
        }
        expanded = !expanded
    }

    val longPressModifier = Modifier.pointerInput(lastDeskType, deskType) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var change = down
                while (change.pressed) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    change = event.changes.firstOrNull { item -> item.id == down.id } ?: continue
                    if (change.changedToUpIgnoreConsumed()) return@withTimeoutOrNull change
                }
                change
            }
            if (up == null) {
                handleLongPress()
                var change = down
                while (change.pressed) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    change = event.changes.firstOrNull { item -> item.id == down.id } ?: continue
                    if (change.changedToUpIgnoreConsumed()) break
                }
                suppressResetJob?.cancel()
                suppressResetJob = scope.launch {
                    delay(50)
                    suppressClick = false
                }
            }
        }
    }

    if (
        devices.isEmpty() &&
        shares.isEmpty() &&
        connectedNetworks.isEmpty()
    ) return

    if (isSmallMode) {
        // Small mode - 只显示图标
        FilledIconButton(
            modifier = longPressModifier,
            onClick = { toggleMenu() },
        ) {
            Icon(
                imageVector = when (deskType) {
                    is Local -> Icons.Default.Folder
                    is Device -> deskType.type.getIcon()
                    is Share -> Icons.Default.Share
                    is Network -> Icons.Default.Language
                    else -> Icons.Default.Folder
                },
                contentDescription = deskType.name,
            )
        }
    } else {
        // Normal mode - 显示完整的 FilterChip
        FilterChip(
            selected = true,
            modifier = longPressModifier,
            label = {
                if (deskType is Share) {
                    Text(
                        if (deskType.protocol == ShareProtocol.System) {
                            deskType.name
                        } else {
                            "来自${deskType.name}的分享"
                        }
                    )
                    return@FilterChip
                }
                Text(deskType.name)
            },
            border = null,
            shape = RoundedCornerShape(25.dp),
            trailingIcon = {
                Icon(
                    if (expanded)
                        Icons.Default.ArrowDropUp
                    else
                        Icons.Default.ArrowDropDown,
                    null
                )
            },
            onClick = { toggleMenu() },
        )
    }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = {
            expanded = false
        }
    ) {
        DropdownMenuItem(
            text = { Text("本地") },
            onClick = {
                onSelectDesk(FileProtocol.Local, Local())
                expanded = false
            },
        )

        if (devices.isNotEmpty()) {
            DeskDeviceMenuButton(
                expandedDevice,
                devices,
                onSelect = { item ->
                    onSelectDesk(FileProtocol.Device, item)
                    expanded = false
                },
                onDismissRequest = { item -> expandedDevice = item }
            )
        }
        if (shares.isNotEmpty()) {
            DeskShareMenuButton(
                expandedShare,
                shares,
                onSelect = { item ->
                    onSelectDesk(FileProtocol.Share, item)
                    expanded = false
                },
                onDismissRequest = { item -> expandedShare = item }
            )
        }
        if (connectedNetworks.isNotEmpty()) {
            DeskNetworkMenuButton(
                expandedNetwork,
                connectedNetworks,
                onSelect = { item ->
                    onSelectDesk(FileProtocol.Network, item)
                    expanded = false
                },
                onDismissRequest = { item -> expandedNetwork = item }
            )
        }
    }
}

@Composable
private fun <T : DiskBase> DiskSwitchMenuButton(
    title: String,
    expanded: Boolean,
    items: List<T>,
    onSelect: (T) -> Unit,
    onDismissRequest: (Boolean) -> Unit,
) {
    Box(Modifier.wrapContentSize(Alignment.TopStart)) {
        DropdownMenuItem(
            text = { Text(title) },
            onClick = { onDismissRequest(true) },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(items.size.toString())
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowRight,
                        contentDescription = null
                    )
                }
            }
        )


        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onDismissRequest(false) }
        ) {
            for (item in items) {
                DropdownMenuItem(
                    text = { Text(item.name) },
                    onClick = {
                        onSelect(item)
                        onDismissRequest(false)
                    }
                )
            }
        }
    }
}

@Composable
fun DeskDeviceMenuButton(
    expanded: Boolean,
    devices: List<Device>,
    onSelect: (Device) -> Unit,
    onDismissRequest: (Boolean) -> Unit,
) {
    DiskSwitchMenuButton(
        title = "设备",
        expanded = expanded,
        items = devices,
        onSelect = onSelect,
        onDismissRequest = onDismissRequest
    )
}

@Composable
fun DeskShareMenuButton(
    expanded: Boolean,
    shares: List<Share>,
    onSelect: (Share) -> Unit,
    onDismissRequest: (Boolean) -> Unit,
) {
    DiskSwitchMenuButton(
        title = "分享",
        expanded = expanded,
        items = shares,
        onSelect = onSelect,
        onDismissRequest = onDismissRequest
    )
}

@Composable
fun DeskNetworkMenuButton(
    expanded: Boolean,
    networks: List<Network>,
    onSelect: (Network) -> Unit,
    onDismissRequest: (Boolean) -> Unit,
) {
    DiskSwitchMenuButton(
        title = "网络",
        expanded = expanded,
        items = networks,
        onSelect = onSelect,
        onDismissRequest = onDismissRequest
    )
}

@Preview
@Composable
private fun DeskNetworkMenuButtonPreview() {
    DeskNetworkMenuButton(
        expanded = true,
        networks = listOf(
            Network(
                name = "NAS",
                pathSeparator = "/",
                protocol = NetworkProtocol.SMB.name,
                host = "192.168.0.10",
                username = "user",
                password = "pass"
            )
        ),
        onSelect = { _ -> },
        onDismissRequest = { _ -> }
    )
}
