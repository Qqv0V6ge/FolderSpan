package com.folderspan.pro.presentation.screen.account

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.tooling.preview.Preview
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.domain.repository.AccountManagementRepository
import com.folderspan.pro.domain.repository.UserRepository
import com.folderspan.pro.domain.usecase.AccountDeletionController
import com.folderspan.pro.domain.usecase.currentAccountIdentity
import com.folderspan.ui.components.pagestate.*
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import strings.AppStrings

@Composable
fun AccountManagementRoute(
    repository: AccountManagementRepository,
    userRepository: UserRepository,
    lifecycle: AccountDeletionController,
    section: AccountManagementSection,
    onBack: () -> Unit,
    onSupport: () -> Unit,
) {
    val session by SessionManager.session.collectAsState()
    val identity = currentAccountIdentity(lifecycle.origin)
    val viewModel = viewModel(key = "account-management:$identity:$section") { AccountManagementViewModel(repository, userRepository, lifecycle, section) }
    val state by viewModel.state.collectAsState()
    val access by lifecycle.access.state.collectAsState()
    LifecycleStartEffect(viewModel, session?.userUuid) {
        viewModel.refresh()
        onStopOrDispose { viewModel.stop() }
    }
    key(identity) { AccountManagementPage(state, canWrite = access.identity == identity && access.canWrite, onBack = onBack,
        onSection = { viewModel.refresh(it, 1) }, onPage = { viewModel.refresh(page = it) }, onRefresh = { viewModel.refresh() },
        onSelect = viewModel::select, onUnpublish = viewModel::unpublish, onSupport = onSupport) }
}

private data class ManagementRow(val id: String, val title: String, val subtitle: String)
private fun AccountManagementUiState.rows(): List<ManagementRow> = when (section) {
    AccountManagementSection.Publications -> data.publications.map { ManagementRow(it.pluginId, it.name, it.version) }
    AccountManagementSection.Earnings -> data.earnings.map { ManagementRow(it.earningId, it.sourceOrderId.ifBlank { it.earningId }, accountStatus(it.state)) }
    AccountManagementSection.Settlements -> data.settlements.map { ManagementRow(it.settlementId, accountMoney(it.amountMinor, it.currency), it.createdAt) }
    AccountManagementSection.Orders -> data.orders.map { ManagementRow(it.orderNo, it.title, accountStatus(it.status)) }
}

internal fun accountManagementTwoPanes(width: WindowSizeClass): Boolean = width != WindowSizeClass.Compact

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountManagementPage(
    state: AccountManagementUiState,
    canWrite: Boolean,
    onBack: () -> Unit = {},
    onSection: (AccountManagementSection) -> Unit = {},
    onPage: (Int) -> Unit = {},
    onRefresh: () -> Unit = {},
    onSelect: (String?) -> Unit = {},
    onUnpublish: (AccountPublication) -> Unit = {},
    onSupport: () -> Unit = {},
    modifier: Modifier = Modifier,
    separatingPaneGap: Dp = 0.dp,
) {
    var confirm by remember(state.section, state.page) { mutableStateOf<AccountPublication?>(null) }
    val rows = state.rows()
    BoxWithConstraints(modifier.fillMaxSize()) {
        val twoPanes = accountManagementTwoPanes(calculateWindowSizeClass(maxWidth, maxHeight))
        Scaffold(Modifier.fillMaxSize(), topBar = {
            TopAppBar(title = { Text(sectionText(state.section)) }, navigationIcon = {
                IconButton(onClick = { if (!twoPanes && state.selected != null) onSelect(null) else onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.ui_return) }
            }, actions = { TextButton(onClick = onRefresh, enabled = !state.loading && !state.submitting) { Text(AppStrings.ui_reload) } })
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                SecondaryScrollableTabRow(selectedTabIndex = state.section.ordinal) {
                    AccountManagementSection.entries.forEach { section -> Tab(state.section == section, onClick = { onSection(section) }, enabled = !state.submitting, text = { Text(sectionText(section)) }) }
                }
                state.error?.let { PageRefreshErrorBanner(it, onRefresh) }
                state.notice?.let { Text(it, Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
                if (state.submitting) LinearProgressIndicator(Modifier.fillMaxWidth())
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val twoPanes = accountManagementTwoPanes(calculateWindowSizeClass(maxWidth, maxHeight))
                    val listWidth = if (maxWidth < 840.dp) 240.dp else 320.dp
                    val detail: @Composable () -> Unit = {
                        AccountManagementDetails(state, canWrite, { confirm = it }, onSupport,
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp))
                    }
                    val list: @Composable (Modifier) -> Unit = { listModifier ->
                        Column(listModifier) {
                            PageStateLayout(resolvePageViewState(isLoading = state.loading && rows.isEmpty(),
                                errorState = state.error?.takeIf { rows.isEmpty() }?.let { PageErrorState(PageErrorType.General, it) },
                                isEmpty = rows.isEmpty() && (twoPanes || state.data.summary == null)), Modifier.weight(1f).fillMaxWidth(), onRetry = onRefresh) {
                                LazyColumn(Modifier.fillMaxSize()) {
                                    if (!twoPanes && state.section == AccountManagementSection.Earnings) item("summary") {
                                        EarningsSummary(state.data.summary, onSupport, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                                    }
                                    items(rows, key = { it.id }) { row ->
                                        TextButton(onClick = { onSelect(row.id) }, modifier = Modifier.fillMaxWidth().semantics { selected = state.selected == row.id }) {
                                            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                                                Text(row.title, style = MaterialTheme.typography.titleMedium)
                                                Text(row.subtitle, style = MaterialTheme.typography.bodyMedium)
                                            }
                                        }
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { onPage(state.page - 1) }, enabled = state.page > 1 && !state.loading && !state.submitting) { Text(AppStrings.ui_previous_page) }
                                Text(state.page.toString(), Modifier.padding(vertical = 12.dp))
                                TextButton(onClick = { onPage(state.page + 1) }, enabled = state.page.toLong() * 20 < state.data.total && !state.loading && !state.submitting) { Text(AppStrings.ui_next_page) }
                            }
                        }
                    }
                    if (twoPanes) Row(Modifier.fillMaxSize()) {
                        list(Modifier.width(listWidth).fillMaxHeight())
                        if (separatingPaneGap > 0.dp) Spacer(Modifier.width(separatingPaneGap)) else VerticalDivider()
                        Box(Modifier.weight(1f).fillMaxHeight()) { detail() }
                    } else if (state.selected != null) Column(Modifier.fillMaxSize()) {
                        TextButton(onClick = { onSelect(null) }) { Text(AppStrings.ui_return) }
                        Box(Modifier.weight(1f).fillMaxWidth()) { detail() }
                    } else Column(Modifier.fillMaxSize()) {
                        list(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
    confirm?.let { publication ->
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(AppStrings.ui_account_management_unpublish) },
            text = { Text(publication.name + "\n\n" + AppStrings.ui_account_management_unpublish_help) },
            confirmButton = { TextButton(onClick = { confirm = null; onUnpublish(publication) }, enabled = canWrite && !state.submitting) { Text(AppStrings.ui_account_management_unpublish) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(AppStrings.ui_cancel) } })
    }
}

@Composable
private fun AccountManagementDetails(state: AccountManagementUiState, canWrite: Boolean, onUnpublish: (AccountPublication) -> Unit, onSupport: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        when (state.section) {
            AccountManagementSection.Publications -> state.data.publications.firstOrNull { it.pluginId == state.selected }?.let { publication ->
                Text(publication.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Text(publication.version)
                Text(if (!publication.listingKnown) AppStrings.ui_account_management_listing_unknown else if (publication.listed) AppStrings.ui_account_management_listed else AppStrings.ui_account_management_unlisted)
                Text(AppStrings.ui_account_management_unpublish_help)
                Button(onClick = { onUnpublish(publication) }, enabled = canWrite && !state.loading && !state.submitting && publication.listingKnown && publication.listed && publication.publishedSnapshotId != null) { Text(AppStrings.ui_account_management_unpublish) }
            }
            AccountManagementSection.Earnings -> {
                EarningsSummary(state.data.summary, onSupport)
                state.data.earnings.firstOrNull { it.earningId == state.selected }?.let { earning ->
                    DetailValue(AppStrings.ui_account_management_reference, earning.earningId)
                    DetailValue(AppStrings.ui_account_management_order, earning.sourceOrderId)
                    if (earning.originalEarningId.isNotBlank()) DetailValue(AppStrings.ui_account_management_original, earning.originalEarningId)
                    if (earning.settlementId.isNotBlank()) DetailValue(AppStrings.ui_account_management_settlements, earning.settlementId)
                    DetailValue(AppStrings.ui_account_management_gross, accountMoney(earning.grossMinor, earning.currency))
                    DetailValue(AppStrings.ui_account_management_fees, accountMoney(earning.feeMinor, earning.currency))
                    DetailValue(AppStrings.ui_account_management_net, accountMoney(earning.netMinor, earning.currency))
                    Text(accountStatus(earning.state))
                    Text(earning.createdAt)
                    if (earning.reason.isNotBlank()) Text(earning.reason)
                }
            }
            AccountManagementSection.Settlements -> {
                Text(AppStrings.ui_account_management_settlement_help)
                state.data.settlements.firstOrNull { it.settlementId == state.selected }?.let { settlement ->
                    DetailValue(AppStrings.ui_account_management_reference, settlement.settlementId)
                    DetailValue(AppStrings.ui_account_management_amount, accountMoney(settlement.amountMinor, settlement.currency))
                    DetailValue(AppStrings.ui_account_management_external_reference, settlement.externalReference)
                    DetailValue(AppStrings.ui_account_management_paid_at, Instant.fromEpochSeconds(settlement.paidAt).toLocalDateTime(TimeZone.currentSystemDefault()).toString().replace('T', ' '))
                    Text(settlement.createdAt)
                    Text(settlement.earningIds.joinToString("\n"))
                    if (settlement.reason.isNotBlank()) Text(settlement.reason)
                }
                TextButton(onClick = onSupport) { Text(AppStrings.ui_account_management_support) }
            }
            AccountManagementSection.Orders -> state.data.orders.firstOrNull { it.orderNo == state.selected }?.let { order ->
                Text(order.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                DetailValue(AppStrings.ui_account_management_order, order.orderNo)
                DetailValue(AppStrings.ui_account_management_amount, accountMoney(order.amountMinor, order.currency))
                Text(accountStatus(order.status))
                Text(order.createdAt)
                Text(AppStrings.ui_account_management_order_help)
                TextButton(onClick = onSupport) { Text(AppStrings.ui_account_management_support) }
            }
        }
        if (state.selected == null && state.section in setOf(AccountManagementSection.Publications, AccountManagementSection.Orders)) Text(AppStrings.ui_account_management_select)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun EarningsSummary(summary: AccountEarningsSummary?, onSupport: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(AppStrings.ui_account_management_accounting_help)
        summary?.let {
            DetailValue(AppStrings.ui_account_management_gross, accountMoney(it.grossMinor, it.currency))
            DetailValue(AppStrings.ui_account_management_fees, accountMoney(it.feeMinor, it.currency))
            DetailValue(AppStrings.ui_account_management_payable, accountMoney(it.payableMinor, it.currency))
            DetailValue(AppStrings.ui_account_management_settled, accountMoney(it.settledMinor, it.currency))
            DetailValue(AppStrings.ui_account_management_pending_count, it.pendingAccountingCount.toString())
            Text(if (it.settlementCycle.isBlank() || it.settlementCycle in setOf("unconfigured", "not_configured", "pending", "待配置")) AppStrings.ui_account_management_cycle_unknown else it.settlementCycle)
        }
        TextButton(onClick = onSupport) { Text(AppStrings.ui_account_management_support) }
    }
}

@Composable private fun DetailValue(label: String, value: String) { Text("$label\n$value") }
private fun accountMoney(value: Long?, currency: String) = formatAccountAmount(value, currency, AppStrings.ui_account_management_unaccounted)
internal fun sectionText(section: AccountManagementSection): String = when (section) {
    AccountManagementSection.Publications -> AppStrings.ui_account_management_plugins
    AccountManagementSection.Earnings -> AppStrings.ui_account_management_earnings
    AccountManagementSection.Settlements -> AppStrings.ui_account_management_settlements
    AccountManagementSection.Orders -> AppStrings.ui_account_deletion_view_orders
}
private fun accountStatus(value: String): String = when (value) {
    "pending_accounting" -> AppStrings.ui_account_management_unaccounted
    "payable" -> AppStrings.ui_account_management_payable
    "settled" -> AppStrings.ui_account_management_settled
    "pending", "created", "unpaid" -> AppStrings.ui_account_management_pending
    "paid", "succeeded" -> AppStrings.ui_account_management_paid
    "completed", "fulfilled" -> AppStrings.ui_account_management_completed
    "paying", "processing", "fulfilling" -> AppStrings.ui_account_management_processing
    "failed" -> AppStrings.ui_account_management_failed
    "closed", "cancelled" -> AppStrings.ui_account_management_closed
    else -> AppStrings.ui_account_management_status_unknown
}

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun AccountManagementPreview() {
    MaterialTheme { AccountManagementPage(AccountManagementUiState(section = AccountManagementSection.Orders, loading = false,
        data = AccountManagementData(orders = listOf(AccountOrder("example", "Example plugin", "CNY", 1234, "paid", "2026-10-20", "2026-10-20")), total = 1)), canWrite = false) }
}
