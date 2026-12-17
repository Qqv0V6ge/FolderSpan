package com.folderspan.ui.screen.onboarding

import com.folderspan.data.main.device.DeviceType
import com.folderspan.PlatformType
import strings.AppStrings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.folderspan.composeapp.generated.resources.Res
import androidx.compose.foundation.text.selection.SelectionContainer
import com.folderspan.openUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.skeptick.libres.LibresSettings
import com.folderspan.ui.components.scaffold.AppScaffold
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.utils.SettingsUtils
import com.seiko.imageloader.model.ImageRequest
import com.seiko.imageloader.rememberImagePainter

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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                BoxWithConstraints(
                    modifier = Modifier.weight(1f)
                ) {
                    val contentLayout = resolveWelcomeAgreementContentLayout(
                        width = maxWidth,
                        height = maxHeight
                    )
                    WelcomeAgreementContent(
                        layout = contentLayout,
                        onDocumentRequested = openDocument,
                        modifier = Modifier.fillMaxSize()
                    )
                }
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

@Composable
internal fun WelcomeAgreementContent(
    layout: WelcomeAgreementContentLayout,
    onDocumentRequested: (WelcomeAgreementDocumentType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val maxContentWidth = welcomeAgreementContentMaxWidth(layout)

    BoxWithConstraints(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background),
    ) {
        val viewportHeight = maxHeight
        val contentAlignment = when (welcomeAgreementContentPlacement(layout)) {
            WelcomeAgreementContentPlacement.Center -> Alignment.Center
            WelcomeAgreementContentPlacement.Top -> Alignment.TopCenter
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (shouldScrollWelcomeAgreementContent()) {
                        Modifier.verticalScroll(scrollState)
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = contentAlignment
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = viewportHeight),
                contentAlignment = contentAlignment
            ) {
                if (layout == WelcomeAgreementContentLayout.Row) {
                    Row(
                        modifier = Modifier
                            .widthIn(max = maxContentWidth)
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 36.dp),
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(0.9f),
                            verticalArrangement = Arrangement.spacedBy(22.dp),
                        ) {
                            WelcomeAgreementHero()
                            WelcomeAgreementPolicySummary()
                        }
                        WelcomeAgreementDetails(
                            onDocumentRequested = onDocumentRequested,
                            modifier = Modifier.weight(1.1f)
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .widthIn(max = maxContentWidth)
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        verticalArrangement = Arrangement.spacedBy(24.dp)
                    ) {
                        WelcomeAgreementHero()
                        WelcomeAgreementDetails(
                            onDocumentRequested = onDocumentRequested,
                            modifier = Modifier.fillMaxWidth()
                        )
                        WelcomeAgreementPolicySummary()
                    }
                }
            }
        }
    }
}

@Composable
private fun WelcomeAgreementHero(
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            FolderSpanLogo(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
            )
            Text(
                text = welcomeAgreementTitle(),
                style = MaterialTheme.typography.displaySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = welcomeAgreementSubtitle(),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.82f)
            )
        }
    }
}

@Composable
private fun FolderSpanLogo(
    modifier: Modifier = Modifier,
) {
    val svgBytes by produceState<ByteArray?>(initialValue = null) {
        value = Res.readBytes("files/icon.svg")
    }

    Box(modifier = modifier) {
        svgBytes?.let { bytes ->
            val request = remember(bytes) {
                ImageRequest {
                    data(bytes)
                }
            }
            Image(
                painter = rememberImagePainter(request),
                contentDescription = null,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
private fun WelcomeAgreementPolicySummary(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = AppStrings.ui_please_confirm_before_starting,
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
                    modifier = Modifier.size(18.dp).padding(top = 2.dp)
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
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (PlatformType == DeviceType.JS) {
            Text(AppStrings.welcome_web_execution_notice, style = MaterialTheme.typography.bodyMedium)
        }
        welcomeAgreementFeatures.forEach { feature ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 1.dp
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = feature.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = feature.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (feature.requiresSoftwareConsent) AppStrings.welcome_feature_requires_consent else AppStrings.welcome_feature_available,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = feature.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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
        tonalElevation = 3.dp,
        color = MaterialTheme.colorScheme.surface
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            val useRow = maxWidth > 900.dp
            if (useRow) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 1120.dp)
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
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AgreementConsent(
                        agreementAccepted = agreementAccepted,
                        onAgreementAcceptedChange = onAgreementAcceptedChange,
                        onDocumentRequested = onDocumentRequested,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = onLocalContinue, modifier = Modifier.fillMaxWidth()) {
                        Text(AppStrings.welcome_local_continue)
                    }
                    Button(
                        onClick = onContinue,
                        enabled = canContinueWelcomeAgreement(agreementAccepted),
                        modifier = Modifier.fillMaxWidth()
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
            .clip(RoundedCornerShape(8.dp))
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
                    contentPadding = PaddingValues(horizontal = 0.dp)
                ) {
                    Text(AppStrings.ui_user_agreement)
                }
                Text(
                    text = AppStrings.ui_conjunction_and,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(
                    onClick = { onDocumentRequested(WelcomeAgreementDocumentType.PrivacyPolicy) },
                    contentPadding = PaddingValues(horizontal = 0.dp)
                ) {
                    Text(AppStrings.ui_privacy_policy)
                }
            }
        }
    }
}
