package app.filemanager.ui.screen.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.filemanager.ui.components.scaffold.AppScaffold
import app.filemanager.ui.state.main.MainState
import app.filemanager.utils.WindowSizeClass
import app.filemanager.utils.calculateWindowSizeClass
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import org.koin.compose.koinInject
import org.jetbrains.compose.ui.tooling.preview.Preview

data class OnboardingGuideScreen(
    val openAsEntry: Boolean = false,
) : Screen {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val mainState = koinInject<MainState>()

        LaunchedEffect(Unit) {
            // Keep onboarding in full-screen mode without drawer UI.
            mainState.updateExpandDrawer(false)
        }

        val closeGuide: () -> Unit = {
            if (openAsEntry) {
                if (mainState.windowSize != WindowSizeClass.Compact) {
                    mainState.updateExpandDrawer(true)
                }
                navigator.replace(HomeScreen)
            } else {
                navigator.pop()
            }
        }

        AppScaffold(
            floatingActionButton = {
                ExtendedFloatingActionButton(
                    onClick = closeGuide,
                    icon = { Icon(Icons.Default.Check, contentDescription = null) },
                    text = { Text("我知道了") }
                )
            }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                OnboardingOverviewPage()
            }
        }
    }
}

@Composable
private fun OnboardingOverviewPage() {
    GuideResponsivePage(
        mainSection = {
            GuideSectionCard(
                title = "本地 / 设备 / 分享 / 网络"
            ) {
                GuideOpenItem(
                    icon = Icons.Default.Folder,
                    title = "本地",
                    purpose = "做什么：看和整理你当前设备里的本地文件、文件夹。",
                    detail = "怎么打开：默认就是本地。"
                )
                GuideOpenItem(
                    icon = Icons.Default.Devices,
                    title = "设备",
                    purpose = "做什么：查看和管理你连接到的其他设备文件。",
                    detail = "怎么打开：侧边抽屉“设备”里点目标设备（未连接会先连接）。"
                )
                GuideOpenItem(
                    icon = Icons.Default.Share,
                    title = "分享",
                    purpose = "做什么：接收和查看分享会话里的文件。",
                    detail = "怎么打开：有分享会话时，侧边抽屉会出现“分享”列表，点一下就打开。"
                )
                GuideOpenItem(
                    icon = Icons.Default.Language,
                    title = "网络",
                    purpose = "做什么：访问已连接的网络位置里的文件。",
                    detail = "怎么打开：在侧边抽屉“网络”里点目标网络即可打开（未连接会先连接）。"
                )
            }
        }
    )
}

@Composable
private fun GuideResponsivePage(
    mainSection: @Composable () -> Unit,
) {
    GuidePageContainer { spec ->
        when (spec.screenClass) {
            WindowSizeClass.Compact -> CompactGuideLayout(
                spec = spec,
                mainSection = mainSection
            )

            WindowSizeClass.Medium -> MediumGuideLayout(
                spec = spec,
                mainSection = mainSection
            )

            WindowSizeClass.Expanded -> ExpandedGuideLayout(
                spec = spec,
                mainSection = mainSection
            )

            WindowSizeClass.Large -> LargeGuideLayout(
                spec = spec,
                mainSection = mainSection
            )

            WindowSizeClass.ExtraLarge -> ExtraLargeGuideLayout(
                spec = spec,
                mainSection = mainSection
            )
        }
    }
}

@Composable
private fun GuidePageContainer(
    content: @Composable (GuideLayoutSpec) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenClass = calculateWindowSizeClass(maxWidth, maxHeight)
        val spec = guideLayoutSpec(screenClass = screenClass, availableWidth = maxWidth)

        Box(Modifier.fillMaxSize()) {
            GuideBackground()
            content(spec)
        }
    }
}

@Composable
private fun GuideBackground() {
    val colorScheme = MaterialTheme.colorScheme

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            colorScheme.primaryContainer.copy(alpha = 0.35f),
                            colorScheme.surface.copy(alpha = 0f)
                        )
                    )
                )
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 24.dp, end = 24.dp)
                .size(160.dp)
                .clip(CircleShape)
                .background(colorScheme.secondaryContainer.copy(alpha = 0.32f))
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = 56.dp, start = 32.dp)
                .size(112.dp)
                .clip(CircleShape)
                .background(colorScheme.tertiaryContainer.copy(alpha = 0.24f))
        )
    }
}

@Composable
private fun GuideLazyContent(
    spec: GuideLayoutSpec,
    content: LazyListScope.() -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = spec.pageMaxWidth)
                .padding(horizontal = spec.horizontalPadding),
            verticalArrangement = Arrangement.spacedBy(spec.sectionSpacing),
            contentPadding = PaddingValues(vertical = 16.dp),
            content = content
        )
    }
}

@Composable
private fun CompactGuideLayout(
    spec: GuideLayoutSpec,
    mainSection: @Composable () -> Unit,
) {
    GuideLazyContent(spec = spec) {
        item { mainSection() }
    }
}

@Composable
private fun MediumGuideLayout(
    spec: GuideLayoutSpec,
    mainSection: @Composable () -> Unit,
) {
    GuideLazyContent(spec = spec) {
        item { mainSection() }
    }
}

@Composable
private fun ExpandedGuideLayout(
    spec: GuideLayoutSpec,
    mainSection: @Composable () -> Unit,
) {
    GuideLazyContent(spec = spec) {
        item { mainSection() }
    }
}

@Composable
private fun LargeGuideLayout(
    spec: GuideLayoutSpec,
    mainSection: @Composable () -> Unit,
) {
    GuideLazyContent(spec = spec) {
        item { mainSection() }
    }
}

@Composable
private fun ExtraLargeGuideLayout(
    spec: GuideLayoutSpec,
    mainSection: @Composable () -> Unit,
) {
    GuideLazyContent(spec = spec) {
        item { mainSection() }
    }
}

@Composable
private fun GuideSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                HorizontalDivider()
                content()
            }
        )
    }
}

@Composable
private fun GuideOpenItem(
    icon: ImageVector,
    title: String,
    purpose: String,
    detail: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = purpose,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private data class GuideLayoutSpec(
    val screenClass: WindowSizeClass,
    val pageMaxWidth: Dp,
    val horizontalPadding: Dp,
    val sectionSpacing: Dp,
)

private fun guideLayoutSpec(
    screenClass: WindowSizeClass,
    availableWidth: Dp,
): GuideLayoutSpec {
    return when (screenClass) {
        WindowSizeClass.Compact -> GuideLayoutSpec(
            screenClass = screenClass,
            pageMaxWidth = availableWidth,
            horizontalPadding = 16.dp,
            sectionSpacing = 12.dp
        )

        WindowSizeClass.Medium -> GuideLayoutSpec(
            screenClass = screenClass,
            pageMaxWidth = minDp(availableWidth, 900.dp),
            horizontalPadding = 20.dp,
            sectionSpacing = 14.dp
        )

        WindowSizeClass.Expanded -> GuideLayoutSpec(
            screenClass = screenClass,
            pageMaxWidth = minDp(availableWidth, 1080.dp),
            horizontalPadding = 24.dp,
            sectionSpacing = 16.dp
        )

        WindowSizeClass.Large -> GuideLayoutSpec(
            screenClass = screenClass,
            pageMaxWidth = minDp(availableWidth, 1320.dp),
            horizontalPadding = 28.dp,
            sectionSpacing = 18.dp
        )

        WindowSizeClass.ExtraLarge -> GuideLayoutSpec(
            screenClass = screenClass,
            pageMaxWidth = minDp(availableWidth, 1600.dp),
            horizontalPadding = 32.dp,
            sectionSpacing = 20.dp
        )
    }
}

private fun minDp(first: Dp, second: Dp): Dp {
    return if (first < second) first else second
}

@Preview
@Composable
private fun OnboardingGuidePagePreview() {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                OnboardingOverviewPage()
                ExtendedFloatingActionButton(
                    onClick = {},
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp),
                    icon = { Icon(Icons.Default.Check, contentDescription = null) },
                    text = { Text("我知道了") }
                )
            }
        }
    }
}
