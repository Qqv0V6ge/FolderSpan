package com.folderspan.ui.screen.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.ManageSearch
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.folderspan.composeapp.generated.resources.Res
import com.folderspan.composeapp.generated.resources.app_icon
import com.folderspan.ui.components.layout.AdaptiveSections
import com.folderspan.ui.screen.onboarding.WelcomeAgreementDocumentType
import com.folderspan.ui.screen.onboarding.softwareDocumentOpener
import com.folderspan.utils.SettingsUtils
import org.jetbrains.compose.resources.painterResource
import strings.AppStrings

internal val AboutSoftwareSpacingXs = 4.dp
internal val AboutSoftwareSpacingSm = 8.dp
internal val AboutSoftwareSpacingMd = 16.dp
internal val AboutSoftwareSpacingLg = 24.dp
internal val AboutSoftwareIconSize = 72.dp
internal val AboutSoftwareTouchTarget = 48.dp
internal const val ABOUT_SOFTWARE_WEBSITE_URL = "https://www.folderspan.com"
internal const val ABOUT_SOFTWARE_GITHUB_URL = "https://github.com/Qqv0V6ge/FolderSpan"
internal const val ABOUT_SOFTWARE_OTHER_PLATFORMS_URL = "https://www.folderspan.com/download"


internal fun aboutSoftwareHorizontalPadding(maxWidth: Dp): Dp =
    if (maxWidth < 600.dp) AboutSoftwareSpacingMd else AboutSoftwareSpacingLg

internal fun aboutSoftwareVerticalPadding(maxHeight: Dp): Dp =
    if (maxHeight < 480.dp) AboutSoftwareSpacingSm else AboutSoftwareSpacingMd


@Composable
internal fun AboutSoftwareAutoCaptureLogsItem(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        leadingContent = { AboutIcon(Icons.Outlined.ManageSearch) },
        headlineContent = { Text(AppStrings.settings_about_software_auto_capture_logs) },
        supportingContent = { Text(AppStrings.settings_about_software_auto_capture_logs_subtitle) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag("about-software-auto-capture-switch"),
            )
        },
        colors = aboutSoftwareListItemColors(),
        modifier = modifier
            .heightIn(min = AboutSoftwareTouchTarget)
            .testTag("about-software-auto-capture"),
    )
}

@Composable
internal fun AboutSoftwareExternalLinkItem(
    title: String,
    url: String,
    icon: ImageVector,
    testTag: String,
    onOpenLink: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
        },
        colors = aboutSoftwareListItemColors(),
        modifier = modifier
            .heightIn(min = AboutSoftwareTouchTarget)
            .clickable { onOpenLink(url) }
            .testTag(testTag)
            .semantics { role = Role.Button },
    )
}


@Composable
internal fun AboutSoftwareNavigationItem(
    title: String,
    supportingText: String,
    icon: ImageVector = Icons.Outlined.Policy,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        leadingContent = { AboutIcon(icon) },
        supportingContent = { Text(supportingText) },
        trailingContent = {
            Icon(Icons.Filled.ChevronRight, contentDescription = null)
        },
        colors = aboutSoftwareListItemColors(),
        modifier = modifier
            .heightIn(min = AboutSoftwareTouchTarget)
            .clickable(onClick = onClick)
            .testTag(testTag)
            .semantics { role = Role.Button },
    )
}

@Composable
private fun AboutIcon(icon: ImageVector) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Icon(icon, null, Modifier.padding(10.dp).size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun AboutGroup(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(Modifier.padding(vertical = 4.dp)) { content() }
    }
}

@Composable
internal fun AboutSoftwareSections(
    version: String,
    onOpenLink: (String) -> Unit,
    autoCaptureLogs: Boolean,
    onAutoCaptureLogsChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    updates: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val inset = aboutSoftwareHorizontalPadding(maxWidth)
        AdaptiveSections(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = inset, end = inset, bottom = aboutSoftwareVerticalPadding(maxHeight)),
            first = {
                AboutGroup {
                    AboutSoftwareIdentitySection(version, Modifier.fillMaxWidth())
                    updates()
                }
                AboutGroup {
                    AboutSoftwareExternalLinkItem(
                        title = AppStrings.settings_about_software_website,
                        url = ABOUT_SOFTWARE_WEBSITE_URL,
                        icon = Icons.Outlined.Language,
                        testTag = "about-software-website",
                        onOpenLink = onOpenLink,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AboutSoftwareExternalLinkItem(
                        title = AppStrings.settings_about_software_github,
                        url = ABOUT_SOFTWARE_GITHUB_URL,
                        icon = Icons.Outlined.Code,
                        testTag = "about-software-github",
                        onOpenLink = onOpenLink,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AboutSoftwareExternalLinkItem(
                        title = AppStrings.settings_about_software_download_other_platforms,
                        url = ABOUT_SOFTWARE_OTHER_PLATFORMS_URL,
                        icon = Icons.Outlined.Devices,
                        testTag = "about-software-download-other-platforms",
                        onOpenLink = onOpenLink,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            second = {
                AboutSoftwareLinks(onOpenLink, autoCaptureLogs, onAutoCaptureLogsChange)
            },
        )
    }
}

@Composable
internal fun AboutSoftwareIdentitySection(
    version: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Image(
            painter = painterResource(Res.drawable.app_icon),
            contentDescription = null,
            modifier = Modifier.size(AboutSoftwareIconSize).clip(MaterialTheme.shapes.large),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                AppStrings.app_name,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    AppStrings.settings_about_software_version,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    version,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("about-software-version"),
                )
            }
        }
    }
}

@Composable
internal fun aboutSoftwareListItemColors() = ListItemDefaults.colors(
    containerColor = Color.Transparent,
)


@Composable
internal fun AboutSoftwareLinks(
    onOpenLink: (String) -> Unit,
    autoCaptureLogs: Boolean,
    onAutoCaptureLogsChange: (Boolean) -> Unit,
) {
    val onOpenDocument = softwareDocumentOpener(onOpenLink)
    AboutGroup {
        AboutSoftwareNavigationItem(
            title = "${AppStrings.ui_user_agreement} ${SettingsUtils.SOFTWARE_AGREEMENT_VERSION}",
            supportingText = AppStrings.settings_about_software_user_agreement_subtitle,
            icon = Icons.Outlined.Description,
            testTag = "about-software-user-agreement",
            onClick = { onOpenDocument(WelcomeAgreementDocumentType.UserAgreement) },
            modifier = Modifier.fillMaxWidth(),
        )
        AboutSoftwareNavigationItem(
            title = "${AppStrings.ui_privacy_policy} ${SettingsUtils.SOFTWARE_AGREEMENT_VERSION}",
            supportingText = AppStrings.settings_about_software_privacy_policy_subtitle,
            testTag = "about-software-privacy-policy",
            onClick = { onOpenDocument(WelcomeAgreementDocumentType.PrivacyPolicy) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    AboutGroup {
        val softwareConsent by SettingsUtils.welcomeAgreementAccepted.collectAsState()
        if (softwareConsent) SoftwareConsentWithdrawal()
        else AboutSoftwareNavigationItem(
            title = AppStrings.welcome_agree_unlock,
            supportingText = AppStrings.welcome_unlock_description,
            icon = Icons.Outlined.LockOpen,
            testTag = "unlock-software-features",
            onClick = { SettingsUtils.ensureSoftwareConsent() },
        )
        AboutSoftwareAutoCaptureLogsItem(
            checked = autoCaptureLogs,
            onCheckedChange = onAutoCaptureLogsChange,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
