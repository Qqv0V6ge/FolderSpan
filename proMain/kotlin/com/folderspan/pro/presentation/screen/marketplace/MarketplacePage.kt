package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.core.ui.components.AuthStatusTone
import com.folderspan.pro.core.ui.components.ProSnackbarHost
import com.folderspan.pro.core.ui.components.showProSnackbar
import com.folderspan.ui.components.pagestate.*
import com.seiko.imageloader.component.fetcher.ByteArrayFetcher
import com.seiko.imageloader.model.ImageRequest
import com.seiko.imageloader.rememberImagePainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import qrcode.QRCode
import strings.AppStrings

@Composable
fun MarketplacePage(
    modifier: Modifier = Modifier,
    state: MarketplaceUiState = MarketplaceUiState(),
    pagingItems: LazyPagingItems<PluginCardUi>? = null,
    onEvent: (MarketplaceEvent) -> Unit = {},
    onNavigateToLogin: () -> Unit = {},
    onNavigateBack: () -> Unit = {},
    loadLogo: suspend (String) -> ByteArray? = { null },
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(state.authorId, state.query, state.category, state.tag, state.platform, state.onlyFree,
        state.onlyPaid, state.minPriceMinor, state.maxPriceMinor, state.orderBy, state.sort) { gridState.scrollToItem(0) }
    Scaffold(
        modifier = modifier,
        topBar = {
            MarketplaceTopBar(
                onBack = { if (state.selectedId != null) onEvent(MarketplaceEvent.Close) else onNavigateBack() },
            )
        },
    ) { padding ->
        if (state.selectedId != null) {
            MarketplaceDetailContent(state, onEvent, onNavigateToLogin, Modifier.padding(padding).fillMaxSize())
        } else {
            val refresh = pagingItems?.loadState?.refresh ?: LoadState.Loading
            val appendState = when (val append = pagingItems?.loadState?.append) {
                is LoadState.Loading -> PageAppendState.Loading
                is LoadState.Error -> PageAppendState.Error(append.error.message ?: AppStrings.ui_failed_load_more)
                is LoadState.NotLoading -> if (append.endOfPaginationReached) PageAppendState.End else PageAppendState.Idle
                null -> PageAppendState.Idle
            }
            MarketplaceCatalogContent(
                state = state,
                gridState = gridState,
                itemCount = pagingItems?.itemCount ?: 0,
                itemAt = { pagingItems?.get(it) },
                itemKey = { pagingItems?.peek(it)?.pluginId ?: "placeholder-$it" },
                pageState = marketplaceSectionPageViewState(refresh, pagingItems?.itemCount ?: 0, state.authorId != null),
                refreshState = marketplaceSectionRefreshState(refresh, pagingItems?.itemCount ?: 0),
                appendState = appendState,
                onEvent = onEvent,
                onRefresh = { pagingItems?.refresh() },
                onRetry = { pagingItems?.retry() },
                loadLogo = loadLogo,
                modifier = Modifier.padding(padding).fillMaxSize(),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarketplaceTopBar(onBack: () -> Unit, modifier: Modifier = Modifier) {
    TopAppBar(
        title = { Text(AppStrings.ui_plug_market, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.ui_return) }
        },
        modifier = modifier,
    )
}

internal fun marketplacePermissionLabel(permission: String) = when (permission) {
    "storage" -> AppStrings.plugin_storage
    "files.read" -> AppStrings.plugin_files_read
    "files.write" -> AppStrings.plugin_files_write
    "network" -> AppStrings.plugin_network
    "notifications" -> AppStrings.plugin_notifications
    "alarms" -> AppStrings.plugin_alarms
    else -> permission
}

@Composable
internal fun MarketplaceImage(bytes: ByteArray, description: String, modifier: Modifier) {
    val request = remember(bytes) { ImageRequest(data = bytes) { components { add(ByteArrayFetcher.Factory()) } } }
    Image(rememberImagePainter(request), description, modifier)
}

@Composable
internal fun MarketplaceSnackbar(
    error: String?,
    notice: String? = null,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val snackbar = remember { SnackbarHostState() }
    val retry by rememberUpdatedState(onRetry)
    LaunchedEffect(error, notice) {
        val message = error ?: notice ?: return@LaunchedEffect
        val result = snackbar.showProSnackbar(
            message = message,
            tone = if (error != null) AuthStatusTone.Error else AuthStatusTone.Info,
            actionLabel = if (error != null && retry != null) AppStrings.ui_try_again else null,
            withDismissAction = true,
        )
        if (result == SnackbarResult.ActionPerformed) retry?.invoke()
    }
    ProSnackbarHost(snackbar, modifier)
}

@Composable
internal fun MarketplaceQR(value: String) {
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

internal fun marketplaceSectionPageViewState(refresh: LoadState, itemCount: Int, authorScoped: Boolean = false): PageViewState = resolvePageViewState(
    isLoading = refresh is LoadState.Loading && itemCount == 0,
    errorState = (refresh as? LoadState.Error)?.takeIf { itemCount == 0 }?.let {
        PageErrorState(PageErrorType.General, it.error.message ?: AppStrings.ui_plugin_loading_failed)
    },
    isEmpty = itemCount == 0, emptyMessage = if (authorScoped) AppStrings.marketplace_author_empty else AppStrings.ui_there_no_plugins_yet,
)
internal fun marketplaceSectionRefreshState(refresh: LoadState, itemCount: Int): PageRefreshState = when {
    refresh is LoadState.Loading && itemCount > 0 -> PageRefreshState.Refreshing
    refresh is LoadState.Error && itemCount > 0 -> PageRefreshState.Error(refresh.error.message ?: AppStrings.ui_plugin_loading_failed)
    else -> PageRefreshState.Idle
}
