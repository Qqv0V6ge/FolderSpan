package app.filemanager.ui.components.buttons

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.filemanager.data.file.FileFilterType
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.getFileFilterType
import app.filemanager.db.FileFilter

@Immutable
data class FileFilterChipUiState(
    val type: FileFilterType,
    val name: String,
    val count: Int,
    val selected: Boolean,
)

@Immutable
data class FileFilterButtonGroupUiState(
    val folderCount: Int,
    val folderSelected: Boolean,
    val chips: List<FileFilterChipUiState>,
)

fun buildFileFilterButtonGroupUiState(
    fileAndFolder: List<FileSimpleInfo>,
    filterFileTypes: List<FileFilter>,
    filterFileExtensions: List<FileFilterType>,
    isHide: Boolean,
): FileFilterButtonGroupUiState {
    val visibleFiles = fileAndFolder
        .asSequence()
        .filterNot { item -> item.isDirectory }
        .filter { item -> isHide || !item.isHidden }
        .toList()
    val extensionCounts = visibleFiles
        .groupingBy { item -> item.mineType }
        .eachCount()
    val folderCount = fileAndFolder
        .count { item -> item.isDirectory && (isHide || !item.isHidden) }
    val selectedTypes = filterFileExtensions.toSet()
    val chips = filterFileTypes
        .mapNotNull { filterFileType ->
            val count = filterFileType.extensions.sumOf { extension ->
                extensionCounts[extension] ?: 0
            }
            if (count < 1) {
                null
            } else {
                FileFilterChipUiState(
                    type = filterFileType.type,
                    name = filterFileType.name,
                    count = count,
                    selected = filterFileType.type in selectedTypes,
                )
            }
        }
    return FileFilterButtonGroupUiState(
        folderCount = folderCount,
        folderSelected = FileFilterType.Folder in selectedTypes,
        chips = chips,
    )
}

/**
 * 文件过滤器按钮组组件
 *
 * 用于显示一组文件过滤器按钮，包括文件夹和不同类型的文件过滤器，每个过滤器显示对应类型的文件数量
 *
 * @param fileAndFolder 要显示的文件和文件夹列表（需要一个完成的列表）
 * @param filterFileTypes 可用于过滤的文件类型列表
 * @param filterFileExtensions 当前已选择的文件过滤类型列表
 * @param isHide 是否显示隐藏文件，默认为false
 * @param onCheckedFileFilterTypeChange 文件过滤类型选择状态变化时的回调
 * @param modifier 应用于组件的修饰符
 */
@Composable
fun FileFilterButtonGroup(
    uiState: FileFilterButtonGroupUiState,
    onCheckedFileFilterTypeChange: (Boolean, FileFilterType) -> Unit,
    modifier: Modifier = Modifier
) {
    // 使用LazyRow水平显示过滤器按钮
    LazyRow(modifier) {
        item { Spacer(Modifier.width(8.dp)) }

        item {
            // 添加文件夹过滤器按钮，如果没有文件夹则不显示
            if (uiState.folderCount < 1) return@item

            FilterChip(
                selected = uiState.folderSelected,
                label = { Text("文件夹(${uiState.folderCount})") },
                leadingIcon = { getFileFilterType(FileFilterType.Folder) },
                shape = RoundedCornerShape(25.dp),
                onClick = { onCheckedFileFilterTypeChange(uiState.folderSelected, FileFilterType.Folder) },
            )
            Spacer(Modifier.width(8.dp))
        }

        // 为每种文件类型添加过滤器按钮
        itemsIndexed(
            items = uiState.chips,
            key = { _, chip -> chip.type }
        ) { _, chip ->
            FilterChip(
                selected = chip.selected,
                label = { Text("${chip.name}(${chip.count})") },
                leadingIcon = { getFileFilterType(chip.type) },
                shape = RoundedCornerShape(25.dp),
                onClick = { onCheckedFileFilterTypeChange(chip.selected, chip.type) },
            )
            Spacer(Modifier.width(8.dp))
        }
    }
}

@Preview
@Composable
private fun FileFilterButtonGroupPreview() {
    FileFilterButtonGroup(
        uiState = buildFileFilterButtonGroupUiState(
            fileAndFolder = listOf(
                FileSimpleInfo(
                    name = "Pictures",
                    isDirectory = true,
                    isHidden = false,
                    path = "/Pictures",
                    mineType = "",
                    size = 0,
                    createdDate = 0,
                    updatedDate = 0
                ),
                FileSimpleInfo(
                    name = "photo.png",
                    isDirectory = false,
                    isHidden = false,
                    path = "/Pictures/photo.png",
                    mineType = ".png",
                    size = 2_048,
                    createdDate = 0,
                    updatedDate = 0
                )
            ),
            filterFileTypes = listOf(
                FileFilter(
                    id = 1L,
                    name = "图片",
                    type = FileFilterType.Image,
                    extensions = listOf(".png", ".jpg"),
                    icon = null,
                    sort = 1L
                )
            ),
            filterFileExtensions = listOf(FileFilterType.Image),
            isHide = false,
        ),
        onCheckedFileFilterTypeChange = { _, _ -> }
    )
}
