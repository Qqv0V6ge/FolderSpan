package com.folderspan

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import com.folderspan.data.main.network.NetworkProtocol
import com.folderspan.notification.NotificationPayload
import com.folderspan.notification.RequestNotificationDispatcher
import com.folderspan.service.account.AccountDeviceTrustRefreshTrigger
import com.folderspan.service.account.NoOpAccountDeviceTrustRefreshTrigger
import com.folderspan.ui.components.drawer.AppDrawerAccountHeader
import com.folderspan.ui.effects.UserNotificationLifecycleEffect
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.state.main.MainState
import com.russhwolf.settings.Settings
import kotlinx.coroutines.awaitCancellation
import org.koin.core.Koin
import org.koin.core.module.Module
import strings.AppStrings

internal const val PRO_AVAILABLE = false

internal fun proMarketplaceScreen(): AppScreenRoute? = null
internal fun proPluginSignInScreen(): AppScreenRoute? = null
internal fun proPluginOrdersScreen(): AppScreenRoute? = null
internal fun proHasAccessToken(): Boolean = false

// 非 Pro 构建不提供插件使用文档入口。
internal fun proPluginDocsScreen(pluginId: String): AppScreenRoute? = null

@Composable
internal fun proPluginHasDocs(pluginId: String): Boolean = false

@Composable
internal fun ProInstalledPluginReportDialog(
    pluginId: String,
    pluginName: String,
    version: String,
    onDismiss: () -> Unit,
    onReported: () -> Unit,
    onRequireSignIn: () -> Unit,
    onOpenFeedback: (AppScreenRoute) -> Unit,
) = Unit
@Composable
internal fun proPluginAuthorizationGeneration(): Long? = null

internal val officialStorageProtocols = emptyList<NetworkProtocol>()
internal fun initializeOfficialStorageAuthorization() = Unit
internal object ProRuntimeDependencies
internal fun loadProRuntimeDependencies(koin: Koin) = ProRuntimeDependencies
internal fun initializeProAuthSession(settings: Settings) = Unit
internal suspend fun runProRuntime(dependencies: ProRuntimeDependencies, settings: Settings) {
    awaitCancellation()
}

@Composable
internal fun ProRuntimeEffects(dependencies: ProRuntimeDependencies, settings: Settings) {
    UserNotificationLifecycleEffect(RequestNotificationDispatcher::setAppInForeground)
}

@Composable
internal fun ProContentProviders(content: @Composable () -> Unit) = content()

@Composable
internal fun proNotificationUnreadCount(): Int = 0

@Composable
internal fun isProAuthenticated(): Boolean = false

internal fun proFeedbackScreen(report: String? = null): AppScreenRoute? = null
internal fun proWebRtcRoomManageScreen(): AppScreenRoute? = null

@Composable
internal fun rememberProWebRtcDrawer(): (LazyListScope.() -> Unit)? = null

internal fun proManualDataSyncScreen(): AppScreenRoute? = null
internal fun handleProNotificationClick(data: NotificationPayload, mainState: MainState): Boolean = false

internal fun Module.proBindings() {
    single<AccountDeviceTrustRefreshTrigger> { NoOpAccountDeviceTrustRefreshTrigger }
}

@Composable
internal fun rememberProAccountHeader() = AppDrawerAccountHeader(title = AppStrings.app_name)

fun appDrawerAccountHeaderClickRoute(): AppScreenRoute? = null
