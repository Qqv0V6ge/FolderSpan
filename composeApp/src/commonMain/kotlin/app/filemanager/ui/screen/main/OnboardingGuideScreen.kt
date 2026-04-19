
package app.filemanager.ui.screen.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.filemanager.PlatformType
import app.filemanager.data.file.FileProtocol
import app.filemanager.data.file.FileSimpleInfo
import app.filemanager.extensions.DeviceIcon
import app.filemanager.ui.components.file.FileCard
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.WindowSizeClass
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject
import kotlin.time.Clock

data class OnboardingGuideScreen(
    val openAsEntry: Boolean = false,
) : Screen {
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val mainState = koinInject<MainState>()

        val closeGuide: () -> Unit = {
            if (openAsEntry) {
                mainState.updateExpandDrawer(true)
                navigator.replace(HomeScreen)
            } else {
                navigator.pop()
            }
        }

        val demoPages = remember { onboardingDemoPages() }
        val currentPageId by mainState.onboardingGuidePageId.collectAsState()
        val expandDrawer by mainState.isExpandDrawer.collectAsState()
        val screenType = mainState.windowSize

        val currentPage = remember(currentPageId) {
            demoPages.firstOrNull { item -> item.id == currentPageId } ?: demoPages.first()
        }

        val content: @Composable () -> Unit = {
            AppScaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Text("引导")
                        },
                        navigationIcon = {
                            IconButton(onClick = { mainState.updateExpandDrawer(!expandDrawer) }) {
                                Icon(
                                    imageVector = if (expandDrawer) Icons.Default.Close else Icons.Default.Menu,
                                    contentDescription = null
                                )
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors()
                    )
                },
                floatingActionButton = {
                    ExtendedFloatingActionButton(
                        onClick = closeGuide,
                        icon = { Icon(Icons.Default.Check, contentDescription = null) },
                        text = { Text("我知道了") }
                    )
                }
            ) { paddingValues ->
                OnboardingContentPanel(
                    currentPage = currentPage,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }
        }

        if (screenType == WindowSizeClass.Compact) {
            ModalNavigationDrawer(
                drawerState = DrawerState(
                    if (expandDrawer) DrawerValue.Open else DrawerValue.Closed,
                    confirmStateChange = { item ->
                        mainState.updateExpandDrawer(item == DrawerValue.Open)
                        true
                    },
                ),
                drawerContent = { OnboardingGuideDrawer() },
            ) {
                content()
            }
        } else {
            Row(Modifier.background(MaterialTheme.colorScheme.background)) {
                if (expandDrawer) {
                    OnboardingGuideDrawer()
                }
                content()
            }
        }

        LaunchedEffect(Unit) {
            mainState.updateOnboardingGuideDrawer(true)
            mainState.updateExpandDrawer(true)
        }

        DisposableEffect(Unit) {
            onDispose {
                mainState.updateOnboardingGuideDrawer(false)
                mainState.updateOnboardingGuidePageId("local-page")
            }
        }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun OnboardingGuideDrawer() {
    val mainState = koinInject<MainState>()
    val sources = remember { onboardingDemoSources() }
    val isCompact = mainState.windowSize == WindowSizeClass.Compact
    val localPageId = "local-page"
    val devicePageId = "device-page"
    val sharePageId = "share-page"
    val networkPageId = "network-page"
    val localSource = remember(sources) { sources.first { item -> item.type == OnboardingPageType.Local } }
    val deviceSource = remember(sources) { sources.first { item -> item.type == OnboardingPageType.Device } }
    val shareSource = remember(sources) { sources.first { item -> item.type == OnboardingPageType.Share } }
    val networkSource = remember(sources) { sources.first { item -> item.type == OnboardingPageType.Network } }

    val onSelectPage: (String) -> Unit = { pageId ->
        mainState.updateOnboardingGuidePageId(pageId)
        if (isCompact) {
            mainState.updateExpandDrawer(false)
        }
    }

    ModalDrawerSheet {
        TopAppBar(
            title = { Text("FileManager") },
            navigationIcon = {
                IconButton(onClick = {}) {
                    PlatformType.DeviceIcon()
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent
            )
        )
        HorizontalDivider()
        LazyColumn {
            item {
                NavigationDrawerItem(
                    icon = { Icon(localSource.icon, contentDescription = null) },
                    label = { Text(localSource.title) },
                    selected = false,
                    onClick = { onSelectPage(localPageId) },
                    badge = { Spacer(Modifier) },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
            }
            item { HorizontalDivider() }
            item {
                NavigationDrawerItem(
                    icon = { Icon(deviceSource.icon, contentDescription = null) },
                    label = { Text(deviceSource.title) },
                    selected = false,
                    onClick = { onSelectPage(devicePageId) },
                    badge = { Spacer(Modifier) },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
            }
            item { HorizontalDivider() }
            item {
                NavigationDrawerItem(
                    icon = { Icon(shareSource.icon, contentDescription = null) },
                    label = { Text(shareSource.title) },
                    selected = false,
                    onClick = { onSelectPage(sharePageId) },
                    badge = { Spacer(Modifier) },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
            }
            item { HorizontalDivider() }
            item {
                NavigationDrawerItem(
                    icon = { Icon(networkSource.icon, contentDescription = null) },
                    label = { Text(networkSource.title) },
                    selected = false,
                    onClick = { onSelectPage(networkPageId) },
                    badge = { Spacer(Modifier) },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                )
            }
        }
    }
}

@Composable
private fun OnboardingContentPanel(
    currentPage: OnboardingDemoPage,
    modifier: Modifier = Modifier
) {
    val selectedPaths = remember(currentPage.id) { mutableStateListOf<String>() }
    val isSelectionMode = selectedPaths.isNotEmpty()

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = currentPage.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = currentPage.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = "点击左侧页面切换内容，当前为${currentPage.type.label}类型文件。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = currentPage.purpose,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = currentPage.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
        ) {
            items(currentPage.files, key = { item -> item.path }) { file ->
                val isSelected = selectedPaths.contains(file.path)
                FileCard(
                    file = file,
                    isSelected = isSelected,
                    isSelectionMode = isSelectionMode,
                    isFavorite = false,
                    onToggleSelect = {
                        if (isSelected) {
                            selectedPaths.remove(file.path)
                        } else {
                            selectedPaths.add(file.path)
                        }
                    },
                    onClick = {
                        if (isSelected) {
                            selectedPaths.remove(file.path)
                        } else {
                            selectedPaths.add(file.path)
                        }
                    },
                    onRemove = {},
                    trailingContent = { Spacer(Modifier) }
                )
            }
        }
    }
}

private enum class OnboardingPageType(
    val label: String,
) {
    Local("本地"),
    Device("设备"),
    Share("分享"),
    Network("网络")
}

@Immutable
private data class OnboardingDemoPage(
    val id: String,
    val type: OnboardingPageType,
    val title: String,
    val icon: ImageVector,
    val purpose: String,
    val detail: String,
    val files: List<FileSimpleInfo> = emptyList(),
)

@Immutable
private data class OnboardingDemoSource(
    val id: String,
    val type: OnboardingPageType,
    val title: String,
    val icon: ImageVector,
    val files: List<FileSimpleInfo>,
)

private fun onboardingDemoPages(): List<OnboardingDemoPage> {
    val sources = onboardingDemoSources()

    fun mapFiles(type: OnboardingPageType): List<FileSimpleInfo> {
        return sources.filter { item -> item.type == type }.flatMap { source ->
            source.files.map { file ->
                val nextDescription = "${source.title} · ${file.description}"
                file.withCopy(description = nextDescription)
            }
        }
    }

    return listOf(
        OnboardingDemoPage(
            id = "local-page",
            type = OnboardingPageType.Local,
            title = "本地",
            icon = Icons.Default.Folder,
            purpose = "做什么：看和整理你当前设备里的本地文件、文件夹。",
            detail = "怎么打开：默认就是本地。",
            files = mapFiles(OnboardingPageType.Local)
        ),
        OnboardingDemoPage(
            id = "device-page",
            type = OnboardingPageType.Device,
            title = "设备",
            icon = Icons.Default.Devices,
            purpose = "做什么：查看和管理你连接到的其他设备文件。",
            detail = "怎么打开：侧边抽屉“设备”里点目标设备（未连接会先连接）。",
            files = mapFiles(OnboardingPageType.Device)
        ),
        OnboardingDemoPage(
            id = "share-page",
            type = OnboardingPageType.Share,
            title = "分享",
            icon = Icons.Default.Share,
            purpose = "做什么：接收和查看分享会话里的文件。",
            detail = "怎么打开：有分享会话时，侧边抽屉会出现“分享”列表，点一下就打开。",
            files = mapFiles(OnboardingPageType.Share)
        ),
        OnboardingDemoPage(
            id = "network-page",
            type = OnboardingPageType.Network,
            title = "网络",
            icon = Icons.Default.Language,
            purpose = "做什么：访问已连接的网络位置里的文件。",
            detail = "怎么打开：在侧边抽屉“网络”里点目标网络即可打开（未连接会先连接）。",
            files = mapFiles(OnboardingPageType.Network)
        )
    )
}

private fun onboardingDemoSources(): List<OnboardingDemoSource> {
    return listOf(
        OnboardingDemoSource(
            id = "local-internal",
            type = OnboardingPageType.Local,
            title = "内部存储",
            icon = Icons.Default.Folder,
            files = listOf(
                demoFile(
                    name = "Download",
                    description = "本地 · 下载目录",
                    isDirectory = true,
                    path = "/storage/emulated/0/Download",
                    size = 132L,
                    protocol = FileProtocol.Local,
                    protocolId = "demo-local-internal"
                ),
                demoFile(
                    name = "Pictures",
                    description = "本地 · 图片目录",
                    isDirectory = true,
                    path = "/storage/emulated/0/Pictures",
                    size = 204L,
                    protocol = FileProtocol.Local,
                    protocolId = "demo-local-internal"
                ),
                demoFile(
                    name = "notes.txt",
                    description = "本地 · 文本文档",
                    isDirectory = false,
                    path = "/storage/emulated/0/notes.txt",
                    size = 24 * 1024L,
                    protocol = FileProtocol.Local,
                    protocolId = "demo-local-internal"
                )
            )
        ),
        OnboardingDemoSource(
            id = "device-phone",
            type = OnboardingPageType.Device,
            title = "Phone",
            icon = Icons.Default.Devices,
            files = listOf(
                demoFile(
                    name = "DCIM",
                    description = "设备 · 手机照片",
                    isDirectory = true,
                    path = "/sdcard/DCIM",
                    size = 582L,
                    protocol = FileProtocol.Device,
                    protocolId = "demo-device-phone"
                ),
                demoFile(
                    name = "Documents",
                    description = "设备 · 工作文档",
                    isDirectory = true,
                    path = "/sdcard/Documents",
                    size = 47L,
                    protocol = FileProtocol.Device,
                    protocolId = "demo-device-phone"
                ),
                demoFile(
                    name = "backup-2026.zip",
                    description = "设备 · 压缩包",
                    isDirectory = false,
                    path = "/sdcard/backup-2026.zip",
                    size = 1_200_000_000L,
                    protocol = FileProtocol.Device,
                    protocolId = "demo-device-phone"
                )
            )
        ),
        OnboardingDemoSource(
            id = "share-project",
            type = OnboardingPageType.Share,
            title = "设计评审分享",
            icon = Icons.Default.Share,
            files = listOf(
                demoFile(
                    name = "UI-Review",
                    description = "分享 · 设计评审",
                    isDirectory = true,
                    path = "/UI-Review",
                    size = 8L,
                    protocol = FileProtocol.Share,
                    protocolId = "demo-share-project"
                ),
                demoFile(
                    name = "release-plan.pdf",
                    description = "分享 · 计划文档",
                    isDirectory = false,
                    path = "/release-plan.pdf",
                    size = 2_800_000L,
                    protocol = FileProtocol.Share,
                    protocolId = "demo-share-project"
                ),
                demoFile(
                    name = "assets.zip",
                    description = "分享 · 资源包",
                    isDirectory = false,
                    path = "/assets.zip",
                    size = 512_000_000L,
                    protocol = FileProtocol.Share,
                    protocolId = "demo-share-project"
                )
            )
        ),
        OnboardingDemoSource(
            id = "network-nas",
            type = OnboardingPageType.Network,
            title = "Office NAS (SMB)",
            icon = Icons.Default.Language,
            files = listOf(
                demoFile(
                    name = "Media",
                    description = "网络 · NAS 目录",
                    isDirectory = true,
                    path = "\\\\nas\\Media",
                    size = 328L,
                    protocol = FileProtocol.Network,
                    protocolId = "demo-network-nas"
                ),
                demoFile(
                    name = "Archive",
                    description = "网络 · 归档",
                    isDirectory = true,
                    path = "\\\\nas\\Archive",
                    size = 71L,
                    protocol = FileProtocol.Network,
                    protocolId = "demo-network-nas"
                ),
                demoFile(
                    name = "inventory.xlsx",
                    description = "网络 · 表格",
                    isDirectory = false,
                    path = "\\\\nas\\inventory.xlsx",
                    size = 248 * 1024L,
                    protocol = FileProtocol.Network,
                    protocolId = "demo-network-nas"
                )
            )
        )
    )
}

private fun demoFile(
    name: String,
    description: String,
    isDirectory: Boolean,
    path: String,
    size: Long,
    protocol: FileProtocol,
    protocolId: String = "",
): FileSimpleInfo {
    val extension = if (isDirectory) {
        ""
    } else {
        val suffix = name.substringAfterLast('.', "")
        if (suffix.isBlank()) "" else ".${suffix.lowercase()}"
    }
    val now = Clock.System.now().toEpochMilliseconds()
    return FileSimpleInfo(
        name = name,
        description = description,
        isDirectory = isDirectory,
        isHidden = false,
        path = path,
        mineType = extension,
        size = size,
        createdDate = now,
        updatedDate = now,
        protocol = protocol,
        protocolId = protocolId,
    )
}
