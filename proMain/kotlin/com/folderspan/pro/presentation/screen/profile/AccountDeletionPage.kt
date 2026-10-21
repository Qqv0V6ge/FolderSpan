package com.folderspan.pro.presentation.screen.profile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.domain.model.AccountDeletionState
import com.folderspan.pro.domain.model.AccountDeletionEligibility
import com.folderspan.pro.domain.model.ACCOUNT_DELETION_CONTRACT
import com.folderspan.pro.domain.model.AccountManagementSection
import com.folderspan.pro.domain.model.AccountDeletionBlocker
import com.folderspan.pro.domain.model.AccountPhase
import com.folderspan.pro.domain.model.validDeletionPassword
import com.folderspan.pro.domain.usecase.AccountDeletionController
import com.folderspan.pro.domain.usecase.AccountDeletionUiState
import com.folderspan.ui.components.pagestate.*
import com.folderspan.utils.WindowSizeClass
import com.folderspan.utils.calculateWindowSizeClass
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import strings.AppStrings
import kotlin.time.Instant

@Composable
fun AccountDeletionRoute(
    controller: AccountDeletionController,
    onBack: () -> Unit,
    onViewTickets: () -> Unit,
    onManage: (AccountManagementSection) -> Unit,
) {
    val viewModel = viewModel { AccountDeletionViewModel(controller) }
    val state by viewModel.state.collectAsState()
    val session by SessionManager.session.collectAsState()
    LifecycleStartEffect(viewModel, session?.userUuid) {
        viewModel.start()
        onStopOrDispose { viewModel.stop() }
    }
    key(session?.userUuid, SessionManager.generation) {
        val visibleState = if (state.identity?.userUuid == session?.userUuid) state else AccountDeletionUiState()
        AccountDeletionPage(visibleState, onBack, viewModel::start, viewModel::apply, viewModel::withdraw,
            viewModel::stop, onViewTickets, onManage)
    }
}

internal fun accountDeletionTwoPanes(width: WindowSizeClass): Boolean = width != WindowSizeClass.Compact

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountDeletionPage(
    state: AccountDeletionUiState,
    onBack: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onApply: (String, Boolean) -> Unit = { _, _ -> },
    onWithdraw: () -> Unit = {},
    onCancelWait: () -> Unit = {},
    onViewTickets: () -> Unit = {},
    onManage: (AccountManagementSection) -> Unit = {},
    modifier: Modifier = Modifier,
    separatingPaneGap: Dp = 0.dp,
) {
    var password by remember(state.identity) { mutableStateOf("") }
    var confirmed by remember(state.identity) { mutableStateOf(false) }
    var applyDialog by remember(state.identity) { mutableStateOf(false) }
    var withdrawDialog by remember(state.identity) { mutableStateOf(false) }
    var displayTimeZone by remember { mutableStateOf(TimeZone.currentSystemDefault()) }
    val clearForm = { password = ""; confirmed = false }
    LifecycleStartEffect(state.identity) {
        displayTimeZone = TimeZone.currentSystemDefault()
        onStopOrDispose { clearForm(); withdrawDialog = false; applyDialog = false }
    }
    LaunchedEffect(state.busy) { if (state.busy) clearForm() }
    Scaffold(modifier.fillMaxSize(), topBar = {
        TopAppBar(title = { Text(AppStrings.ui_account_deletion_title) }, navigationIcon = {
            IconButton(onClick = { clearForm(); onBack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, AppStrings.ui_return)
            }
        })
    }) { padding ->
        val pageState = resolvePageViewState(
            isLoading = state.current == null && state.errorKey == null,
            errorState = if (state.current == null && state.errorKey != null) PageErrorState(PageErrorType.General, deletionErrorText(state.errorKey)) else null,
        )
        PageStateLayout(pageState, Modifier.fillMaxSize().padding(padding).imePadding(), onRetry = onRefresh) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val twoPanes = accountDeletionTwoPanes(calculateWindowSizeClass(maxWidth, maxHeight))
                val info: @Composable () -> Unit = { AccountDeletionInformation(state, displayTimeZone, onViewTickets, onManage) }
                val form: @Composable () -> Unit = {
                    AccountDeletionActions(state, password, confirmed, { password = it }, { confirmed = it },
                        onRefresh, { applyDialog = true },
                        { withdrawDialog = true }, { clearForm(); onCancelWait() })
                }
                if (twoPanes) {
                    Row(Modifier.fillMaxSize()) {
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) { info() }
                        if (separatingPaneGap > 0.dp) Spacer(Modifier.width(separatingPaneGap)) else VerticalDivider()
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) { form() }
                    }
                } else {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        info(); form()
                    }
                }
            }
        }
    }
    if (applyDialog) AlertDialog(
        onDismissRequest = { applyDialog = false; clearForm() },
        title = { Text(AppStrings.ui_account_deletion_apply) },
        text = { Text(AppStrings.ui_account_deletion_consequences) },
        confirmButton = { TextButton(onClick = {
            val input = password
            applyDialog = false
            clearForm()
            onApply(input, true)
        }, enabled = state.canApply && confirmed && validDeletionPassword(password)) { Text(AppStrings.ui_account_deletion_apply) } },
        dismissButton = { TextButton(onClick = { applyDialog = false; clearForm() }) { Text(AppStrings.ui_cancel) } },
    )
    if (withdrawDialog) AlertDialog(
        onDismissRequest = { withdrawDialog = false },
        title = { Text(AppStrings.ui_account_deletion_withdraw) },
        text = { Text(AppStrings.ui_account_deletion_withdraw_confirm) },
        confirmButton = { TextButton(onClick = { withdrawDialog = false; onWithdraw() }) { Text(AppStrings.ui_account_deletion_withdraw) } },
        dismissButton = { TextButton(onClick = { withdrawDialog = false }) { Text(AppStrings.ui_cancel) } },
    )
}

@Composable
private fun AccountDeletionInformation(state: AccountDeletionUiState, timeZone: TimeZone, onViewTickets: () -> Unit, onManage: (AccountManagementSection) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(deletionPhaseText(state), Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleMedium)
        Text(AppStrings.ui_account_deletion_intro)
        Text(AppStrings.ui_account_deletion_consequences)
        state.current?.requestId?.let { reference -> Text(AppStrings.ui_account_deletion_reference + "\n" + reference) }
        state.current?.acceptedAt?.let { time -> Text(AppStrings.ui_account_deletion_accepted + "\n" + localDeletionTime(time, timeZone)) }
        state.current?.coolingOffEndsAt?.let { time -> Text(AppStrings.ui_account_deletion_deadline + "\n" + localDeletionTime(time, timeZone)) }
        if (state.current?.phase == AccountPhase.Active && state.current.status != null) Text(AppStrings.ui_account_deletion_history)
        Text(AppStrings.ui_account_deletion_conditions, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        val blockers = (state.eligibility?.blockers.orEmpty() + state.current?.blockers.orEmpty()).distinctBy { it.ruleId to it.messageKey }
        blockers.forEach { blocker ->
            Text(deletionBlockerText(blocker))
            when {
                blocker.ruleId.startsWith("plugin.") -> TextButton(onClick = { onManage(if (blocker.ruleId == "plugin.earnings-settled") AccountManagementSection.Earnings else AccountManagementSection.Publications) }) { Text(AppStrings.ui_account_deletion_manage_plugins) }
                blocker.ruleId.startsWith("order.") || blocker.ruleId.startsWith("payment.") -> TextButton(onClick = { onManage(AccountManagementSection.Orders) }) { Text(AppStrings.ui_account_deletion_view_orders) }
                blocker.ruleId.startsWith("report.") -> TextButton(onClick = onViewTickets) { Text(AppStrings.ui_account_deletion_view_tickets) }
            }
        }
        if (state.eligibility?.canApply == true && blockers.isEmpty()) Text(AppStrings.ui_account_deletion_ready)
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun AccountDeletionActions(
    state: AccountDeletionUiState,
    password: String,
    confirmed: Boolean,
    onPassword: (String) -> Unit,
    onConfirmed: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onApply: () -> Unit,
    onWithdraw: () -> Unit,
    onCancelWait: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.errorKey != null || state.unknownResult || !state.recoveryAvailable) {
            Text(if (!state.recoveryAvailable) AppStrings.ui_account_deletion_recovery_failed else if (state.errorKey != null) deletionErrorText(state.errorKey) else AppStrings.ui_account_deletion_unknown,
                Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error)
        }
        OutlinedButton(onClick = onRefresh, enabled = !state.busy) { Text(AppStrings.ui_account_deletion_refresh) }
        if (state.current?.phase == AccountPhase.Active && !state.expired) {
            OutlinedTextField(password, onPassword, Modifier.fillMaxWidth(), enabled = !state.busy,
                label = { Text(AppStrings.ui_account_deletion_password) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                isError = password.isNotEmpty() && !validDeletionPassword(password),
                supportingText = { Text(AppStrings.ui_account_deletion_password_limit) })
            Row(Modifier.fillMaxWidth().toggleable(confirmed, enabled = !state.busy, role = Role.Checkbox, onValueChange = onConfirmed).padding(vertical = 8.dp)) {
                Checkbox(confirmed, onCheckedChange = null, enabled = !state.busy)
                Text(AppStrings.ui_account_deletion_confirmation, Modifier.weight(1f).padding(start = 8.dp))
            }
            Button(onClick = onApply, enabled = state.canApply && confirmed && validDeletionPassword(password),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError)) { Text(AppStrings.ui_account_deletion_apply) }
        }
        if (state.current?.phase in setOf(AccountPhase.CoolingOff, AccountPhase.Withdrawing) && state.current?.deadline != null && !state.expired) {
            Button(onClick = onWithdraw, enabled = !state.busy && state.recoveryAvailable) { Text(AppStrings.ui_account_deletion_withdraw) }
        }
        if (state.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite })
            TextButton(onClick = onCancelWait) { Text(AppStrings.ui_account_deletion_cancel_wait) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

internal fun deletionBlockerText(blocker: AccountDeletionBlocker): String = when {
    blocker.messageKey == "user.account_deletion.disabled" -> AppStrings.ui_account_deletion_disabled
    blocker.ruleId == "plugin.publication-off" && blocker.messageKey == "user.account_deletion.rule.plugin.publication-off" -> AppStrings.ui_account_deletion_block_plugins
    blocker.ruleId == "plugin.earnings-settled" && blocker.messageKey == "user.account_deletion.rule.plugin.earnings-settled" -> AppStrings.ui_account_deletion_block_earnings
    (blocker.ruleId == "order.inflight" || blocker.ruleId == "payment.inflight") && blocker.messageKey == "user.account_deletion.rule." + blocker.ruleId -> AppStrings.ui_account_deletion_block_orders
    blocker.ruleId == "report.case-disposition" && blocker.messageKey == "user.account_deletion.rule.report.case-disposition" -> AppStrings.ui_account_deletion_block_tickets
    else -> AppStrings.ui_account_deletion_unknown_blocker
}

internal fun deletionErrorText(key: String): String = when (key) {
    "user.account_deletion.identity_failed" -> AppStrings.ui_account_deletion_identity_failed
    "user.account_deletion.disabled" -> AppStrings.ui_account_deletion_disabled
    "user.account_deletion.restricted" -> AppStrings.ui_account_deletion_restricted
    "user.account_deletion.expired" -> AppStrings.ui_account_deletion_expired
    "user.account_deletion.unconfirmed", "user.account_deletion.conflict" -> AppStrings.ui_account_deletion_unknown
    else -> AppStrings.ui_account_deletion_unavailable
}

internal fun deletionPhaseText(state: AccountDeletionUiState): String = when {
    state.expired && state.current?.phase != AccountPhase.Deleted -> AppStrings.ui_account_deletion_expired
    else -> when (state.current?.phase) {
        AccountPhase.Active -> AppStrings.ui_account_deletion_active
        AccountPhase.Preparing -> AppStrings.ui_account_deletion_preparing
        AccountPhase.CoolingOff -> AppStrings.ui_account_deletion_cooling
        AccountPhase.Withdrawing -> AppStrings.ui_account_deletion_withdrawing
        AccountPhase.PendingDeletion, AccountPhase.Deleting -> AppStrings.ui_account_deletion_expired
        AccountPhase.Deleted -> AppStrings.ui_account_deletion_deleted
        null -> AppStrings.ui_account_deletion_unavailable
    }
}

internal fun localDeletionTime(value: String, timeZone: TimeZone = TimeZone.currentSystemDefault()): String = runCatching {
    Instant.parse(value).toLocalDateTime(timeZone).toString().replace('T', ' ')
}.getOrDefault(AppStrings.ui_account_deletion_unavailable)

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun AccountDeletionPreview() {
    MaterialTheme {
        AccountDeletionPage(AccountDeletionUiState(
            current = AccountDeletionState(AccountPhase.Active, 0, ACCOUNT_DELETION_CONTRACT, "a".repeat(64), emptyList()),
            currentConfirmed = true,
            eligibility = AccountDeletionEligibility(false, ACCOUNT_DELETION_CONTRACT, "a".repeat(64),
                listOf(AccountDeletionBlocker("user.lifecycle", "user.account_deletion.disabled", ""))),
        ))
    }
}
