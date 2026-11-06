package com.folderspan.ui.screen.plugin

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.tooling.preview.Preview
import com.folderspan.plugin.PluginLicenseFailure
import com.folderspan.ui.components.status.StatusWidget
import com.folderspan.ui.components.status.StatusWidgetDefaults
import strings.AppStrings

internal enum class PluginAuthorizationRecovery { SignIn, Marketplace, Orders, Retry }

internal data class PluginAuthorizationMessage(
    val title: String,
    val body: String,
    val actionLabel: String?,
    val recovery: PluginAuthorizationRecovery?,
)

internal fun pluginAuthorizationMessage(reason: PluginLicenseFailure): PluginAuthorizationMessage = when (reason) {
    PluginLicenseFailure.ACCOUNT_REQUIRED -> PluginAuthorizationMessage(
        AppStrings.plugin_license_account_title, AppStrings.plugin_license_account_body,
        AppStrings.plugin_license_sign_in, PluginAuthorizationRecovery.SignIn)
    PluginLicenseFailure.PURCHASE_REQUIRED -> PluginAuthorizationMessage(
        AppStrings.plugin_license_purchase_title, AppStrings.plugin_license_purchase_body,
        AppStrings.plugin_license_purchase, PluginAuthorizationRecovery.Marketplace)
    PluginLicenseFailure.REFUNDED -> PluginAuthorizationMessage(
        AppStrings.plugin_license_refunded_title, AppStrings.plugin_license_refunded_body,
        AppStrings.plugin_license_orders, PluginAuthorizationRecovery.Orders)
    PluginLicenseFailure.REVOKED -> PluginAuthorizationMessage(
        AppStrings.plugin_license_revoked_title, AppStrings.plugin_license_revoked_body,
        AppStrings.plugin_license_marketplace, PluginAuthorizationRecovery.Marketplace)
    PluginLicenseFailure.CREDENTIAL_EXPIRED -> PluginAuthorizationMessage(
        AppStrings.plugin_license_expired_title, AppStrings.plugin_license_expired_body,
        AppStrings.plugin_license_retry, PluginAuthorizationRecovery.Retry)
    PluginLicenseFailure.AUTHORIZATION_UNREACHABLE -> PluginAuthorizationMessage(
        AppStrings.plugin_license_connection_title, AppStrings.plugin_license_connection_body,
        AppStrings.plugin_license_retry, PluginAuthorizationRecovery.Retry)
    PluginLicenseFailure.PACKAGE_UNTRUSTED -> PluginAuthorizationMessage(
        AppStrings.plugin_license_package_title, AppStrings.plugin_license_package_body,
        AppStrings.plugin_license_download, PluginAuthorizationRecovery.Marketplace)
    PluginLicenseFailure.DEVICE_PROOF_INVALID -> PluginAuthorizationMessage(
        AppStrings.plugin_license_device_title, AppStrings.plugin_license_device_body,
        AppStrings.plugin_license_sign_in, PluginAuthorizationRecovery.SignIn)
    PluginLicenseFailure.CHALLENGE_EXPIRED, PluginLicenseFailure.SESSION_EXPIRED, PluginLicenseFailure.REQUEST_CONFLICT ->
        PluginAuthorizationMessage(AppStrings.plugin_license_session_title, AppStrings.plugin_license_session_body,
            AppStrings.plugin_license_retry, PluginAuthorizationRecovery.Retry)
    PluginLicenseFailure.AUTHORIZATION_UNAVAILABLE -> PluginAuthorizationMessage(
        AppStrings.plugin_license_unavailable_title, AppStrings.plugin_license_unavailable_body,
        null, null)
}

@Preview(widthDp = 360, heightDp = 800)
@Preview(widthDp = 640, heightDp = 360)
@Preview(widthDp = 720, heightDp = 900)
@Preview(widthDp = 1024, heightDp = 768)
@Preview(widthDp = 1366, heightDp = 900)
@Preview(widthDp = 1600, heightDp = 900)
@Composable
private fun PluginAuthorizationFeedbackPreview() {
    MaterialTheme {
        PluginAuthorizationFeedback(PluginLicenseFailure.REFUNDED, Modifier.verticalScroll(rememberScrollState()), {})
    }
}

@Composable
internal fun PluginAuthorizationFeedback(
    reason: PluginLicenseFailure,
    modifier: Modifier = Modifier,
    onRecover: ((PluginAuthorizationRecovery) -> Unit)? = null,
    pluginName: String? = null,
) {
    val message = pluginAuthorizationMessage(reason)
    StatusWidget(
        title = message.title,
        supportingText = message.body,
        actionLabel = onRecover?.let { message.actionLabel },
        onAction = message.recovery?.let { recovery -> onRecover?.let { { it(recovery) } } },
        modifier = modifier.fillMaxWidth().testTag("plugin-authorization-feedback"),
        containerColor = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        liveRegionMode = LiveRegionMode.Assertive,
        supportingActions = when {
            onRecover == null -> null
            reason == PluginLicenseFailure.PURCHASE_REQUIRED -> { {
                TextButton({ onRecover(PluginAuthorizationRecovery.SignIn) }) { Text(AppStrings.plugin_license_sign_in) }
            } }
            reason == PluginLicenseFailure.ACCOUNT_REQUIRED || reason == PluginLicenseFailure.DEVICE_PROOF_INVALID -> { {
                TextButton({ onRecover(PluginAuthorizationRecovery.Retry) }) { Text(AppStrings.plugin_license_retry) }
            } }
            else -> null
        },
    ) {
        Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(StatusWidgetDefaults.VisualSize))
        pluginName?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
    }
}
