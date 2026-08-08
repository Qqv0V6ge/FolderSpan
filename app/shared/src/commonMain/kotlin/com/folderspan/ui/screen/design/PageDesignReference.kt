package com.folderspan.ui.screen.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass

internal data class ReferenceFileUiModel(
    val id: String,
    val name: String,
    val path: String,
    val typeLabel: String,
    val sizeLabel: String,
    val modifiedLabel: String,
    val isDirectory: Boolean,
)

internal data class PageDesignReferenceUiState(
    val files: List<ReferenceFileUiModel> = emptyList(),
    val selectedFileId: String? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
) {
    val selectedFile: ReferenceFileUiModel?
        get() = files.firstOrNull { it.id == selectedFileId }
}

internal data class PageDesignReferenceText(
    val pageTitle: String,
    val listTitle: String,
    val detailTitle: String,
    val selectFilePrompt: String,
    val emptyFilesMessage: String,
    val loadingDescription: String,
    val errorTitle: String,
    val retryLabel: String,
    val backDescription: String,
    val sizeLabel: String,
    val typeLabel: String,
    val modifiedLabel: String,
    val shareLabel: String,
    val deleteLabel: String,
)

internal enum class ReferencePagePaneMode {
    Single,
    TwoPane,
}

internal enum class ReferenceWindowHeightClass {
    Compact,
    Medium,
    Expanded,
}

/**
 * 由各平台宿主根据当前 Compose 窗口提供，而不是根据 Android、iOS、Desktop 或 Web 名称分支。
 * [separatingPaneGap] 用于避开双屏接缝或折叠屏铰链；普通窗口保持为 0.dp。
 */
internal data class ReferencePageWindowInfo(
    val widthSizeClass: WindowSizeClass,
    val heightSizeClass: ReferenceWindowHeightClass,
    val separatingPaneGap: Dp = 0.dp,
)

internal data class ReferencePageLayoutSpec(
    val paneMode: ReferencePagePaneMode,
    val horizontalPadding: Dp,
    val verticalPadding: Dp,
    val paneSpacing: Dp,
    val listPaneWidth: Dp,
    val detailContentMaxWidth: Dp?,
)

private object PageDesignTokens {
    val spacingXs = 4.dp
    val spacingSm = 8.dp
    val spacingMd = 16.dp
    val spacingLg = 24.dp
    val minimumTouchTarget = 48.dp
    val mediumListPaneWidth = 240.dp
    val expandedListPaneWidth = 320.dp
    val largeListPaneWidth = 360.dp
    val extraLargeListPaneWidth = 400.dp
    val maximumReadableDetailWidth = 840.dp
    val detailIconContainerSize = 72.dp
    val detailIconSize = 36.dp
}

internal fun calculateReferenceWindowHeightClass(maxHeight: Dp): ReferenceWindowHeightClass =
    when {
        maxHeight < 480.dp -> ReferenceWindowHeightClass.Compact
        maxHeight < 900.dp -> ReferenceWindowHeightClass.Medium
        else -> ReferenceWindowHeightClass.Expanded
    }

internal fun referencePageWindowInfo(
    maxWidth: Dp,
    maxHeight: Dp,
    separatingPaneGap: Dp = 0.dp,
): ReferencePageWindowInfo = ReferencePageWindowInfo(
    widthSizeClass = calculateWindowSizeClass(maxWidth, maxHeight),
    heightSizeClass = calculateReferenceWindowHeightClass(maxHeight),
    separatingPaneGap = separatingPaneGap,
)

internal fun referencePageLayout(windowInfo: ReferencePageWindowInfo): ReferencePageLayoutSpec {
    val verticalPadding = when (windowInfo.heightSizeClass) {
        ReferenceWindowHeightClass.Compact -> PageDesignTokens.spacingSm
        ReferenceWindowHeightClass.Medium,
        ReferenceWindowHeightClass.Expanded -> PageDesignTokens.spacingMd
    }

    return when (windowInfo.widthSizeClass) {
        WindowSizeClass.Compact -> ReferencePageLayoutSpec(
            paneMode = ReferencePagePaneMode.Single,
            horizontalPadding = PageDesignTokens.spacingMd,
            verticalPadding = verticalPadding,
            paneSpacing = 0.dp,
            listPaneWidth = 0.dp,
            detailContentMaxWidth = null,
        )

        WindowSizeClass.Medium -> ReferencePageLayoutSpec(
            paneMode = ReferencePagePaneMode.TwoPane,
            horizontalPadding = PageDesignTokens.spacingLg,
            verticalPadding = verticalPadding,
            paneSpacing = maxOf(PageDesignTokens.spacingLg, windowInfo.separatingPaneGap),
            listPaneWidth = PageDesignTokens.mediumListPaneWidth,
            detailContentMaxWidth = null,
        )

        WindowSizeClass.Expanded -> ReferencePageLayoutSpec(
            paneMode = ReferencePagePaneMode.TwoPane,
            horizontalPadding = PageDesignTokens.spacingLg,
            verticalPadding = verticalPadding,
            paneSpacing = maxOf(PageDesignTokens.spacingLg, windowInfo.separatingPaneGap),
            listPaneWidth = PageDesignTokens.expandedListPaneWidth,
            detailContentMaxWidth = null,
        )

        WindowSizeClass.Large -> ReferencePageLayoutSpec(
            paneMode = ReferencePagePaneMode.TwoPane,
            horizontalPadding = PageDesignTokens.spacingLg,
            verticalPadding = verticalPadding,
            paneSpacing = maxOf(PageDesignTokens.spacingLg, windowInfo.separatingPaneGap),
            listPaneWidth = PageDesignTokens.largeListPaneWidth,
            detailContentMaxWidth = PageDesignTokens.maximumReadableDetailWidth,
        )

        WindowSizeClass.ExtraLarge -> ReferencePageLayoutSpec(
            paneMode = ReferencePagePaneMode.TwoPane,
            horizontalPadding = PageDesignTokens.spacingLg,
            verticalPadding = verticalPadding,
            paneSpacing = maxOf(PageDesignTokens.spacingLg, windowInfo.separatingPaneGap),
            listPaneWidth = PageDesignTokens.extraLargeListPaneWidth,
            detailContentMaxWidth = PageDesignTokens.maximumReadableDetailWidth,
        )
    }
}

@Composable
internal fun PageDesignReferencePage(
    state: PageDesignReferenceUiState,
    text: PageDesignReferenceText,
    windowInfo: ReferencePageWindowInfo,
    onFileSelected: (String) -> Unit,
    onBackToList: () -> Unit,
    onRetry: () -> Unit,
    onShare: (ReferenceFileUiModel) -> Unit,
    onDelete: (ReferenceFileUiModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val layout = referencePageLayout(windowInfo)
    val selectedFile = state.selectedFile
    val showingCompactDetail =
        layout.paneMode == ReferencePagePaneMode.Single && selectedFile != null

    ReferencePageTemplate(
        modifier = modifier,
        topBar = {
            ReferenceTopBarWidget(
                title = if (showingCompactDetail) text.detailTitle else text.pageTitle,
                showBack = showingCompactDetail,
                onBack = onBackToList,
                backDescription = text.backDescription,
            )
        },
    ) { scaffoldPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(scaffoldPadding),
        ) {
            ReferencePageContent(
                state = state,
                text = text,
                layout = layout,
                onFileSelected = onFileSelected,
                onRetry = onRetry,
                onShare = onShare,
                onDelete = onDelete,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = layout.horizontalPadding,
                        vertical = layout.verticalPadding,
                    ),
            )
        }
    }
}

@Composable
private fun ReferencePageTemplate(
    topBar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit,
) {
    AppScaffold(
        modifier = modifier,
        topBar = topBar,
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReferenceTopBarWidget(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    backDescription: String,
    modifier: Modifier = Modifier,
) {
    TopAppBar(
        title = {
            Text(
                text = title,
                modifier = Modifier.semantics { heading() },
            )
        },
        modifier = modifier,
        navigationIcon = {
            if (showBack) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.sizeIn(
                        minWidth = PageDesignTokens.minimumTouchTarget,
                        minHeight = PageDesignTokens.minimumTouchTarget,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = backDescription,
                    )
                }
            }
        },
    )
}

@Composable
private fun ReferencePageContent(
    state: PageDesignReferenceUiState,
    text: PageDesignReferenceText,
    layout: ReferencePageLayoutSpec,
    onFileSelected: (String) -> Unit,
    onRetry: () -> Unit,
    onShare: (ReferenceFileUiModel) -> Unit,
    onDelete: (ReferenceFileUiModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (layout.paneMode == ReferencePagePaneMode.Single) {
        val selectedFile = state.selectedFile
        if (selectedFile == null) {
            FileListPaneWidget(
                state = state,
                text = text,
                onFileSelected = onFileSelected,
                onRetry = onRetry,
                modifier = modifier,
            )
        } else {
            FileDetailPaneWidget(
                file = selectedFile,
                text = text,
                onShare = onShare,
                onDelete = onDelete,
                contentMaxWidth = layout.detailContentMaxWidth,
                modifier = modifier,
            )
        }
        return
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(layout.paneSpacing),
    ) {
        FileListPaneWidget(
            state = state,
            text = text,
            onFileSelected = onFileSelected,
            onRetry = onRetry,
            modifier = Modifier
                .width(layout.listPaneWidth)
                .fillMaxHeight(),
        )
        FileDetailPaneWidget(
            file = state.selectedFile,
            text = text,
            onShare = onShare,
            onDelete = onDelete,
            contentMaxWidth = layout.detailContentMaxWidth,
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        )
    }
}

@Composable
private fun FileListPaneWidget(
    state: PageDesignReferenceUiState,
    text: PageDesignReferenceText,
    onFileSelected: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = text.listTitle,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(PageDesignTokens.spacingMd)
                    .semantics { heading() },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            when {
                state.isLoading -> ReferenceLoadingWidget(
                    description = text.loadingDescription,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )

                state.errorMessage != null -> ReferenceStatusWidget(
                    icon = Icons.Default.ErrorOutline,
                    title = text.errorTitle,
                    supportingText = state.errorMessage,
                    actionLabel = text.retryLabel,
                    onAction = onRetry,
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )

                state.files.isEmpty() -> ReferenceStatusWidget(
                    icon = Icons.Default.Folder,
                    title = text.emptyFilesMessage,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                )

                else -> LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = PageDesignTokens.spacingSm),
                    verticalArrangement = Arrangement.spacedBy(PageDesignTokens.spacingXs),
                ) {
                    items(state.files, key = ReferenceFileUiModel::id) { file ->
                        FileListItemWidget(
                            file = file,
                            selected = file.id == state.selectedFileId,
                            onClick = { onFileSelected(file.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileListItemWidget(
    file: ReferenceFileUiModel,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val containerColor = if (selected) colorScheme.secondaryContainer else Color.Transparent
    val contentColor = if (selected) colorScheme.onSecondaryContainer else colorScheme.onSurface
    val supportingColor = if (selected) colorScheme.onSecondaryContainer else colorScheme.onSurfaceVariant

    ListItem(
        headlineContent = { Text(file.name) },
        supportingContent = { Text(file.path) },
        leadingContent = {
            Icon(
                imageVector = if (file.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                contentDescription = null,
            )
        },
        trailingContent = {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
            )
        },
        modifier = modifier
            .fillMaxWidth()
            .sizeIn(minHeight = PageDesignTokens.minimumTouchTarget)
            .semantics { this.selected = selected }
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.Button,
            ),
        colors = ListItemDefaults.colors(
            containerColor = containerColor,
            headlineColor = contentColor,
            supportingColor = supportingColor,
            leadingIconColor = contentColor,
            trailingIconColor = supportingColor,
        ),
    )
}

@Composable
private fun FileDetailPaneWidget(
    file: ReferenceFileUiModel?,
    text: PageDesignReferenceText,
    onShare: (ReferenceFileUiModel) -> Unit,
    onDelete: (ReferenceFileUiModel) -> Unit,
    contentMaxWidth: Dp?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        if (file == null) {
            ReferenceEmptyDetailWidget(
                message = text.selectFilePrompt,
                modifier = Modifier.fillMaxSize(),
            )
            return@Surface
        }

        val readableContentModifier = contentMaxWidth?.let { maxWidth ->
            Modifier
                .widthIn(max = maxWidth)
                .fillMaxWidth()
        } ?: Modifier.fillMaxWidth()

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(PageDesignTokens.spacingLg),
            verticalArrangement = Arrangement.spacedBy(PageDesignTokens.spacingLg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item(key = "file-heading") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(PageDesignTokens.spacingSm),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = readableContentModifier,
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(PageDesignTokens.detailIconContainerSize),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (file.isDirectory) Icons.Default.Folder else Icons.Default.Description,
                                contentDescription = null,
                                modifier = Modifier.size(PageDesignTokens.detailIconSize),
                            )
                        }
                    }
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = file.path,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item(key = "file-metadata") {
                FileMetadataWidget(
                    file = file,
                    text = text,
                    modifier = readableContentModifier,
                )
            }

            item(key = "file-actions") {
                FileActionBarWidget(
                    shareLabel = text.shareLabel,
                    deleteLabel = text.deleteLabel,
                    onShare = { onShare(file) },
                    onDelete = { onDelete(file) },
                    modifier = readableContentModifier,
                )
            }
        }
    }
}

@Composable
private fun FileMetadataWidget(
    file: ReferenceFileUiModel,
    text: PageDesignReferenceText,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(PageDesignTokens.spacingSm),
    ) {
        ReferenceMetadataRowWidget(label = text.sizeLabel, value = file.sizeLabel)
        ReferenceMetadataRowWidget(label = text.typeLabel, value = file.typeLabel)
        ReferenceMetadataRowWidget(label = text.modifiedLabel, value = file.modifiedLabel)
    }
}

@Composable
private fun ReferenceMetadataRowWidget(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.padding(PageDesignTokens.spacingMd),
            horizontalArrangement = Arrangement.spacedBy(PageDesignTokens.spacingMd),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun FileActionBarWidget(
    shareLabel: String,
    deleteLabel: String,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(PageDesignTokens.spacingSm),
    ) {
        Button(
            onClick = onShare,
            modifier = Modifier
                .weight(1f)
                .sizeIn(minHeight = PageDesignTokens.minimumTouchTarget),
        ) {
            Icon(imageVector = Icons.Default.Share, contentDescription = null)
            Text(
                text = shareLabel,
                modifier = Modifier.padding(start = PageDesignTokens.spacingSm),
            )
        }
        OutlinedButton(
            onClick = onDelete,
            modifier = Modifier
                .weight(1f)
                .sizeIn(minHeight = PageDesignTokens.minimumTouchTarget),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
            ),
        ) {
            Icon(imageVector = Icons.Default.DeleteOutline, contentDescription = null)
            Text(
                text = deleteLabel,
                modifier = Modifier.padding(start = PageDesignTokens.spacingSm),
            )
        }
    }
}

@Composable
private fun ReferenceEmptyDetailWidget(
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(PageDesignTokens.spacingLg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(PageDesignTokens.detailIconSize),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = PageDesignTokens.spacingMd),
        )
    }
}

@Composable
private fun ReferenceLoadingWidget(
    description: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .padding(PageDesignTokens.spacingLg)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Text(
            text = description,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = PageDesignTokens.spacingMd),
        )
    }
}

@Composable
private fun ReferenceStatusWidget(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Surface(
        modifier = modifier,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(PageDesignTokens.spacingLg)
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(PageDesignTokens.detailIconSize),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .padding(top = PageDesignTokens.spacingMd)
                    .semantics { heading() },
            )
            supportingText?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = PageDesignTokens.spacingSm),
                )
            }
            if (actionLabel != null) {
                TextButton(
                    onClick = onAction,
                    modifier = Modifier
                        .padding(top = PageDesignTokens.spacingSm)
                        .sizeIn(minHeight = PageDesignTokens.minimumTouchTarget),
                    colors = ButtonDefaults.textButtonColors(contentColor = contentColor),
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

private val previewText = PageDesignReferenceText(
    pageTitle = "文件",
    listTitle = "文件",
    detailTitle = "文件详情",
    selectFilePrompt = "选择文件以查看详情",
    emptyFilesMessage = "暂无文件",
    loadingDescription = "正在加载文件",
    errorTitle = "无法加载文件",
    retryLabel = "重试",
    backDescription = "返回文件列表",
    sizeLabel = "大小",
    typeLabel = "类型",
    modifiedLabel = "修改时间",
    shareLabel = "分享",
    deleteLabel = "删除",
)

private val previewFiles = listOf(
    ReferenceFileUiModel(
        id = "documents",
        name = "Documents",
        path = "/Documents",
        typeLabel = "文件夹",
        sizeLabel = "—",
        modifiedLabel = "2026-08-09 10:30",
        isDirectory = true,
    ),
    ReferenceFileUiModel(
        id = "design-spec",
        name = "PAGE_DESIGN_GUIDELINES.md",
        path = "/Documents/PAGE_DESIGN_GUIDELINES.md",
        typeLabel = "Markdown",
        sizeLabel = "18 KB",
        modifiedLabel = "2026-08-09 11:20",
        isDirectory = false,
    ),
    ReferenceFileUiModel(
        id = "release-notes",
        name = "release-notes.txt",
        path = "/Documents/release-notes.txt",
        typeLabel = "文本文件",
        sizeLabel = "6 KB",
        modifiedLabel = "2026-08-08 18:45",
        isDirectory = false,
    ),
)

@Composable
private fun PageDesignReferencePreview(
    initiallySelected: Boolean,
    modifier: Modifier = Modifier,
) {
    var selectedFileId by remember {
        mutableStateOf(previewFiles.firstOrNull()?.id.takeIf { initiallySelected })
    }

    MaterialTheme {
        BoxWithConstraints(modifier = modifier.fillMaxSize()) {
            PageDesignReferencePage(
                state = PageDesignReferenceUiState(
                    files = previewFiles,
                    selectedFileId = selectedFileId,
                ),
                text = previewText,
                windowInfo = referencePageWindowInfo(maxWidth, maxHeight),
                onFileSelected = { selectedFileId = it },
                onBackToList = { selectedFileId = null },
                onRetry = {},
                onShare = {},
                onDelete = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Preview(name = "Window - Compact portrait", widthDp = 360, heightDp = 800)
@Composable
private fun PageDesignCompactPreview() {
    PageDesignReferencePreview(initiallySelected = false)
}

@Preview(name = "Window - Medium short landscape", widthDp = 640, heightDp = 360)
@Composable
private fun PageDesignShortLandscapePreview() {
    PageDesignReferencePreview(initiallySelected = true)
}

@Preview(name = "Window - Medium portrait", widthDp = 720, heightDp = 900)
@Composable
private fun PageDesignMediumPreview() {
    PageDesignReferencePreview(initiallySelected = true)
}

@Preview(name = "Window - Expanded landscape", widthDp = 1024, heightDp = 768)
@Composable
private fun PageDesignExpandedPreview() {
    PageDesignReferencePreview(initiallySelected = true)
}

@Preview(name = "Window - Large", widthDp = 1366, heightDp = 900)
@Composable
private fun PageDesignLargePreview() {
    PageDesignReferencePreview(initiallySelected = true)
}

@Preview(name = "Window - Extra-large", widthDp = 1600, heightDp = 900)
@Composable
private fun PageDesignExtraLargePreview() {
    PageDesignReferencePreview(initiallySelected = true)
}
