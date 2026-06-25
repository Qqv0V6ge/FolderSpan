package app.filemanager.pro.presentation.screen.marketplace

import app.filemanager.pro.presentation.screen.marketplace.MarketplaceLayoutMode
import app.filemanager.pro.presentation.screen.marketplace.resolveBannerWidth
import app.filemanager.pro.presentation.screen.marketplace.resolveMarketplaceLayoutMode
import app.filemanager.pro.presentation.screen.marketplace.resolveMarketplaceSectionColumns
import app.filemanager.pro.presentation.screen.marketplace.HeroBanner
import app.filemanager.pro.presentation.screen.marketplace.MarketplaceStaticCardUi
import app.filemanager.pro.presentation.screen.marketplace.MarketplaceVisualTone
import app.filemanager.pro.domain.model.PluginCardUi
import app.filemanager.pro.presentation.screen.marketplace.marketplaceFeaturedCards
import app.filemanager.pro.presentation.screen.marketplace.marketplaceFreeCards
import app.filemanager.pro.presentation.screen.marketplace.marketplaceHeroBanners
import app.filemanager.pro.presentation.screen.marketplace.marketplaceNewCards
import app.filemanager.pro.presentation.screen.marketplace.marketplaceTrendCards
import app.filemanager.pro.presentation.screen.marketplace.MarketplaceEvent
import app.filemanager.pro.presentation.screen.marketplace.MarketplaceUiState

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketplacePage(
    modifier: Modifier = Modifier,
    state: MarketplaceUiState = MarketplaceUiState(),
    pagingItems: LazyPagingItems<PluginCardUi>? = null,
    onEvent: (MarketplaceEvent) -> Unit = {},
    onNavigateToUserProfile: () -> Unit = {},
) {
    val heroBanners = remember { marketplaceHeroBanners() }
    val featuredCards = remember { marketplaceFeaturedCards() }
    val newCards = remember { marketplaceNewCards() }
    val trendCards = remember { marketplaceTrendCards() }
    val freeCards = remember { marketplaceFreeCards() }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "插件市场",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "像应用商店一样浏览优质插件",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {}) {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "搜索"
                        )
                    }
                    IconButton(onClick = onNavigateToUserProfile) {
                        Icon(
                            imageVector = Icons.Filled.Person,
                            contentDescription = "用户详情"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.surface)
        ) {
            val layoutMode = resolveMarketplaceLayoutMode(DpSize(maxWidth, maxHeight))
            val maxContentWidth = when (layoutMode) {
                MarketplaceLayoutMode.Compact -> 560.dp
                MarketplaceLayoutMode.Medium -> 1040.dp
                MarketplaceLayoutMode.Expanded -> 1360.dp
            }
            val horizontalPadding = when (layoutMode) {
                MarketplaceLayoutMode.Compact -> 20.dp
                MarketplaceLayoutMode.Medium -> 28.dp
                MarketplaceLayoutMode.Expanded -> 40.dp
            }
            val verticalPadding = when (layoutMode) {
                MarketplaceLayoutMode.Compact -> 18.dp
                MarketplaceLayoutMode.Medium -> 24.dp
                MarketplaceLayoutMode.Expanded -> 32.dp
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = horizontalPadding, vertical = verticalPadding),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                MarketplaceContent(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = maxContentWidth),
                    layoutMode = layoutMode,
                    query = state.query,
                    heroBanners = heroBanners,
                    featuredCards = featuredCards,
                    newCards = newCards,
                    trendCards = trendCards,
                    freeCards = freeCards,
                    pagingItems = pagingItems,
                    onQueryChange = { onEvent(MarketplaceEvent.QueryChanged(it)) }
                )
            }
        }
    }
}

@Composable
private fun MarketplaceContent(
    modifier: Modifier,
    layoutMode: MarketplaceLayoutMode,
    query: String,
    heroBanners: List<HeroBanner>,
    featuredCards: List<MarketplaceStaticCardUi>,
    newCards: List<MarketplaceStaticCardUi>,
    trendCards: List<MarketplaceStaticCardUi>,
    freeCards: List<MarketplaceStaticCardUi>,
    pagingItems: LazyPagingItems<PluginCardUi>?,
    onQueryChange: (String) -> Unit,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(26.dp)
    ) {
        MarketplaceHeaderZone(
            layoutMode = layoutMode,
            banners = heroBanners
        )

        MarketplaceSectionIntro(layoutMode = layoutMode)
        MarketplaceSearchField(
            query = query,
            onQueryChange = onQueryChange
        )
        MarketplaceCategoryRow()

        MarketplaceSection(
            title = "编辑精选",
            actionLabel = "查看全部 >",
            cards = featuredCards,
            layoutMode = layoutMode
        )
        MarketplaceSection(
            title = "新品速递",
            actionLabel = "查看全部 >",
            cards = newCards,
            layoutMode = layoutMode
        )
        MarketplaceSection(
            title = "趋势增长",
            actionLabel = "查看全部 >",
            cards = trendCards,
            layoutMode = layoutMode
        )
        MarketplaceSection(
            title = "免费必备",
            actionLabel = "查看全部 >",
            cards = freeCards,
            layoutMode = layoutMode
        )

        if (pagingItems != null) {
            MarketplacePagingSection(
                title = "全部插件",
                pagingItems = pagingItems,
                layoutMode = layoutMode
            )
        } else {
            OutlinedButton(
                onClick = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp),
                shape = MaterialTheme.shapes.extraLarge
            ) {
                Text("加载更多")
            }
        }
    }
}

@Composable
private fun MarketplaceSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        leadingIcon = {
            Icon(
                imageVector = Icons.Filled.Search,
                contentDescription = null
            )
        },
        placeholder = {
            Text("搜索插件")
        }
    )
}

@Composable
private fun MarketplaceHeaderZone(
    layoutMode: MarketplaceLayoutMode,
    banners: List<HeroBanner>,
) {
    BoxWithConstraints {
        val bannerGap = 16.dp
        val bannerWidth = resolveBannerWidth(
            availableWidth = maxWidth,
            layoutMode = layoutMode
        )

        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val scrollState = rememberScrollState()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState),
                horizontalArrangement = Arrangement.spacedBy(bannerGap)
            ) {
                banners.forEach { banner ->
                    MarketplaceHeroBanner(
                        banner = banner,
                        width = bannerWidth
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(banners.size.coerceAtMost(4)) { index ->
                    val active = index == 1
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .width(if (active) 22.dp else 6.dp)
                            .height(6.dp)
                            .background(
                                color = if (active) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = CircleShape
                            )
                    )
                }
            }
        }
    }
}

@Composable
private fun MarketplaceHeroBanner(
    banner: HeroBanner,
    width: Dp,
) {
    val colors = marketplaceToneColors(banner.tone)
    Card(
        modifier = Modifier.width(width),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(230.dp)
                    .background(
                        brush = Brush.linearGradient(colors.heroGradient),
                        shape = MaterialTheme.shapes.extraLarge
                    )
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(16.dp)
                        .background(colors.heroBadgeContainer, CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(colors.accentRole, CircleShape)
                    )
                    Text(
                        text = banner.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onHero
                    )
                }
                Text(
                    text = banner.tag,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(18.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onHero
                )

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    colors.heroScrimLow,
                                    colors.heroScrim,
                                    colors.heroScrimHigh
                                )
                            )
                        )
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .background(
                                brush = Brush.linearGradient(
                                    listOf(
                                        colors.onHero,
                                        colors.accentRole
                                    )
                                ),
                                shape = MaterialTheme.shapes.large
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = banner.iconText,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.iconOnContainer
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = banner.title,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.onHero
                        )
                        Text(
                            text = banner.subtitle,
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onHero
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = banner.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MarketplaceMetaItem(label = "评分", value = "4.9")
                    MarketplaceMetaItem(label = "下载", value = "12k+")
                    MarketplaceMetaItem(label = "更新", value = "本周")
                }

                Button(
                    onClick = {},
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge
                ) {
                    Text("查看详情")
                }
            }
        }
    }
}

@Composable
private fun MarketplaceMetaItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun MarketplaceSectionIntro(layoutMode: MarketplaceLayoutMode) {
    val titleStyle = when (layoutMode) {
        MarketplaceLayoutMode.Compact -> MaterialTheme.typography.headlineMedium
        MarketplaceLayoutMode.Medium -> MaterialTheme.typography.displaySmall
        MarketplaceLayoutMode.Expanded -> MaterialTheme.typography.displayMedium
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "像应用商店一样浏览",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = "插件市场",
            style = titleStyle,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "发现优质插件，按场景筛选、对比评分与下载量，再决定是否安装。",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MarketplaceCategoryRow() {
    val categories = listOf("全部" to true, "效率工具" to false, "开发者" to false, "安全" to false)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        categories.forEach { (label, active) ->
            AssistChip(
                onClick = {},
                label = {
                    Text(
                        text = label,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                    )
                },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = if (active) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    labelColor = if (active) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                ),
                border = null
            )
        }
    }
}

@Composable
private fun MarketplaceSection(
    title: String,
    actionLabel: String,
    cards: List<MarketplaceStaticCardUi>,
    layoutMode: MarketplaceLayoutMode,
) {
    BoxWithConstraints {
        val minCardWidth = when (layoutMode) {
            MarketplaceLayoutMode.Compact -> 280.dp
            MarketplaceLayoutMode.Medium -> 300.dp
            MarketplaceLayoutMode.Expanded -> 316.dp
        }
        val columns = resolveMarketplaceSectionColumns(
            availableWidth = maxWidth,
            minCardWidth = minCardWidth,
            maxColumns = when (layoutMode) {
                MarketplaceLayoutMode.Compact -> 1
                MarketplaceLayoutMode.Medium -> 2
                MarketplaceLayoutMode.Expanded -> 3
            }
        ).coerceAtMost(max(1, cards.size))

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (columns <= 1) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    cards.forEach { card ->
                        MarketplacePluginCard(card = card)
                    }
                }
            } else {
                MarketplaceCardGrid(cards = cards, columns = columns)
            }
        }
    }
}

@Composable
private fun MarketplaceCardGrid(
    cards: List<MarketplaceStaticCardUi>,
    columns: Int,
) {
    val rows = cards.chunked(columns)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        rows.forEach { rowCards ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowCards.forEach { card ->
                    MarketplacePluginCard(
                        modifier = Modifier.weight(1f),
                        card = card
                    )
                }
                repeat(columns - rowCards.size) {
                    SpacerCardPlaceholder(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SpacerCardPlaceholder(modifier: Modifier = Modifier) {
    Box(modifier = modifier)
}

@Composable
private fun MarketplacePluginCard(
    card: MarketplaceStaticCardUi,
    modifier: Modifier = Modifier,
) {
    val statusToneRole = marketplaceToneColors(card.statusTone).status
    val iconToneRoles = marketplaceToneColors(card.iconTone)
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, top = 20.dp, end = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .background(
                            brush = Brush.linearGradient(iconToneRoles.iconContainerRoles),
                            shape = MaterialTheme.shapes.large
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = card.iconText,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = iconToneRoles.iconOnContainer
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = card.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = card.category,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = card.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }

                OutlinedButton(onClick = {}, shape = MaterialTheme.shapes.large) {
                    Text("获取")
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, top = 14.dp, end = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MarketplaceStatPill(icon = Icons.Filled.Star, value = card.rating)
                    MarketplaceTextMeta(text = card.ratingCount)
                    MarketplaceTextMeta(text = card.downloads)
                    MarketplaceTextMeta(text = card.version)
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "pluginId: ${card.pluginId}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                    Text(
                        text = "authorId: ${card.authorId}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }

                Text(
                    text = card.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .background(
                            color = marketplaceToneColors(card.statusTone).statusContainer,
                            shape = CircleShape
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = card.status,
                        style = MaterialTheme.typography.labelSmall,
                        color = statusToneRole,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "详情",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MarketplacePagingSection(
    title: String,
    pagingItems: LazyPagingItems<PluginCardUi>,
    layoutMode: MarketplaceLayoutMode,
) {
    BoxWithConstraints {
        val minCardWidth = when (layoutMode) {
            MarketplaceLayoutMode.Compact -> 280.dp
            MarketplaceLayoutMode.Medium -> 300.dp
            MarketplaceLayoutMode.Expanded -> 316.dp
        }
        val columns = resolveMarketplaceSectionColumns(
            availableWidth = maxWidth,
            minCardWidth = minCardWidth,
            maxColumns = when (layoutMode) {
                MarketplaceLayoutMode.Compact -> 1
                MarketplaceLayoutMode.Medium -> 2
                MarketplaceLayoutMode.Expanded -> 3
            }
        )
        val cards = (0 until pagingItems.itemCount).mapNotNull { pagingItems[it] }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )

            when (val refresh = pagingItems.loadState.refresh) {
                is LoadState.Loading -> MarketplacePagingMessage("正在加载插件...")
                is LoadState.Error -> MarketplacePagingRetry(
                    message = refresh.error.message ?: "插件加载失败。",
                    onRetry = pagingItems::retry
                )
                is LoadState.NotLoading -> {
                    if (cards.isEmpty()) {
                        MarketplacePagingMessage("暂无插件。")
                    } else if (columns <= 1) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            cards.forEach { card ->
                                MarketplaceDynamicPluginCard(card = card)
                            }
                        }
                    } else {
                        MarketplaceDynamicCardGrid(cards = cards, columns = columns)
                    }
                }
            }

            when (val append = pagingItems.loadState.append) {
                is LoadState.Loading -> MarketplacePagingMessage("正在加载更多...")
                is LoadState.Error -> MarketplacePagingRetry(
                    message = append.error.message ?: "加载更多失败。",
                    onRetry = pagingItems::retry
                )
                is LoadState.NotLoading -> Unit
            }
        }
    }
}

@Composable
private fun MarketplaceDynamicCardGrid(
    cards: List<PluginCardUi>,
    columns: Int,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        cards.chunked(columns).forEach { rowCards ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                rowCards.forEach { card ->
                    MarketplaceDynamicPluginCard(
                        modifier = Modifier.weight(1f),
                        card = card
                    )
                }
                repeat(columns - rowCards.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MarketplaceDynamicPluginCard(
    card: PluginCardUi,
    modifier: Modifier = Modifier,
) {
    val staticCard = MarketplaceStaticCardUi(
        title = card.title,
        category = card.category,
        summary = card.summary,
        rating = card.rating,
        ratingCount = "${card.ratingCount} 评分",
        downloads = "${card.downloads} 下载",
        version = card.version,
        pluginId = card.pluginId,
        authorId = card.authorId,
        status = card.status,
        statusTone = MarketplaceVisualTone.Primary,
        iconText = card.title.take(2).uppercase(),
        iconTone = MarketplaceVisualTone.Secondary
    )
    MarketplacePluginCard(card = staticCard, modifier = modifier)
}

@Composable
private fun MarketplacePagingMessage(text: String) {
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun MarketplacePagingRetry(
    message: String,
    onRetry: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = message,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        TextButton(onClick = onRetry) {
            Text("重试")
        }
    }
}

@Composable
private fun MarketplaceStatPill(
    icon: ImageVector,
    value: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private data class MarketplaceToneColors(
    val heroGradient: List<Color>,
    val iconContainerRoles: List<Color>,
    val accentRole: Color,
    val status: Color,
    val statusContainer: Color,
    val onHero: Color,
    val heroBadgeContainer: Color,
    val heroScrimLow: Color,
    val heroScrim: Color,
    val heroScrimHigh: Color,
    val iconOnContainer: Color,
)

@Composable
private fun marketplaceToneColors(tone: MarketplaceVisualTone): MarketplaceToneColors {
    val colorScheme = MaterialTheme.colorScheme
    return when (tone) {
        MarketplaceVisualTone.Primary -> MarketplaceToneColors(
            heroGradient = listOf(colorScheme.primary, colorScheme.primaryContainer),
            iconContainerRoles = listOf(colorScheme.primaryContainer, colorScheme.surfaceContainerHighest),
            accentRole = colorScheme.primaryContainer,
            status = colorScheme.primary,
            statusContainer = colorScheme.primaryContainer,
            onHero = colorScheme.onPrimary,
            heroBadgeContainer = colorScheme.primaryContainer,
            heroScrimLow = colorScheme.primary,
            heroScrim = colorScheme.scrim,
            heroScrimHigh = colorScheme.scrim,
            iconOnContainer = colorScheme.onPrimaryContainer
        )
        MarketplaceVisualTone.Secondary -> MarketplaceToneColors(
            heroGradient = listOf(colorScheme.secondary, colorScheme.secondaryContainer),
            iconContainerRoles = listOf(colorScheme.secondaryContainer, colorScheme.surfaceContainerHighest),
            accentRole = colorScheme.secondaryContainer,
            status = colorScheme.secondary,
            statusContainer = colorScheme.secondaryContainer,
            onHero = colorScheme.onSecondary,
            heroBadgeContainer = colorScheme.secondaryContainer,
            heroScrimLow = colorScheme.secondary,
            heroScrim = colorScheme.scrim,
            heroScrimHigh = colorScheme.scrim,
            iconOnContainer = colorScheme.onSecondaryContainer
        )
        MarketplaceVisualTone.Tertiary -> MarketplaceToneColors(
            heroGradient = listOf(colorScheme.tertiary, colorScheme.tertiaryContainer),
            iconContainerRoles = listOf(colorScheme.tertiaryContainer, colorScheme.surfaceContainerHighest),
            accentRole = colorScheme.tertiaryContainer,
            status = colorScheme.tertiary,
            statusContainer = colorScheme.tertiaryContainer,
            onHero = colorScheme.onTertiary,
            heroBadgeContainer = colorScheme.tertiaryContainer,
            heroScrimLow = colorScheme.tertiary,
            heroScrim = colorScheme.scrim,
            heroScrimHigh = colorScheme.scrim,
            iconOnContainer = colorScheme.onTertiaryContainer
        )
    }
}

@Composable
private fun MarketplaceTextMeta(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
