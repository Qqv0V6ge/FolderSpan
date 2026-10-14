package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.*
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import com.folderspan.pro.domain.model.*
import com.folderspan.ui.components.pagestate.*
import com.seiko.imageloader.component.fetcher.ByteArrayFetcher
import com.seiko.imageloader.model.ImageRequest
import com.seiko.imageloader.rememberImagePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import qrcode.QRCode
import strings.AppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarketplacePage(
    modifier: Modifier = Modifier,
    state: MarketplaceUiState = MarketplaceUiState(),
    pagingItems: LazyPagingItems<PluginCardUi>? = null,
    onEvent: (MarketplaceEvent) -> Unit = {},
    onNavigateToUserProfile: () -> Unit = {},
    onNavigateToLogin: () -> Unit = {},
) {
    Scaffold(modifier, topBar = {
        TopAppBar(title = { Text(state.detail?.name ?: AppStrings.ui_plug_market, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                if (state.selectedId != null) IconButton({ onEvent(MarketplaceEvent.Close) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.ui_close)
                }
            },
            actions = { IconButton(if (state.signedIn) onNavigateToUserProfile else onNavigateToLogin) {
                Icon(Icons.Default.AccountCircle, AppStrings.marketplace_account)
            } })
    }) { padding ->
        if (state.selectedId != null) {
            MarketplaceDetailContent(state, onEvent, onNavigateToLogin, Modifier.padding(padding).fillMaxSize())
        } else {
            Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = state.query, onValueChange = { onEvent(MarketplaceEvent.QueryChanged(it)) },
                    label = { Text(AppStrings.ui_search_plugin) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MarketplaceFacetMenu(AppStrings.marketplace_category, state.category, state.facets.categories, Modifier.weight(1f)) {
                        onEvent(MarketplaceEvent.CategoryChanged(it))
                    }
                    MarketplaceFacetMenu(AppStrings.marketplace_tag, state.tag, state.facets.tags, Modifier.weight(1f)) {
                        onEvent(MarketplaceEvent.TagChanged(it))
                    }
                }
                MarketplacePriceRange(state, onEvent)
                state.facetsError?.let { message ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(message, modifier = Modifier.weight(1f))
                        TextButton({ onEvent(MarketplaceEvent.ReloadFacets) }) { Text(AppStrings.ui_try_again) }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(state.onlyFree, { onEvent(MarketplaceEvent.FreeChanged(!state.onlyFree)) }, { Text(AppStrings.ui_free) })
                    FilterChip(state.onlyPaid, { onEvent(MarketplaceEvent.PaidChanged(!state.onlyPaid)) }, { Text(AppStrings.marketplace_paid) })
                    FilterChip(state.orderBy == "updatedAt", { onEvent(MarketplaceEvent.SortChanged("updatedAt", "desc")) }, { Text(AppStrings.marketplace_latest) })
                    FilterChip(state.orderBy == "downloads", { onEvent(MarketplaceEvent.SortChanged("downloads", "desc")) }, { Text(AppStrings.marketplace_downloads) })
                    FilterChip(state.orderBy == "price", { onEvent(MarketplaceEvent.SortChanged("price", if (state.sort == "asc") "desc" else "asc")) },
                        { Text(AppStrings.marketplace_price + if (state.sort == "asc") " ↑" else " ↓") })
                    TextButton({ pagingItems?.refresh() }) { Text(AppStrings.marketplace_refresh) }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("" to AppStrings.marketplace_all_platforms, "android" to "Android", "ios" to "iOS", "windows" to "Windows", "mac" to "macOS", "linux" to "Linux", "js" to "JavaScript", "wasm" to "WebAssembly").forEach { (value, label) ->
                        FilterChip(state.platform == value, { onEvent(MarketplaceEvent.PlatformChanged(value)) }, { Text(label) })
                    }
                }
                if (pagingItems != null) PageStateLayout(
                    state = marketplaceSectionPageViewState(pagingItems.loadState.refresh, pagingItems.itemCount),
                    refreshState = marketplaceSectionRefreshState(pagingItems.loadState.refresh, pagingItems.itemCount),
                    modifier = Modifier.weight(1f),
                    onRefresh = pagingItems::refresh, onRetry = pagingItems::retry, onRetryRefresh = pagingItems::refresh,
                ) {
                    LazyVerticalGrid(GridCells.Adaptive(280.dp), Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(pagingItems.itemCount, key = { pagingItems.peek(it)?.pluginId ?: "placeholder-$it" }) { index ->
                            pagingItems[index]?.let { card ->
                                OutlinedCard(onClick = { onEvent(MarketplaceEvent.Open(card.pluginId)) }, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(card.title, style = MaterialTheme.typography.titleMedium)
                                        Text(card.summary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                        if (card.category.isNotEmpty()) Text(card.category, style = MaterialTheme.typography.labelMedium)
                                        Text("★ ${card.rating} (${card.ratingCount}) · ${card.version}", style = MaterialTheme.typography.bodySmall)
                                        Text(if (card.isFree) AppStrings.ui_free else marketplacePrice(card.priceMinor, card.currency), style = MaterialTheme.typography.titleSmall)
                                    }
                                }
                            }
                        }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            PageAppendFooter(state = when (val append = pagingItems.loadState.append) {
                                is LoadState.Loading -> PageAppendState.Loading
                                is LoadState.Error -> PageAppendState.Error(append.error.message ?: AppStrings.ui_failed_load_more)
                                is LoadState.NotLoading -> if (append.endOfPaginationReached) PageAppendState.End else PageAppendState.Idle
                            }, onRetry = pagingItems::retry)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarketplaceDetailContent(state: MarketplaceUiState, onEvent: (MarketplaceEvent) -> Unit,
    onLogin: () -> Unit, modifier: Modifier) {
    var confirmPurchase by remember(state.selectedId, state.pack?.quoteId, state.accountId) { mutableStateOf(false) }
    var channel by remember { mutableStateOf("wechat") }
    var comment by remember(state.selectedId, state.pack?.versionId, state.accountId) { mutableStateOf("") }
    var score by remember { mutableIntStateOf(5) }
    val busy = state.loading || state.stage in listOf(AcquisitionStage.Downloading, AcquisitionStage.Installing, AcquisitionStage.Ordering)
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            Column(Modifier.widthIn(max = 880.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    TextButton({ onEvent(MarketplaceEvent.RefreshDetail) }, enabled = !busy) { Text(AppStrings.ui_try_again) }
                }
                state.notice?.let { Text(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                state.detail?.let { detail ->
                    Text(detail.authorName.ifBlank { AppStrings.ui_plugin_author }, style = MaterialTheme.typography.labelLarge)
                    Text(detail.shortDescription, style = MaterialTheme.typography.titleMedium)
                    Text(detail.description)
                    Text("★ ${detail.allVersionRating} (${detail.allVersionRatingCount})", style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.versions.forEach { version ->
                        FilterChip(state.pack?.versionId == version.versionId, { onEvent(MarketplaceEvent.SelectVersion(version.versionId)) },
                            { Text(version.versionNumber) }, enabled = !busy)
                    }
                }
                state.pack?.let { pack ->
                    state.versions.firstOrNull { it.versionId == pack.versionId }?.changelog?.takeIf(String::isNotBlank)?.let { Text(it) }
                    androidx.compose.foundation.text.selection.SelectionContainer { Text(pack.pluginId, style = MaterialTheme.typography.bodySmall) }
                    Text(AppStrings.marketplace_supported_platforms + ": " + pack.platforms.joinToString(", "))
                    if (pack.minHostVersion.isNotBlank() || pack.maxHostVersion.isNotBlank()) Text(AppStrings.marketplace_host_versions + ": " + pack.minHostVersion + " – " + pack.maxHostVersion)
                    Text(if (pack.priceMinor == 0L) AppStrings.ui_free else marketplacePrice(pack.priceMinor, pack.currency), style = MaterialTheme.typography.headlineSmall)
                    state.installed[pack.pluginId]?.let { Text(AppStrings.marketplace_installed_version + " " + it) }
                    if (!pack.canInstall) Text(AppStrings.marketplace_incompatible, color = MaterialTheme.colorScheme.error)
                    val installed = state.installed[pack.pluginId]
                    val newer = installed == null || isNewerPluginVersion(pack.version, installed)
                    if (!newer) Text(AppStrings.marketplace_up_to_date)
                    if (pack.permissions.isNotEmpty()) Text(AppStrings.marketplace_permissions + ": " + pack.permissions.joinToString(", ", transform = ::marketplacePermissionLabel))
                    Button(onClick = {
                        when {
                            pack.priceMinor == 0L || state.unlocked -> onEvent(MarketplaceEvent.Install)
                            !state.signedIn -> onLogin()
                            else -> confirmPurchase = true
                        }
                    }, enabled = !busy && pack.canInstall && newer) {
                        Text(when {
                            pack.priceMinor > 0 && !state.unlocked && !state.signedIn -> AppStrings.marketplace_sign_in_purchase
                            pack.priceMinor > 0 && !state.unlocked -> AppStrings.marketplace_buy
                            installed != null -> AppStrings.marketplace_update
                            else -> AppStrings.marketplace_get
                        })
                    }
                    if (state.signedIn) TextButton({ onEvent(MarketplaceEvent.Restore) }, enabled = !busy) { Text(AppStrings.marketplace_restore) }
                }
                when (state.stage) {
                    AcquisitionStage.Ordering -> Text(AppStrings.marketplace_ordering)
                    AcquisitionStage.AwaitingPayment -> {
                        Text(AppStrings.marketplace_awaiting_payment)
                        state.payment?.let { payment ->
                            MarketplaceQR(payment.action.value)
                            Text(AppStrings.marketplace_scan_help, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    AcquisitionStage.Fulfilling -> Text(AppStrings.marketplace_fulfilling)
                    AcquisitionStage.Ready -> Text(AppStrings.marketplace_ready)
                    AcquisitionStage.Downloading, AcquisitionStage.Installing -> {
                        Text(if (state.stage == AcquisitionStage.Installing) AppStrings.marketplace_installing else AppStrings.marketplace_downloading)
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    else -> Unit
                }
                if (busy || state.stage in listOf(AcquisitionStage.AwaitingPayment, AcquisitionStage.Fulfilling)) {
                    TextButton({ onEvent(MarketplaceEvent.Cancel) }) { Text(AppStrings.ui_cancel) }
                }
            }
        }
        items(state.images.size) { index -> MarketplaceImage(state.images[index], AppStrings.marketplace_screenshot, Modifier.widthIn(max = 600.dp).heightIn(max = 320.dp).fillMaxWidth()) }
        item {
            Column(Modifier.widthIn(max = 880.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(AppStrings.marketplace_reviews, style = MaterialTheme.typography.titleLarge)
                if (state.ratings.isEmpty() && !state.loading) Text(AppStrings.marketplace_no_reviews)
                if (state.signedIn && state.pack != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (1..5).forEach { value -> FilterChip(score == value, { score = value }, { Text("$value ★") }) }
                    }
                    OutlinedTextField(comment, { if (it.count { char -> !char.isLowSurrogate() } <= 512) comment = it }, label = { Text(AppStrings.marketplace_review_comment) }, modifier = Modifier.fillMaxWidth())
                    TextButton({ onEvent(MarketplaceEvent.Rate(score, comment)) }, enabled = !busy) { Text(AppStrings.marketplace_submit_review) }
                }
            }
        }
        items(state.ratings) { rating ->
            Column(Modifier.widthIn(max = 880.dp).fillMaxWidth().padding(vertical = 8.dp)) {
                Text("${rating.user.name} · ${rating.score} ★", style = MaterialTheme.typography.titleSmall)
                Text(rating.comment)
                Text(rating.createdAt, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (state.ratings.size < state.ratingsTotal) item {
            TextButton({ onEvent(MarketplaceEvent.MoreRatings) }, enabled = !busy) { Text(AppStrings.marketplace_more_reviews) }
        }
    }
    if (confirmPurchase) AlertDialog(onDismissRequest = { confirmPurchase = false },
        title = { Text(AppStrings.marketplace_confirm_purchase) },
        text = {
            Column {
                Text(state.detail?.name.orEmpty())
                state.pack?.let { Text(marketplacePrice(it.priceMinor, it.currency)) }
                listOf("wechat" to AppStrings.marketplace_wechat, "alipay" to AppStrings.marketplace_alipay).forEach { (value, label) ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { channel = value }) {
                        RadioButton(channel == value, { channel = value }); Text(label)
                    }
                }
                Text(AppStrings.marketplace_scan_help)
            }
        },
        confirmButton = { TextButton({ confirmPurchase = false; onEvent(MarketplaceEvent.Purchase(channel)) }) { Text(AppStrings.marketplace_confirm_purchase) } },
        dismissButton = { TextButton({ confirmPurchase = false }) { Text(AppStrings.ui_cancel) } })
}

@Composable
private fun MarketplaceFacetMenu(label: String, selected: String, options: List<MarketplaceFacet>, modifier: Modifier, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth()) {
            Text(label + ": " + (options.firstOrNull { it.slug == selected }?.name ?: AppStrings.marketplace_all), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem({ Text(AppStrings.marketplace_all) }, { expanded = false; onSelect("") })
            options.forEach { option -> DropdownMenuItem({ Text(option.name) }, { expanded = false; onSelect(option.slug) }) }
        }
    }
}
private fun marketplacePermissionLabel(permission: String) = when (permission) {
    "storage" -> AppStrings.plugin_storage
    "files.read" -> AppStrings.plugin_files_read
    "files.write" -> AppStrings.plugin_files_write
    "network" -> AppStrings.plugin_network
    "notifications" -> AppStrings.plugin_notifications
    "alarms" -> AppStrings.plugin_alarms
    else -> permission
}

@Composable
private fun MarketplaceImage(bytes: ByteArray, description: String, modifier: Modifier) {
    val request = remember(bytes) { ImageRequest(data = bytes) { components { add(ByteArrayFetcher.Factory()) } } }
    Image(rememberImagePainter(request), description, modifier)
}
@Composable
private fun MarketplaceQR(value: String) {
    var bytes by remember(value) { mutableStateOf<ByteArray?>(null) }
    var failed by remember(value) { mutableStateOf(false) }
    LaunchedEffect(value) {
        try { bytes = withContext(Dispatchers.Default) { QRCode.ofSquares().withColor(0xff000000.toInt()).withBackgroundColor(0xffffffff.toInt()).withSize(8).build(value).renderToBytes() } }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
    }
    when {
        failed -> Text(AppStrings.marketplace_qr_failed)
        bytes == null -> CircularProgressIndicator()
        else -> MarketplaceImage(requireNotNull(bytes), AppStrings.marketplace_payment_qr, Modifier.size(240.dp).background(androidx.compose.ui.graphics.Color.White))
    }
}
internal fun isNewerPluginVersion(available: String, installed: String): Boolean = runCatching {
    com.folderspan.plugin.isPluginVersionNewer(available, installed)
}.getOrDefault(false)

internal fun marketplaceSectionPageViewState(refresh: LoadState, itemCount: Int): PageViewState = resolvePageViewState(
    isLoading = refresh is LoadState.Loading && itemCount == 0,
    errorState = (refresh as? LoadState.Error)?.takeIf { itemCount == 0 }?.let {
        PageErrorState(PageErrorType.General, it.error.message ?: AppStrings.ui_plugin_loading_failed)
    },
    isEmpty = itemCount == 0, emptyMessage = AppStrings.ui_there_no_plugins_yet,
)
internal fun marketplaceSectionRefreshState(refresh: LoadState, itemCount: Int): PageRefreshState = when {
    refresh is LoadState.Loading && itemCount > 0 -> PageRefreshState.Refreshing
    refresh is LoadState.Error && itemCount > 0 -> PageRefreshState.Error(refresh.error.message ?: AppStrings.ui_plugin_loading_failed)
    else -> PageRefreshState.Idle
}

@Composable
private fun MarketplacePriceRange(state: MarketplaceUiState, onEvent: (MarketplaceEvent) -> Unit) {
    var minimum by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(state.minPriceMinor?.let { marketplacePrice(it, "CNY").removePrefix("¥") }.orEmpty()) }
    var maximum by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(state.maxPriceMinor?.let { marketplacePrice(it, "CNY").removePrefix("¥") }.orEmpty()) }
    val min = marketplacePriceMinor(minimum)
    val max = marketplacePriceMinor(maximum)
    val invalid = (minimum.isNotEmpty() && min == null) || (maximum.isNotEmpty() && max == null) ||
        (min != null && max != null && min > max)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(minimum, { minimum = it }, singleLine = true, isError = invalid,
            label = { Text(AppStrings.marketplace_min_price) }, modifier = Modifier.weight(1f))
        OutlinedTextField(maximum, { maximum = it }, singleLine = true, isError = invalid,
            label = { Text(AppStrings.marketplace_max_price) }, modifier = Modifier.weight(1f))
        TextButton({ onEvent(MarketplaceEvent.PriceRangeChanged(min, max)) }, enabled = !invalid) { Text(AppStrings.marketplace_apply_price) }
    }
}
