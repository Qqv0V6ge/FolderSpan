package app.filemanager.ui.components.file

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Note
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme.colorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.filemanager.data.main.DiskBase
import app.filemanager.data.main.DiskMenuPermission
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.data.file.getFileFilterType
import app.filemanager.data.file.toIcon
import app.filemanager.db.FileFavorite
import app.filemanager.extensions.formatFileSize
import app.filemanager.extensions.getFilterByExtension
import app.filemanager.extensions.timestampToSyncDate
import app.filemanager.ui.screen.file.share.FileShareScreen
import app.filemanager.ui.state.file.FileFavoriteState
import app.filemanager.ui.state.file.FileFilterState
import app.filemanager.ui.state.file.FileShareState
import app.filemanager.ui.state.file.FileState
import app.filemanager.ui.state.main.HomeState
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.jetbrains.compose.ui.tooling.preview.Preview


@Composable
fun FileCard(
    file: FileSimpleInfo,
    isSelected: Boolean,
    isSelectionMode: Boolean = false,
    isFavorite: Boolean = false,
    modifier: Modifier = Modifier,
    onToggleSelect: () -> Unit,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    trailingContent: @Composable (() -> Unit)? = null,
) {
    val containerColor = if (isSelected) colorScheme.secondaryContainer else Color.Transparent
    val headlineColor = if (isSelected) colorScheme.onSecondaryContainer else colorScheme.onSurface
    val supportingColor =
        if (isSelected) colorScheme.onSecondaryContainer.copy(alpha = 0.8f) else colorScheme.outline

    ListItem(
        colors = ListItemDefaults.colors(
            containerColor = containerColor,
            headlineColor = headlineColor,
            supportingColor = supportingColor
        ),
        overlineContent = if (file.description.isNotEmpty()) {
            { Text(file.description) }
        } else {
//            if (file.isDirectory && bookmark != null) {
//                { Text(bookmark.name) }
//            } else {
            null
//            }
        },
        headlineContent = { if (file.name.isNotEmpty()) Text(file.name) },
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                file.protocol.toIcon()

                if (isFavorite) {
                    Icon(
                        Icons.Default.FavoriteBorder,
                        null,
                        Modifier.size(12.dp),
                        tint = colorScheme.primary
                    )
                    Spacer(Modifier.width(12.dp))
                }

                if (file.isDirectory) {
                    Text("${file.size}项", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(file.size.formatFileSize(), style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    file.createdDate.timestampToSyncDate(),
                    style = MaterialTheme.typography.bodySmall,
                    color = supportingColor
                )
            }
        },
        leadingContent = {
            IconButton(onClick = onToggleSelect) {
                when {
                    isSelectionMode -> {
                        Icon(
                            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                            contentDescription = if (isSelected) "取消选择" else "选择文件"
                        )
                    }

                    else -> FileIcon(file)
                }
            }
        },
        trailingContent = trailingContent ?: {
            if (!isSelectionMode) {
                FileCardMenu(file, onRemove)
            }
        },
        modifier = modifier.clickable(onClick = onClick)
    )
}

@Composable
fun FileFavoriteCard(
    favorite: FileFavorite,
    onClick: () -> Unit,
    onFixed: () -> Unit,
    onRemove: () -> Unit,
    isSelectionMode: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: () -> Unit = {}
) {
    val isSelectedHighlight = isSelectionMode && isSelected
    val (containerColor, headlineColor, supportingColor) = when {
        isSelectedHighlight -> Triple(
            colorScheme.secondaryContainer,
            colorScheme.onSecondaryContainer,
            colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
        )

        favorite.isFixed -> Triple(
            colorScheme.secondaryContainer,
            colorScheme.onSecondaryContainer,
            colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
        )

        else -> Triple(
            Color.Transparent,
            colorScheme.onSurface,
            colorScheme.outline
        )
    }

    ListItem(
        headlineContent = { if (favorite.name.isNotEmpty()) Text(favorite.name) },
        supportingContent = {
            Row {
//                Text(favorite.user, style = MaterialTheme.typography.bodySmall)
//                Spacer(Modifier.width(8.dp))
//                Text(favorite.userGroup, style = MaterialTheme.typography.bodySmall)
//                Spacer(Modifier.width(8.dp))
                if (favorite.isDirectory) {
                    Text("${favorite.size}项", style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(favorite.size.formatFileSize(), style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.width(8.dp))
                Text(favorite.createdDate.timestampToSyncDate(), style = MaterialTheme.typography.bodySmall)
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = containerColor,
            headlineColor = headlineColor,
            supportingColor = supportingColor
        ),
        leadingContent = {
            IconButton(onClick = onToggleSelect) {
                if (isSelectionMode) {
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = if (isSelected) "取消选择" else "选择收藏"
                    )
                } else {
                    FileIcon(
                        FileSimpleInfo(
                            name = "",
                            description = "",
                            isDirectory = favorite.isDirectory,
                            isHidden = false,
                            path = "",
                            mineType = favorite.mineType,
                            size = 0,
                            createdDate = 0,
                            updatedDate = 0
                        )
                    )
                }
            }
        },
        trailingContent = { FileFavoriteCardMenu(favorite = favorite, onFixed = onFixed, onRemove = onRemove) },
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Preview
@Composable
private fun FileCardPreview() {
    FileCard(
        file = FileSimpleInfo(
            name = "report.pdf",
            description = "Monthly report",
            isDirectory = false,
            isHidden = false,
            path = "/Documents/report.pdf",
            mineType = "application/pdf",
            size = 1_024L * 1_024L,
            createdDate = 0,
            updatedDate = 0,
            protocol = FileProtocol.Local,
            protocolId = ""
        ),
        isSelected = true,
        isSelectionMode = true,
        onToggleSelect = {},
        onClick = {},
        onRemove = {}
    )
}

@Preview
@Composable
private fun FileFavoriteCardPreview() {
    FileFavoriteCard(
        favorite = FileFavorite(
            id = 1L,
            name = "Documents",
            isDirectory = true,
            isFixed = false,
            path = "/Documents",
            mineType = "",
            size = 0L,
            createdDate = 0L,
            updatedDate = 0L,
            protocol = FileProtocol.Local,
            protocolId = ""
        ),
        onClick = {},
        onFixed = {},
        onRemove = {},
        isSelectionMode = true,
        isSelected = false
    )
}

@Composable
fun FileIcon(file: FileSimpleInfo) {
    val fileFilterState = koinInject<FileFilterState>()
    val fileFilter = fileFilterState.filterFileTypes.getFilterByExtension(file.mineType)

    when {
        file.isDirectory -> Icon(
            imageVector = Icons.Default.Folder,
            contentDescription = file.name,
        )

        fileFilter == null -> Icon(
            Icons.AutoMirrored.Default.Note,
            contentDescription = file.name,
        )

        else -> getFileFilterType(fileFilter.type)
    }
}

private val shareMenuPermission = DiskMenuPermission(copy = true)
private val systemShareMenuPermission = DiskMenuPermission(copy = true, share = true)

private fun resolveFileMenuPermission(file: FileSimpleInfo, deskType: DiskBase): DiskMenuPermission {
    return when (file.protocol) {
        FileProtocol.SystemShare -> systemShareMenuPermission
        FileProtocol.Share -> shareMenuPermission
        else -> deskType.menuPermission ?: DiskMenuPermission()
    }
}

private fun resolveSelectionMenuPermission(
    selectedFiles: List<FileSimpleInfo>,
    deskType: DiskBase
): DiskMenuPermission {
    if (selectedFiles.isEmpty()) {
        return deskType.menuPermission ?: DiskMenuPermission()
    }
    val protocol = selectedFiles.first().protocol
    val allSameProtocol = selectedFiles.all { item -> item.protocol == protocol }
    if (!allSameProtocol) {
        return deskType.menuPermission ?: DiskMenuPermission()
    }
    return when (protocol) {
        FileProtocol.SystemShare -> systemShareMenuPermission
        FileProtocol.Share -> shareMenuPermission
        else -> deskType.menuPermission ?: DiskMenuPermission()
    }
}

@Composable
fun FileCardMenu(
    file: FileSimpleInfo,
    onRemove: () -> Unit
) {
    val navigator = LocalNavigator.currentOrThrow
    val scope = rememberCoroutineScope()

    val homeState = koinInject<HomeState>()
    val fileState = koinInject<FileState>()
    val isPasteCopyFile by homeState.isPasteCopyFile.collectAsState()
    val isPasteMoveFile by homeState.isPasteMoveFile.collectAsState()
    val fileFavoriteState = koinInject<FileFavoriteState>()
    val fileShareState = koinInject<FileShareState>()
    val deskType by fileState.deskType.collectAsState()

    val isFileChecked = homeState.checkedFileSimpleInfo.contains(file)

    // 从缓存中获取收藏状态,避免每次渲染都查询数据库
    val currentFavorites by fileFavoriteState.currentFavorites.collectAsState()
    val isFavorite = currentFavorites.contains(file.path)

    val basePermission = resolveFileMenuPermission(file, deskType)
    val applyPasteState = file.protocol != FileProtocol.Share && file.protocol != FileProtocol.SystemShare
    val menuPermission = DiskMenuPermission(
        paste = basePermission.paste && applyPasteState && (isPasteCopyFile || isPasteMoveFile) && !isFileChecked,
        copy = basePermission.copy &&
            (!applyPasteState || (!isPasteCopyFile && !isPasteMoveFile)) &&
            !isFileChecked,
        move = basePermission.move &&
            (!applyPasteState || (!isPasteCopyFile && !isPasteMoveFile)) &&
            !isFileChecked,
        delete = basePermission.delete,
        rename = basePermission.rename,
        setting = basePermission.setting,
        favoriteStatus = isFavorite,
        favorite = basePermission.favorite,
        share = basePermission.share,
        info = basePermission.info,
    )

    FileMenu(
        permission = menuPermission,
        onPaste = {
            if (isPasteCopyFile) {
                homeState.pasteCopyFile(file)
            }
            if (isPasteMoveFile) {
                homeState.pasteMoveFile(file.path)
            }
        },
        onCopy = {
            homeState.checkedFileSimpleInfo.add(file)
            homeState.copyFile()
        },
        onMove = {
            homeState.checkedFileSimpleInfo.add(file)
            homeState.moveFile()
        },
        onDelete = { onRemove() },
        onRename = {
            homeState.updateFileInfo(file)
            homeState.updateRenameFile(true)
        },
        onSetting = {
            println("需要设置的文件 ${homeState.checkedFileSimpleInfo.toList()}")
        },
        onFavorite = {
            scope.launch {
                fileFavoriteState.toggleFavorite(file)
            }
        },
        onShare = {
            fileShareState.updateIncomingFiles(listOf(file))
            navigator.push(FileShareScreen)
        },
        onInfo = {
            homeState.updateFileInfo(file)
            homeState.updateViewFile(true)
        },
    )
}

@Composable
fun FileBottomAppMenu(
    onRemove: (List<FileSimpleInfo>) -> Unit,
) {
    val navigator = LocalNavigator.currentOrThrow

    val homeState = koinInject<HomeState>()
    val fileState = koinInject<FileState>()
    val scope = rememberCoroutineScope()
    val isPasteCopyFile by homeState.isPasteCopyFile.collectAsState()
    val isPasteMoveFile by homeState.isPasteMoveFile.collectAsState()
    val fileFavoriteState = koinInject<FileFavoriteState>()
    val fileShareState = koinInject<FileShareState>()
    val currentFavorites by fileFavoriteState.currentFavorites.collectAsState()
    val selectedFiles = homeState.checkedFileSimpleInfo
    val isAllFavorite = selectedFiles.isNotEmpty() && selectedFiles.all { item ->  currentFavorites.contains(item.path) }
    val deskType by fileState.deskType.collectAsState()
    val basePermission = resolveSelectionMenuPermission(selectedFiles, deskType)
    val selectionProtocol = selectedFiles.firstOrNull()?.protocol
    val allSameProtocol = selectionProtocol != null && selectedFiles.all { item -> item.protocol == selectionProtocol }
    val applyPasteState = !allSameProtocol || (
        selectionProtocol != FileProtocol.Share && selectionProtocol != FileProtocol.SystemShare
        )
    val menuPermission = DiskMenuPermission(
        paste = false,
        copy = basePermission.copy && (!applyPasteState || (!isPasteCopyFile && !isPasteMoveFile)),
        move = basePermission.move && (!applyPasteState || (!isPasteCopyFile && !isPasteMoveFile)),
        delete = basePermission.delete,
        rename = basePermission.rename,
        setting = basePermission.setting,
        favoriteStatus = isAllFavorite,
        favorite = basePermission.favorite,
        share = basePermission.share,
        info = basePermission.info,
    )

    FileMenu(
        permission = menuPermission,
        onPaste = {},
        onCopy = { homeState.copyFile() },
        onMove = { homeState.moveFile() },
        onDelete = { onRemove(homeState.checkedFileSimpleInfo) },
        onSetting = {
            println("需要设置的文件 ${homeState.checkedFileSimpleInfo.toList()}")
        },
        onFavorite = {
            val selectedFilesSnapshot = selectedFiles.toList()
            if (selectedFilesSnapshot.isEmpty()) {
                return@FileMenu
            }

            scope.launch {
                val favorites = fileFavoriteState.currentFavorites.value
                val shouldRemove = selectedFilesSnapshot.all { item ->  favorites.contains(item.path) }

                if (shouldRemove) {
                    selectedFilesSnapshot.forEach { item ->  fileFavoriteState.removeFavorite(item.path) }
                } else {
                    selectedFilesSnapshot.forEach { file ->
                        if (!favorites.contains(file.path)) {
                            fileFavoriteState.addFavorite(file)
                        }
                    }
                }
            }
        },
        onShare = {
            fileShareState.updateIncomingFiles(homeState.checkedFileSimpleInfo.toList())
            navigator.push(FileShareScreen)
        },
    )
}

@Preview
@Composable
fun FileMenu(
    permission: DiskMenuPermission? = null,
    onPaste: suspend () -> Unit = {},
    onCopy: suspend () -> Unit = {},
    onMove: suspend () -> Unit = {},
    onDelete: suspend () -> Unit = {},
    onRename: suspend () -> Unit = {},
    onSetting: suspend () -> Unit = {},
    onFavorite: suspend () -> Unit = {},
    onShare: suspend () -> Unit = {},
    onInfo: suspend () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    val resolvedPermission = permission ?: DiskMenuPermission()

    Box(Modifier.wrapContentSize(Alignment.TopStart)) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                Icons.Filled.MoreVert,
                null,
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            if (resolvedPermission.paste) {
                DropdownMenuItem(
                    text = { Text("粘贴") },
                    onClick = {
                        expanded = false
                        scope.launch(Dispatchers.Default) { onPaste() }
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.ContentPaste, null)
                    })
                HorizontalDivider()
            }

            if (resolvedPermission.copy) {
                DropdownMenuItem(
                    text = { Text("复制") },
                    onClick = {
                        expanded = false
                        scope.launch(Dispatchers.Default) { onCopy() }
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.FileCopy, null)
                    })
            }

            if (resolvedPermission.move) {
                DropdownMenuItem(
                    text = { Text("移动") },
                    onClick = {
                        expanded = false
                        scope.launch(Dispatchers.Default) { onMove() }
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.ContentCut, null)
                    })
            }

            if (resolvedPermission.delete) {
                DropdownMenuItem(
                    text = { Text("删除") },
                    onClick = {
                        expanded = false
                        scope.launch(Dispatchers.Default) { onDelete() }
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.Delete, null)
                    })
            }

            if (resolvedPermission.rename || resolvedPermission.setting) {
                HorizontalDivider()
            }

            if (resolvedPermission.rename) {
                DropdownMenuItem(
                    text = { Text("重命名") },
                    onClick = {
                        expanded = false
                        scope.launch(Dispatchers.Default) { onRename() }
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.Edit, null)
                    })
            }

            if (resolvedPermission.setting) {
                DropdownMenuItem(
                    text = { Text("设置") },
                    onClick = {
                        expanded = false
                        scope.launch(Dispatchers.Default) { onSetting() }
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.Settings, null)
                    })
            }

            if (resolvedPermission.favorite || resolvedPermission.share) {
                HorizontalDivider()
            }

            if (resolvedPermission.favorite) {
                DropdownMenuItem(
                    text = { Text("收藏") },
                    onClick = {
                        expanded = false
                        scope.launch(Dispatchers.Default) { onFavorite() }
                    },
                    leadingIcon = {
                        Icon(
                            if (resolvedPermission.favoriteStatus)
                                Icons.Outlined.Favorite
                            else
                                Icons.Outlined.FavoriteBorder,
                            contentDescription = null
                        )
                    })
            }

            if (resolvedPermission.share) {
                DropdownMenuItem(
                    text = { Text("分享") },
                    onClick = {
                        expanded = false
                        scope.launch(Dispatchers.Default) { onShare() }
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.Share, null)
                    })
            }

            if (resolvedPermission.info) {
                HorizontalDivider()
            }

            if (resolvedPermission.info) {
                DropdownMenuItem(
                    text = { Text("属性") },
                    onClick = {
                        expanded = false
                        scope.launch(Dispatchers.Default) { onInfo() }
                    },
                    leadingIcon = {
                        Icon(Icons.Outlined.Info, null)
                    })
            }
        }
    }
}

@Composable
fun FileFavoriteCardMenu(
    favorite: FileFavorite,
    onFixed: () -> Unit,
    onRemove: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box(Modifier.wrapContentSize(Alignment.TopStart)) {
        Icon(
            Icons.Filled.MoreVert,
            null,
            modifier = Modifier
                .clip(RoundedCornerShape(25.dp))
                .clickable { expanded = true }
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            DropdownMenuItem(
                text = {
                    if (favorite.isFixed) {
                        Text("取消")
                    } else {
                        Text("固定")
                    }
                },
                onClick = {
                    onFixed()
                    expanded = false
                },
                leadingIcon = {
                    Icon(
                        Icons.Outlined.VerticalAlignTop,
                        contentDescription = null
                    )
                })
            DropdownMenuItem(
                text = { Text("删除") },
                onClick = {
                    onRemove()
                    expanded = false
                },
                leadingIcon = {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = null
                    )
                })
        }
    }
}

@Preview
@Composable
private fun FileFavoriteCardMenuPreview() {
    FileFavoriteCardMenu(
        favorite = FileFavorite(
            id = 1L,
            name = "Documents",
            isDirectory = true,
            isFixed = false,
            path = "/Documents",
            mineType = "",
            size = 0L,
            createdDate = 0L,
            updatedDate = 0L,
            protocol = FileProtocol.Local,
            protocolId = ""
        ),
        onFixed = {},
        onRemove = {}
    )
}
