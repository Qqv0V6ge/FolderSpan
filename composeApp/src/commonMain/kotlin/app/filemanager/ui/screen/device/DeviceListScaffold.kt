package app.filemanager.ui.screen.device

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.device.DeviceType
import app.filemanager.exception.EmptyDataException
import app.filemanager.ui.components.dialog.SearchDialog
import app.filemanager.ui.components.grid.GridList
import app.filemanager.ui.components.scaffold.AppScaffold

internal val defaultDeviceTypeOptions: List<Pair<DeviceType?, String>> = listOf(
    null to "全部",
    DeviceType.JVM to "PC",
    DeviceType.IOS to "IOS",
    DeviceType.Android to "安卓",
    DeviceType.JS to "浏览器",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceListScaffold(
    title: String = "设备",
    showSearchDialog: Boolean,
    searchQuery: String,
    searchDraft: String,
    onSearchDraftChange: (String) -> Unit,
    onSearchOpen: () -> Unit,
    onSearchConfirm: () -> Unit,
    onSearchDismiss: () -> Unit,
    selectedDeviceType: DeviceType?,
    onDeviceTypeChange: (DeviceType?) -> Unit,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    emptyException: Throwable? = EmptyDataException(),
    content: LazyGridScope.() -> Unit
) {
    if (showSearchDialog) {
        SearchDialog(
            title = "搜索设备",
            query = searchDraft,
            onQueryChange = onSearchDraftChange,
            onConfirm = onSearchConfirm,
            onDismissRequest = onSearchDismiss,
            confirmText = "搜索",
            dismissText = "取消",
            label = "输入设备名称",
            onClear = { onSearchDraftChange("") }
        )
    }

    AppScaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Default.ArrowBack, null)
                    }
                },
                actions = {
                    IconToggleButton(
                        checked = searchQuery.isNotBlank(),
                        onCheckedChange = {
                            onSearchOpen()
                        }
                    ) {
                        Icon(Icons.Default.Search, contentDescription = "搜索设备")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                defaultDeviceTypeOptions.forEachIndexed { index, (type, label) ->
                    SegmentedButton(
                        selected = selectedDeviceType == type,
                        onClick = { onDeviceTypeChange(type) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = defaultDeviceTypeOptions.size
                        ),
                    ) {
                        Text(label)
                    }
                }
            }

            GridList(
                exception = emptyException
            ) {
                content()
            }
        }
    }
}
