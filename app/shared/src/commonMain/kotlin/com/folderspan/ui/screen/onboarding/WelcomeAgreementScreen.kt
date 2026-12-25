package com.folderspan.ui.screen.onboarding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.openUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.utils.SettingsUtils
import io.github.skeptick.libres.LibresSettings
import strings.AppStrings

@Composable
internal fun softwareDocumentOpener(
    open: (String) -> Unit = { openUrl(it) },
): (WelcomeAgreementDocumentType) -> Unit {
    val scope = rememberCoroutineScope()
    val browserDispatcher = remember {
        if (PlatformType == DeviceType.JVM) Dispatchers.Default.limitedParallelism(1) else null
    }
    var failedUrl by remember { mutableStateOf<String?>(null) }
    failedUrl?.let { url ->
        AlertDialog(
            onDismissRequest = { failedUrl = null },
            title = { Text(AppStrings.software_browser_error) },
            text = { SelectionContainer { Text(url) } },
            confirmButton = {
                TextButton(onClick = { failedUrl = null }) { Text(AppStrings.ui_got_it) }
            },
        )
    }
    return { document ->
        val url = document.url(LibresSettings.languageCode)
        // Keep Web clicks synchronous. Desktop browser calls can block the UI thread.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (browserDispatcher == null) open(url)
                else withContext(browserDispatcher) { open(url) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failedUrl = url
            }
        }
    }
}

class WelcomeAgreementScreen(
    private val onAccepted: () -> Unit,
    private val onLocalContinue: () -> Unit,
) : AppScreenRoute {
    @Composable
    override fun Content() {
        var agreementAccepted by rememberSaveable { mutableStateOf(false) }
        val openDocument = softwareDocumentOpener()

        AppScaffold { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val layout = resolveWelcomeAgreementContentLayout(maxWidth, maxHeight)
                // 矮窗让操作区随内容滚动，避免底栏占满视口。
                val short = maxHeight < 480.dp
                Column(
                    if (short) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()
                ) {
                    WelcomeAgreementContent(
                        layout = layout,
                        onDocumentRequested = openDocument,
                        modifier = if (short) Modifier.fillMaxWidth() else Modifier.weight(1f),
                        scrollable = !short,
                    )
                    WelcomeAgreementBottomBar(
                        agreementAccepted = agreementAccepted,
                        onAgreementAcceptedChange = { item -> agreementAccepted = item },
                        onDocumentRequested = openDocument,
                        onLocalContinue = onLocalContinue,
                        onContinue = {
                            if (canContinueWelcomeAgreement(agreementAccepted)) {
                                SettingsUtils.setWelcomeAgreementAccepted(true)
                                onAccepted()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
internal fun WelcomeAgreementContent(
    layout: WelcomeAgreementContentLayout,
    onDocumentRequested: (WelcomeAgreementDocumentType) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
) {
    val wide = layout == WelcomeAgreementContentLayout.Row
    val inset = if (wide) 32.dp else 16.dp
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(start = inset, end = inset, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(
            24.dp,
            if (welcomeAgreementContentPlacement(layout) == WelcomeAgreementContentPlacement.Center) {
                Alignment.CenterVertically
            } else {
                Alignment.Top
            },
        ),
    ) {
        if (wide) {
            Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    WelcomeAgreementHero(wide, Modifier.fillMaxWidth())
                    WelcomeAgreementPolicySummary()
                }
                WelcomeAgreementDetails(onDocumentRequested, Modifier.weight(1.1f))
            }
        } else {
            WelcomeAgreementHero(wide, Modifier.fillMaxWidth())
            WelcomeAgreementDetails(onDocumentRequested, Modifier.fillMaxWidth())
            WelcomeAgreementPolicySummary()
        }
    }
}

@Composable
private fun WelcomeAgreementHero(
    wide: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FolderTransferArtwork(Modifier.fillMaxWidth().height(if (wide) 196.dp else 112.dp))
        Text(
            text = welcomeAgreementTitle(),
            style = if (wide) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = welcomeAgreementSubtitle(),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun WelcomeAgreementPolicySummary(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = AppStrings.ui_please_confirm_before_starting,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        listOf(
            AppStrings.ui_file_access_only_used_browsing_management_transfer_operations_initiated,
            AppStrings.ui_lan_discovery_device_connection_only_used_when_required_software,
            AppStrings.ui_default_application_will_not_actively_upload_local_files
        ).forEach { item ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = item,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun WelcomeAgreementDetails(
    onDocumentRequested: (WelcomeAgreementDocumentType) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (PlatformType == DeviceType.JS) {
            Text(AppStrings.welcome_web_execution_notice, style = MaterialTheme.typography.bodyMedium)
        }
        val features = welcomeAgreementFeatures
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
        ) {
            Column {
                features.forEachIndexed { index, feature ->
                    if (index > 0) {
                        HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                    WelcomeFeatureRow(feature)
                }
            }
        }
        TextButton(
            onClick = { onDocumentRequested(WelcomeAgreementDocumentType.PrivacyPolicy) },
            contentPadding = PaddingValues(horizontal = 0.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(AppStrings.ui_see_how_these_features_covered_privacy_policy)
        }
    }
}

@Composable
private fun WelcomeFeatureRow(feature: WelcomeAgreementFeature) {
    val colors = MaterialTheme.colorScheme
    val available = !feature.requiresSoftwareConsent
    Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = if (available) colors.secondaryContainer else colors.surfaceContainer,
            contentColor = if (available) colors.onSecondaryContainer else colors.onSurfaceVariant,
        ) {
            Icon(feature.icon, null, Modifier.padding(9.dp).size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(feature.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (available) AppStrings.welcome_feature_available else AppStrings.welcome_feature_requires_consent,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (available) colors.tertiary else colors.onSurfaceVariant,
                )
            }
            Text(feature.description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun WelcomeAgreementBottomBar(
    agreementAccepted: Boolean,
    onAgreementAcceptedChange: (Boolean) -> Unit,
    onDocumentRequested: (WelcomeAgreementDocumentType) -> Unit,
    onContinue: () -> Unit,
    onLocalContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerLowest
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val useRow = maxWidth >= 960.dp
            if (useRow) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AgreementConsent(
                        agreementAccepted = agreementAccepted,
                        onAgreementAcceptedChange = onAgreementAcceptedChange,
                        onDocumentRequested = onDocumentRequested,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = onLocalContinue) {
                        Text(AppStrings.welcome_local_continue)
                    }
                    Button(
                        onClick = onContinue,
                        enabled = canContinueWelcomeAgreement(agreementAccepted)
                    ) {
                        Text(AppStrings.welcome_agree_unlock)
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AgreementConsent(
                        agreementAccepted = agreementAccepted,
                        onAgreementAcceptedChange = onAgreementAcceptedChange,
                        onDocumentRequested = onDocumentRequested,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FilledTonalButton(onClick = onLocalContinue, modifier = Modifier.fillMaxWidth()) {
                        Text(AppStrings.welcome_local_continue)
                    }
                    Button(
                        onClick = onContinue,
                        enabled = canContinueWelcomeAgreement(agreementAccepted),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(AppStrings.welcome_agree_unlock, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AgreementConsent(
    agreementAccepted: Boolean,
    onAgreementAcceptedChange: (Boolean) -> Unit,
    onDocumentRequested: (WelcomeAgreementDocumentType) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .clickable { onAgreementAcceptedChange(!agreementAccepted) }
            .padding(end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = agreementAccepted,
            onCheckedChange = onAgreementAcceptedChange
        )
        Column {
            Text(
                text = AppStrings.software_consent_version.format(arg0 = SettingsUtils.SOFTWARE_AGREEMENT_VERSION),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = AppStrings.ui_i_have_read_agree,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { onDocumentRequested(WelcomeAgreementDocumentType.UserAgreement) },
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(horizontal = 0.dp)
                ) {
                    Text(AppStrings.ui_user_agreement, textAlign = TextAlign.Center)
                }
                Text(
                    text = AppStrings.ui_conjunction_and,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = { onDocumentRequested(WelcomeAgreementDocumentType.PrivacyPolicy) },
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = PaddingValues(horizontal = 0.dp)
                ) {
                    Text(AppStrings.ui_privacy_policy, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
