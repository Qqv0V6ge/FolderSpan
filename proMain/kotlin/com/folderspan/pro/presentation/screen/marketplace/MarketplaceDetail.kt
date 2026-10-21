package com.folderspan.pro.presentation.screen.marketplace

import androidx.compose.foundation.background
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalPointerSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.material3.carousel.HorizontalCenteredHeroCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import com.folderspan.pro.domain.model.MarketplaceDetail
import com.folderspan.pro.domain.model.marketplacePrice
import com.folderspan.ui.components.pagestate.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlin.math.abs
import strings.AppStrings

@Composable
internal fun MarketplaceDetailContent(
    state: MarketplaceUiState,
    onEvent: (MarketplaceEvent) -> Unit,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmPurchase by remember(state.selectedId, state.pack?.quoteId, state.accountId) { mutableStateOf(false) }
    var channel by remember(state.selectedId, state.accountId) { mutableStateOf("wechat") }
    var comment by remember(state.selectedId, state.pack?.versionId, state.accountId) { mutableStateOf("") }
    var score by remember(state.selectedId, state.pack?.versionId, state.accountId) { mutableIntStateOf(5) }
    val busy = state.loading || state.stage in listOf(AcquisitionStage.Downloading, AcquisitionStage.Installing, AcquisitionStage.Ordering)
    val pageState = resolvePageViewState(
        isLoading = state.loading && state.detail == null,
        errorState = state.error?.takeIf { state.detail == null }?.let { PageErrorState(PageErrorType.General, it) },
        isEmpty = state.detail == null,
        emptyMessage = AppStrings.marketplace_no_version,
    )
    PageStateLayout(
        state = pageState,
        onRetry = { onEvent(MarketplaceEvent.RefreshDetail) },
        modifier = modifier,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact = !marketplaceDetailHasSideActions(maxWidth)
            val gutter = if (compact) 16.dp else 24.dp
            val previewHeight = minOf(
                (maxWidth - gutter * 2).coerceAtMost(720.dp) / 1.6f,
                (maxHeight * 0.6f).coerceAtLeast(200.dp),
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("marketplace-detail-list"),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                item(key = "overview") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
                        val getPlugin = {
                            val pack = state.pack
                            when {
                                pack == null -> Unit
                                state.stage in listOf(AcquisitionStage.AwaitingPayment, AcquisitionStage.Fulfilling) -> onEvent(MarketplaceEvent.Restore)
                                pack.priceMinor == 0L || state.unlocked -> onEvent(MarketplaceEvent.Install)
                                !state.signedIn -> onLogin()
                                else -> confirmPurchase = true
                            }
                        }
                        if (compact) {
                            state.detail?.let { MarketplacePluginHeader(it, state.logo, onEvent) }
                            MarketplaceAcquireActions(state, busy, getPlugin, onEvent, Modifier.fillMaxWidth())
                        } else {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Top) {
                                state.detail?.let { MarketplacePluginHeader(it, state.logo, onEvent, Modifier.weight(1f)) }
                                MarketplaceAcquireActions(state, busy, getPlugin, onEvent, Modifier.width(200.dp))
                            }
                        }
                        MarketplaceAcquisitionStatus(state, busy, onEvent)
                        TextButton(
                            onClick = { if (state.signedIn) onEvent(MarketplaceEvent.OpenReport) else onLogin() },
                            enabled = state.pack != null && !state.loading,
                            modifier = Modifier.testTag("marketplace-report"),
                        ) { Text(AppStrings.marketplace_report) }
                    }
                }
                if (state.images.isNotEmpty()) item(key = "screenshots") {
                    MarketplaceScreenshots(state.images, compact, gutter, previewHeight)
                }
                state.detail?.description?.takeIf(String::isNotBlank)?.let { description ->
                    item(key = "description") {
                        Column(Modifier.fillMaxWidth().padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            MarketplaceSectionTitle(AppStrings.marketplace_about_plugin)
                            SelectionContainer {
                                Text(description, style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.widthIn(max = 840.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                item(key = "version") {
                    MarketplaceVersionInfo(state, busy, onEvent, Modifier.fillMaxWidth().padding(horizontal = gutter))
                }
                item(key = "reviews") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        MarketplaceSectionTitle(AppStrings.marketplace_reviews)
                        if (state.ratings.isEmpty() && !state.loading) {
                            Text(AppStrings.marketplace_no_reviews, style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (state.signedIn && state.pack != null) {
                            SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 400.dp).fillMaxWidth()) {
                                (1..5).forEach { value ->
                                    SegmentedButton(
                                        selected = score == value, onClick = { score = value }, enabled = !busy,
                                        shape = SegmentedButtonDefaults.itemShape(value - 1, 5),
                                        icon = {}, label = { Text("$value ★") },
                                        modifier = Modifier.semantics { contentDescription = AppStrings.ui_arg0_rating.format(arg0 = value.toString()) },
                                    )
                                }
                            }
                            OutlinedTextField(
                                comment, { if (it.count { char -> !char.isLowSurrogate() } <= 512) comment = it },
                                label = { Text(AppStrings.marketplace_review_comment) }, enabled = !busy,
                                minLines = 3, modifier = Modifier.fillMaxWidth().testTag("marketplace-review-comment"),
                            )
                            FilledTonalButton({ onEvent(MarketplaceEvent.Rate(score, comment)) }, enabled = !busy) {
                                Text(AppStrings.marketplace_submit_review)
                            }
                        }
                    }
                }
                itemsIndexed(state.ratings, key = { index, _ -> "rating-$index" }) { _, rating ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text(rating.user.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text("${rating.score} ★", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(rating.comment, style = MaterialTheme.typography.bodyMedium)
                        Text(rating.createdAt, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (state.ratings.size < state.ratingsTotal) item(key = "more-reviews") {
                    TextButton({ onEvent(MarketplaceEvent.MoreRatings) }, enabled = !busy, modifier = Modifier.padding(horizontal = gutter)) {
                        Text(AppStrings.marketplace_more_reviews)
                    }
                }
            }
            MarketplaceSnackbar(
                error = state.error,
                notice = state.notice,
                onRetry = { onEvent(MarketplaceEvent.RefreshDetail) },
                modifier = Modifier.align(Alignment.BottomCenter).testTag("marketplace-detail-snackbar"),
            )
        }
    }
    state.report?.let { report ->
        key(state.accountId, report.pluginId, report.versionId) {
            MarketplaceReportDialog(report, state.detail?.name.orEmpty(), state.pack?.version.orEmpty(), onEvent)
        }
    }
    if (confirmPurchase) AlertDialog(
        onDismissRequest = { confirmPurchase = false },
        title = { Text(AppStrings.marketplace_confirm_purchase) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(state.detail?.name.orEmpty(), style = MaterialTheme.typography.titleMedium)
                state.pack?.let { Text(marketplacePrice(it.priceMinor, it.currency), style = MaterialTheme.typography.headlineSmall) }
                (listOf("wechat" to AppStrings.marketplace_wechat, "alipay" to AppStrings.marketplace_alipay) +
                    if (state.mockPaymentAvailable) listOf("mock" to AppStrings.marketplace_mock_payment) else emptyList()).forEach { (value, label) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(channel == value, role = Role.RadioButton, onClick = { channel = value })
                        .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(channel == value, onClick = null)
                        Text(label, modifier = Modifier.padding(start = 12.dp))
                    }
                }
                Text(if (channel == "mock") AppStrings.marketplace_mock_payment_help else AppStrings.marketplace_scan_help, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ confirmPurchase = false; onEvent(MarketplaceEvent.Purchase(channel)) }) { Text(AppStrings.marketplace_confirm_purchase) } },
        dismissButton = { TextButton({ confirmPurchase = false }) { Text(AppStrings.ui_cancel) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MarketplaceScreenshots(
    images: List<ByteArray>,
    compact: Boolean,
    gutter: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
) {
    val carousel = rememberCarouselState { images.size }
    val scope = rememberCoroutineScope()
    val current = carousel.currentItem.coerceIn(images.indices)
    val dragDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) -1f else 1f
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = gutter), verticalAlignment = Alignment.CenterVertically) {
            MarketplaceSectionTitle(AppStrings.marketplace_screenshot, Modifier.weight(1f))
            if (images.size > 1) {
                IconButton(
                    onClick = { scope.launch { carousel.animateScrollToItem(current - 1) } },
                    enabled = current > 0,
                    modifier = Modifier.testTag("marketplace-screenshot-previous"),
                ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.marketplace_previous_screenshot) }
                Text("${current + 1} / ${images.size}", style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.testTag("marketplace-screenshot-position").semantics { liveRegion = LiveRegionMode.Polite })
                IconButton(
                    onClick = { scope.launch { carousel.animateScrollToItem(current + 1) } },
                    enabled = current < images.lastIndex,
                    modifier = Modifier.testTag("marketplace-screenshot-next"),
                ) { Icon(Icons.AutoMirrored.Filled.ArrowForward, AppStrings.marketplace_next_screenshot) }
            }
        }
        HorizontalCenteredHeroCarousel(
            state = carousel,
            contentPadding = PaddingValues(horizontal = gutter),
            itemSpacing = 16.dp,
            minSmallItemWidth = if (compact) 24.dp else 40.dp,
            maxSmallItemWidth = if (compact) 32.dp else 56.dp,
            modifier = Modifier.fillMaxWidth().height(height).testTag("marketplace-screenshots")
                .pointerInput(carousel, images.size, dragDirection) {
                    if (images.size < 2) return@pointerInput
                    // Pager 默认忽略鼠标拖动；触摸手势仍交给 Carousel 自身处理。
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                        val drag = awaitHorizontalPointerSlopOrCancellation(down.id, down.type) { change, overSlop ->
                            scope.launch(start = CoroutineStart.UNDISPATCHED) { carousel.stopScroll(MutatePriority.UserInput) }
                            carousel.dispatchRawDelta(overSlop * dragDirection)
                            change.consume()
                        }
                        if (drag != null) {
                            horizontalDrag(drag.id) { change ->
                                carousel.dispatchRawDelta(change.positionChange().x * dragDirection)
                                change.consume()
                            }
                            scope.launch { carousel.animateScrollToItem(carousel.currentItem) }
                        }
                    }
                }
                .pointerInput(carousel, images.size) {
                    if (images.size < 2) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type != PointerEventType.Scroll || event.changes.any { it.isConsumed }) continue
                            val delta = event.changes.fold(Offset.Zero) { sum, change -> sum + change.scrollDelta }
                            if (abs(delta.y) <= abs(delta.x)) continue
                            val target = (carousel.currentItem + if (delta.y > 0) 1 else -1).coerceIn(images.indices)
                            if (target != carousel.currentItem) {
                                event.changes.forEach { it.consume() }
                                scope.launch { carousel.animateScrollToItem(target) }
                            }
                        }
                    }
                },
        ) { index ->
            MarketplaceImage(images[index], AppStrings.marketplace_screenshot + " ${index + 1}",
                Modifier.fillMaxSize().maskClip(MaterialTheme.shapes.large)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(16.dp).testTag("marketplace-screenshot-$index"))
        }
    }
}

@Composable
private fun MarketplacePluginHeader(detail: MarketplaceDetail, logo: ByteArray?, onEvent: (MarketplaceEvent) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (logo != null) MarketplaceImage(logo, detail.name, Modifier.size(80.dp).clip(MaterialTheme.shapes.large))
            else MarketplaceCategorySymbol("", 80.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(detail.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                TextButton(
                    onClick = { onEvent(MarketplaceEvent.AuthorChanged(detail.authorId, detail.authorName)) },
                    enabled = detail.authorId.isNotBlank(),
                    modifier = Modifier.testTag("marketplace-author"),
                ) {
                    Text(detail.authorName.ifBlank { AppStrings.ui_plugin_author }, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (detail.shortDescription.isNotBlank()) Text(detail.shortDescription, style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Star, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(if (detail.allVersionRatingCount == 0L) AppStrings.marketplace_no_reviews
                else "${detail.allVersionRating} · ${AppStrings.ui_arg0_rating.format(arg0 = detail.allVersionRatingCount.toString())}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MarketplaceAcquireActions(
    state: MarketplaceUiState, busy: Boolean, onGet: () -> Unit, onEvent: (MarketplaceEvent) -> Unit, modifier: Modifier = Modifier,
) {
    val pack = state.pack ?: return
    val installed = state.installed[pack.pluginId]
    val newer = installed == null || isNewerPluginVersion(pack.version, installed)
    Column(modifier.testTag("marketplace-acquire"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (pack.priceMinor == 0L) AppStrings.ui_free else marketplacePrice(pack.priceMinor, pack.currency),
            style = MaterialTheme.typography.headlineSmall)
        Button(onGet, enabled = !busy && pack.canInstall && newer, modifier = Modifier.fillMaxWidth().testTag("marketplace-get")) {
            Icon(if (pack.priceMinor > 0 && !state.unlocked) Icons.Default.ShoppingBag else Icons.Default.Download,
                null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(when {
                state.stage in listOf(AcquisitionStage.AwaitingPayment, AcquisitionStage.Fulfilling) -> AppStrings.marketplace_restore
                pack.priceMinor > 0 && !state.unlocked && !state.signedIn -> AppStrings.marketplace_sign_in_purchase
                pack.priceMinor > 0 && !state.unlocked -> AppStrings.marketplace_buy
                installed != null -> AppStrings.marketplace_update
                else -> AppStrings.marketplace_get
            })
        }
        if (installed != null) Text(AppStrings.marketplace_installed_version + " " + installed,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!pack.canInstall) Text(AppStrings.marketplace_incompatible, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (!newer) Text(AppStrings.marketplace_up_to_date, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.signedIn) TextButton({ onEvent(MarketplaceEvent.Restore) }, enabled = !busy) { Text(AppStrings.marketplace_restore) }
    }
}

@Composable
private fun MarketplaceVersionInfo(state: MarketplaceUiState, busy: Boolean, onEvent: (MarketplaceEvent) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MarketplaceSectionTitle(AppStrings.ui_version_information)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.versions.forEach { version ->
                FilterChip(state.pack?.versionId == version.versionId, { onEvent(MarketplaceEvent.SelectVersion(version.versionId)) },
                    { Text(version.versionNumber) }, enabled = !busy)
            }
        }
        state.pack?.let { pack ->
            state.versions.firstOrNull { it.versionId == pack.versionId }?.changelog?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.widthIn(max = 840.dp))
            }
            Text(AppStrings.marketplace_supported_platforms, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                pack.platforms.forEach { platform ->
                    Text(when (platform) {
                        "android" -> "Android"; "ios" -> "iOS"; "windows" -> "Windows"; "mac" -> "macOS"
                        "linux" -> "Linux"; "js" -> "JavaScript"; "wasm" -> "WebAssembly"; else -> platform
                    }, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (pack.minHostVersion.isNotBlank() || pack.maxHostVersion.isNotBlank()) {
                Text(AppStrings.marketplace_host_versions + ": " + pack.minHostVersion + " – " + pack.maxHostVersion,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (pack.permissions.isNotEmpty()) Text(AppStrings.marketplace_permissions + ": " + pack.permissions.joinToString(", ", transform = ::marketplacePermissionLabel),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionContainer { Text(pack.pluginId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun MarketplaceAcquisitionStatus(state: MarketplaceUiState, busy: Boolean, onEvent: (MarketplaceEvent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        when (state.stage) {
            AcquisitionStage.Ordering -> Text(AppStrings.marketplace_ordering)
            AcquisitionStage.AwaitingPayment -> {
                Text(AppStrings.marketplace_awaiting_payment)
                state.payment?.let { payment ->
                    Text(marketplacePrice(payment.amountMinor, payment.currency), style = MaterialTheme.typography.titleMedium)
                    when {
                        payment.channel == "mock" && payment.action.type == "simulation" -> Text(AppStrings.marketplace_mock_payment_help)
                        payment.channel in listOf("wechat", "alipay") && payment.action.type == "qr_code" && payment.action.value.isNotBlank() -> {
                            Text(if (payment.channel == "wechat") AppStrings.marketplace_wechat else AppStrings.marketplace_alipay)
                            MarketplaceQR(payment.action.value)
                            Text(AppStrings.marketplace_scan_help, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            AcquisitionStage.Fulfilling -> {
                if (state.payment?.channel == "mock") Text(AppStrings.marketplace_mock_payment_help)
                Text(AppStrings.marketplace_fulfilling)
            }
            AcquisitionStage.Ready -> Text(AppStrings.marketplace_ready)
            AcquisitionStage.Downloading, AcquisitionStage.Installing -> {
                Text(if (state.stage == AcquisitionStage.Installing) AppStrings.marketplace_installing else AppStrings.marketplace_downloading)
                LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            }
            else -> Unit
        }
        if (busy || state.stage in listOf(AcquisitionStage.AwaitingPayment, AcquisitionStage.Fulfilling)) {
            TextButton({ onEvent(MarketplaceEvent.Cancel) }) {
                Text(if (state.stage in listOf(AcquisitionStage.AwaitingPayment, AcquisitionStage.Fulfilling)) AppStrings.marketplace_stop_waiting else AppStrings.ui_cancel)
            }
        }
    }
}

@Composable
private fun MarketplaceSectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = modifier.semantics { heading() })
}
