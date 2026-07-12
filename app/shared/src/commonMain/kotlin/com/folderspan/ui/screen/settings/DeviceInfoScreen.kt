package com.folderspan.ui.screen.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.folderspan.ui.components.grid.GridList
import com.folderspan.ui.components.dialog.TextFieldDialog
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.state.settings.SettingsState
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.navigation.LocalAppNavigator
import com.folderspan.ui.navigation.currentOrThrow
import org.koin.compose.koinInject

/**
 * 设置 -> 设备信息（二级页面）
 */
class DeviceInfoScreen : AppScreenRoute {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalAppNavigator.currentOrThrow
        val settingsState = koinInject<SettingsState>()

        val deviceName by settingsState.deviceName.collectAsState()
        val deviceId by settingsState.deviceId.collectAsState()
        val deviceType by settingsState.deviceType.collectAsState()

        val showEditNameDialog = remember { mutableStateOf(false) }

        AppScaffold(
            topBar = {
                TopAppBar(
                    title = { Text("设备信息") },
                    navigationIcon = {
                        IconButton({ navigator.pop() }) {
                            Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                        }
                    }
                )
            }
        ) { padding ->
            GridList(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                item {
                    ListItem(
                        headlineContent = { Text("设备名称") },
                        supportingContent = { Text(deviceName) },
                        trailingContent = {
                            IconButton(onClick = { showEditNameDialog.value = true }) {
                                Icon(Icons.Filled.Edit, contentDescription = "编辑设备名称")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item {
                    ListItem(
                        headlineContent = { Text("设备ID") },
                        supportingContent = { Text(deviceId) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                item {
                    ListItem(
                        headlineContent = { Text("设备类型") },
                        supportingContent = { Text(deviceType) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        if (showEditNameDialog.value) {
            TextFieldDialog(
                title = "修改设备名称",
                label = "设备名称",
                initText = deviceName,
                verifyFun = { text ->
                    if (text.isBlank()) Pair(true, "名称不能为空") else Pair(false, "")
                }
            ) { text ->
                showEditNameDialog.value = false
                if (text.isNotBlank()) settingsState.setDeviceName(text)
            }
        }
    }
}
