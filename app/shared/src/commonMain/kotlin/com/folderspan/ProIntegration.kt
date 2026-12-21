package com.folderspan

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import com.folderspan.PlatformType
import com.folderspan.data.main.device.DeviceType
import com.folderspan.notification.AppNotificationRouteScreenFactory
import com.folderspan.notification.ErrorLogReporter
import com.folderspan.notification.NotificationPayload
import com.folderspan.notification.RequestNotificationDispatcher
import com.folderspan.notification.openAccountNotification
import com.folderspan.notification.primaryAccountNotificationActionFromPayload
import com.folderspan.pro.domain.model.AccountPhase
import com.folderspan.pro.domain.usecase.SharedAccountLifecycle
import com.folderspan.pro.domain.usecase.currentAccountIdentity
import com.folderspan.data.main.webrtc.WebRtcOfficialGateway
import com.folderspan.ui.state.main.DeviceState
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.AuthSessionStore
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.datastore.SettingsAuthSessionStore
import com.folderspan.pro.core.network.installProWebRtcOfficialGatewayProvider
import com.folderspan.pro.core.network.installProWebRtcOfficialRoomsClient
import com.folderspan.pro.core.network.installProOfficialStorageAuthorization
import com.folderspan.pro.core.network.proOfficialStorageProtocols
import com.folderspan.pro.di.*
import com.folderspan.pro.domain.model.AccountNotificationPayloadKeys
import com.folderspan.pro.domain.model.AppUpdateChannel
import com.folderspan.ui.screen.plugin.MarketplacePromoVideoDialog
import com.folderspan.pro.presentation.navigation.ProRoutes
import com.folderspan.pro.presentation.navigation.ProPendingLoginRoute
import com.folderspan.pro.presentation.navigation.ProAccountManagementRoute
import com.folderspan.pro.domain.model.AccountManagementSection
import com.folderspan.pro.presentation.webrtc.WebRtcRoomManageScreen
import com.folderspan.pro.presentation.webrtc.WebRtcRoomState
import com.folderspan.pro.presentation.webrtc.appDrawerWebRtc
import com.folderspan.pro.presentation.webrtc.rememberAppDrawerWebRtcUiState
import com.folderspan.pro.presentation.screen.feedback.ErrorLogFeedbackLaunch
import com.folderspan.pro.presentation.screen.marketplace.InstalledPluginReportDialog
import com.folderspan.pro.presentation.screen.membership.LocalMembershipResumeEffect
import com.folderspan.pro.presentation.screen.sync.registerProDeviceSettingChangeSync
import com.folderspan.pro.presentation.screen.sync.registerProSnapshotChangeSync
import com.folderspan.pro.presentation.screen.sync.unregisterProChangeSync
import com.folderspan.service.account.AccountDeviceTrustRefreshTrigger
import com.folderspan.ui.components.avatar.AvatarPicturePickerProvider
import com.folderspan.ui.components.dialog.FeedbackAttachmentPickerProvider
import com.folderspan.ui.components.drawer.AppDrawerAccountHeader
import com.folderspan.ui.components.filter.FeedbackTicketFilterSheetProvider
import com.folderspan.ui.effects.OnAppResumeEffect
import com.folderspan.ui.effects.UserNotificationLifecycleEffect
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.state.main.MainState
import com.folderspan.utils.ErrorLogFeedbackPayload
import com.folderspan.utils.SettingsUtils
import com.folderspan.plugin.PluginRepository
import com.folderspan.plugin.PluginCurrentUser
import kotlinx.coroutines.flow.collect
import com.russhwolf.settings.Settings
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.koin.compose.koinInject
import org.koin.core.Koin
import org.koin.core.module.Module
import strings.AppStrings

internal const val PRO_AVAILABLE = true
internal val officialStorageProtocols = proOfficialStorageProtocols
internal fun initializeOfficialStorageAuthorization() = installProOfficialStorageAuthorization()

internal fun pluginCurrentUserProvider(): (() -> PluginCurrentUser?)? = {
    val snapshot = SessionManager.authorizationSnapshot()
    val user = pluginCurrentUser(snapshot?.session)
    user.takeIf { SessionManager.authorizationSnapshot() == snapshot }
}

internal fun pluginCurrentUser(session: AuthSession?): PluginCurrentUser? {
    val uuid = session?.userUuid?.takeIf(String::isNotBlank) ?: return null
    val data = session.loginData
    val profile = data.objectValue("profile")
    val nested = data.objectValue("user")
    fun JsonObject?.nickname(): String? = stringValue("name") ?: stringValue("nickname") ?: stringValue("username")
    val name = if (profile?.keys?.any { it in setOf("name", "nickname", "username") } == true) profile.nickname()
        else data.nickname() ?: nested.nickname()
    val avatar = if (profile?.containsKey("avatar") == true) profile.stringValue("avatar")
        else data.stringValue("avatar") ?: data.stringValue("avatarUrl") ?: nested.stringValue("avatar") ?: nested.stringValue("avatarUrl")
    return PluginCurrentUser(uuid, name, avatar)
}

internal fun proMarketplaceScreen(): AppScreenRoute? = ProRoutes.marketplaceScreen { video, onClose ->
    MarketplacePromoVideoDialog(video, onClose)
}
internal fun proPluginSignInScreen(): AppScreenRoute? = ProRoutes.userProfileScreen()
internal fun proPluginOrdersScreen(): AppScreenRoute? = ProRoutes.screen(ProPendingLoginRoute(ProAccountManagementRoute(AccountManagementSection.Orders)))
internal fun proHasAccessToken(): Boolean = SessionManager.currentToken()?.isNotBlank() == true

/** 已安装插件详情页的「使用文档」入口；非 Pro 构建返回 null。 */
internal fun proPluginDocsScreen(pluginId: String): AppScreenRoute? =
    pluginId.takeIf(String::isNotBlank)?.let { ProRoutes.pluginDocsScreen(it) }

/**
 * 已安装插件详情页是否显示「使用文档」按钮。
 * 目录并行加载期间、请求失败、离线或依赖不可用时都返回 false，不阻塞详情页。
 */
@Composable
internal fun proPluginHasDocs(pluginId: String): Boolean {
    if (pluginId.isBlank()) return false
    var hasDocs by remember(pluginId) { mutableStateOf(false) }
    LaunchedEffect(pluginId) {
        hasDocs = runCatching {
            val services = AppServices(createSettings())
            try {
                (services.pluginRepository.docs(pluginId) as? com.folderspan.pro.core.common.ApiResult.Success)
                    ?.data?.pages?.isNotEmpty() == true
            } finally {
                services.close()
            }
        }.getOrDefault(false)
    }
    return hasDocs
}

@Composable
internal fun ProInstalledPluginReportDialog(
    pluginId: String,
    pluginName: String,
    version: String,
    onDismiss: () -> Unit,
    onReported: () -> Unit,
    onRequireSignIn: () -> Unit,
    onOpenFeedback: (AppScreenRoute) -> Unit,
) {
    val settings = remember { createSettings() }
    val services = remember(settings) { AppServices(settings) }
    DisposableEffect(services) {
        onDispose { services.close() }
    }
    InstalledPluginReportDialog(
        pluginId = pluginId,
        pluginName = pluginName,
        version = version,
        repository = services.pluginRepository,
        settings = settings,
        onDismiss = onDismiss,
        onReported = onReported,
        onRequireSignIn = onRequireSignIn,
        onOpenFeedbackFallback = {
            ErrorLogFeedbackLaunch.offer(
                ErrorLogFeedbackPayload(
                    summary = AppStrings.plugin_report_feedback_prefill.format(
                        arg0 = pluginName,
                        arg1 = pluginId,
                        arg2 = version,
                    ),
                    logBytes = ByteArray(0),
                ),
            )
            onDismiss()
            onOpenFeedback(ProRoutes.feedbackScreen())
        },
    )
}

@Composable
internal fun proPluginAuthorizationGeneration(): Long? = SessionManager.identityGenerations.collectAsState().value

internal data class ProRuntimeDependencies(
    val accountDeviceTrustRuntime: AccountDeviceTrustRuntime,
    val userNotificationRuntime: UserNotificationRuntime,
    val announcementRuntime: AnnouncementRuntime,
    val appUpdateRuntime: AppUpdateRuntime,
)

internal fun loadProRuntimeDependencies(koin: Koin) = ProRuntimeDependencies(
    accountDeviceTrustRuntime = koin.get(),
    userNotificationRuntime = koin.get(),
    announcementRuntime = koin.get(),
    appUpdateRuntime = koin.get(),
)

internal fun initializeProAuthSession(settings: Settings) {
    initializeProAuthSession(SettingsAuthSessionStore(settings))
}

internal fun initializeProAuthSession(store: AuthSessionStore) {
    SessionManager.initialize(store)
}

internal suspend fun pullProDeviceSettingsIfLoggedIn(
    settings: Settings,
    servicesProvider: () -> AppServices = { AppServices(settings) },
) {
    val token = SessionManager.currentToken()?.takeIf { it.isNotBlank() } ?: return
    val services = withContext(Dispatchers.Default) { servicesProvider() }
    runCatching {
        services.accountDeletionController.refresh()
        services.deviceSettingsSyncService.sync(settings, token)
    }
    withContext(NonCancellable + Dispatchers.Default) { services.close() }
}

internal suspend fun runProRuntime(dependencies: ProRuntimeDependencies, settings: Settings): Unit = coroutineScope {
    val runtimeJob = coroutineContext[Job]!!
    try {
        installProWebRtcOfficialGatewayProvider()
        installProWebRtcOfficialRoomsClient()
        dependencies.accountDeviceTrustRuntime.start(this)
        dependencies.userNotificationRuntime.start(this)
        dependencies.userNotificationRuntime.enterForeground()
        dependencies.announcementRuntime.start(this)
        dependencies.appUpdateRuntime.start(this)
        registerProDeviceSettingChangeSync(settings, this)
        registerProSnapshotChangeSync(settings, this)
        launch { pullProDeviceSettingsIfLoggedIn(settings) }
        awaitCancellation()
    } finally {
        withContext(NonCancellable) {
            unregisterProChangeSync()
            val jobs = runtimeJob.children.toList()
            jobs.forEach { it.cancel() }
            jobs.joinAll()
            dependencies.appUpdateRuntime.cancel()
            dependencies.announcementRuntime.cancel()
            try {
                dependencies.userNotificationRuntime.stop()
            } finally {
                dependencies.accountDeviceTrustRuntime.stop()
            }
        }
    }
}

@Composable
internal fun ProRuntimeEffects(dependencies: ProRuntimeDependencies, settings: Settings) {
    val accountDeviceTrustRuntime = dependencies.accountDeviceTrustRuntime
    val userNotificationRuntime = dependencies.userNotificationRuntime
    val announcementRuntime = dependencies.announcementRuntime
    val scope = rememberCoroutineScope()
    var settingsSyncJob by remember { mutableStateOf<Job?>(null) }
    var ignoreFirstResume by remember { mutableStateOf(true) }
    UserNotificationLifecycleEffect(remember(userNotificationRuntime) {
        { foreground ->
            if (PlatformType == DeviceType.JVM) {
                RequestNotificationDispatcher.setAppInForeground(foreground)
            } else if (foreground) {
                userNotificationRuntime.enterForeground()
            } else {
                userNotificationRuntime.enterBackground()
                settingsSyncJob?.cancel()
            }
        }
    })

    val pluginRepository = koinInject<PluginRepository>()
    val recoverySession by SessionManager.session.collectAsState()
    val pluginSyncServices = remember(pluginRepository, settings) { AppServices(settings) }
    DisposableEffect(pluginRepository, pluginSyncServices) {
        val observer: (String, com.folderspan.plugin.PluginBusinessChangeKind) -> Unit =
            pluginSyncServices.pluginDeviceSettingsSync::quarantineForeignChange
        pluginRepository.businessChangeObserver = observer
        onDispose {
            if (pluginRepository.businessChangeObserver === observer) pluginRepository.businessChangeObserver = null
            pluginSyncServices.close()
        }
    }
    LaunchedEffect(pluginRepository, settings, recoverySession?.userUuid) {
        val seen = pluginRepository.businessChanges.value.mapValues { it.value.revision }.toMutableMap()
        pluginRepository.businessChanges.collect { changes ->
            changes.forEach { (id, change) ->
                if ((seen[id] ?: 0L) >= change.revision) return@forEach
                seen[id] = change.revision
                pluginSyncServices.pluginDeviceSettingsSync.changed(id, change.kind)
            }
        }
    }
    var previousAccount by remember { mutableStateOf(recoverySession) }
    LaunchedEffect(recoverySession?.userUuid) {
        val previous = previousAccount
        previousAccount = recoverySession
        if (previous != null && previous.userUuid != recoverySession?.userUuid) {
            pluginSyncServices.userApiService.clearCachedAccount(previous.accessToken)
        }
    }
    val lifecycle by SharedAccountLifecycle.state.collectAsState()
    val deviceState = koinInject<DeviceState>()
    LaunchedEffect(lifecycle.identity, lifecycle.canWrite) {
        if (lifecycle.canWrite && currentAccountIdentity(pluginSyncServices.accountDeletionController.origin) == lifecycle.identity) {
            settingsSyncJob?.cancel()
            settingsSyncJob = scope.launch { pullProDeviceSettingsIfLoggedIn(settings) }
        }
    }
    val accountWebRtcStatus by deviceState.webRtcConnectionStatus.collectAsState()
    LaunchedEffect(lifecycle, recoverySession?.userUuid, SessionManager.generation, accountWebRtcStatus) {
        if (!lifecycle.canWrite || lifecycle.identity != currentAccountIdentity(pluginSyncServices.accountDeletionController.origin)) {
            deviceState.disconnectAccountWebRtcRoom(WebRtcOfficialGateway.websocketUrl())
        }
        if (lifecycle.expired && currentAccountIdentity(pluginSyncServices.accountDeletionController.origin) == lifecycle.identity) {
            lifecycle.identity?.let { SessionManager.clearIfCurrent(it.userUuid, it.generation) }
        }
    }
    LaunchedEffect(lifecycle.identity, lifecycle.current?.coolingOffEndsAt, recoverySession?.userUuid) {
        while (lifecycle.current?.deadline != null && lifecycle.current?.phase != AccountPhase.Active && currentAccountIdentity(pluginSyncServices.accountDeletionController.origin) == lifecycle.identity && !SharedAccountLifecycle.checkDeadline()) {
            delay(1_000)
        }
    }
    LaunchedEffect(recoverySession?.userUuid) {
        pluginSyncServices.accountDeletionController.refresh()
        settingsSyncJob?.cancel()
        settingsSyncJob = scope.launch { pullProDeviceSettingsIfLoggedIn(settings) }
        com.folderspan.utils.PluginRecoveryStatus.replace(emptyMap())
    }
    OnAppResumeEffect {
        SharedAccountLifecycle.checkDeadline()
        scope.launch { pluginSyncServices.accountDeletionController.refresh() }
        scope.launch(Dispatchers.Default) {
            accountDeviceTrustRuntime.refreshIfNeeded(force = false)
        }
        if (!ignoreFirstResume) {
            scope.launch { announcementRuntime.refresh(reset = true) }
            settingsSyncJob?.cancel()
            settingsSyncJob = scope.launch { pullProDeviceSettingsIfLoggedIn(settings) }
        }
        ignoreFirstResume = false
    }
}

@Composable
internal fun ProContentProviders(content: @Composable () -> Unit) {
    FeedbackTicketFilterSheetProvider {
        FeedbackAttachmentPickerProvider {
            AvatarPicturePickerProvider {
                CompositionLocalProvider(LocalMembershipResumeEffect provides { onResume -> OnAppResumeEffect(onResume) }, content)
            }
        }
    }
}

@Composable
internal fun proNotificationUnreadCount(): Int =
    koinInject<UserNotificationRuntime>().state.collectAsState().value.unreadTotal

@Composable
internal fun isProAuthenticated(): Boolean = SessionManager.session.collectAsState().value != null

internal fun proFeedbackScreen(report: String? = null): AppScreenRoute? {
    if (report == null) return ProRoutes.feedbackScreen()
    ErrorLogFeedbackLaunch.offer(ErrorLogReporter.consumePendingFeedback(report))
    return AppNotificationRouteScreenFactory().feedbackForm()
}

internal fun proWebRtcRoomManageScreen(): AppScreenRoute? = WebRtcRoomManageScreen()

@Composable
internal fun rememberProWebRtcDrawer(): LazyListScope.() -> Unit {
    val state = rememberAppDrawerWebRtcUiState()
    return { appDrawerWebRtc(state) }
}

internal fun proManualDataSyncScreen(): AppScreenRoute? = ProRoutes.manualDataSyncScreen()

internal fun handleProNotificationClick(data: NotificationPayload, mainState: MainState): Boolean {
    if (data[AccountNotificationPayloadKeys.Source] != AccountNotificationPayloadKeys.SourceAccount) return false
    openAccountNotification(mainState = mainState, action = primaryAccountNotificationActionFromPayload(data))
    return true
}

internal fun Module.proBindings() {
    single { WebRtcRoomState() }
    single { AccountDeviceTrustRuntime(get(), get(), get()) }
    single {
        UserNotificationRuntime(
            onForegroundChanged = RequestNotificationDispatcher::setAppInForeground,
        )
    }
    single { AnnouncementRuntime() }
    single {
        get<Settings>()
        AppUpdateRuntime(
            notificationState = get(),
            readChannel = { AppUpdateChannel.fromToken(SettingsUtils.appUpdateChannel()) },
            writeChannel = { channel -> SettingsUtils.setAppUpdateChannel(channel.token) },
        )
    }
    single<AccountDeviceTrustRefreshTrigger> { get<AccountDeviceTrustRuntime>() }
}

@Composable
internal fun rememberProAccountHeader(): AppDrawerAccountHeader {
    val session by SessionManager.session.collectAsState()
    return remember(session) { appDrawerAccountHeader(session) }
}

fun appDrawerAccountHeaderClickRoute(): AppScreenRoute? =
    ProRoutes.userProfileScreen()

fun appDrawerAccountHeader(session: AuthSession?): AppDrawerAccountHeader {
    if (session == null) return AppDrawerAccountHeader(title = AppStrings.app_name)

    val loginData = session.loginData
    val profileSnapshot = loginData.objectValue("profile")
    val name = profileSnapshot.stringValue("name")
        ?: profileSnapshot.stringValue("nickname")
        ?: profileSnapshot.stringValue("username")
        ?: loginData.stringValue("name")
        ?: loginData.stringValue("nickname")
        ?: loginData.stringValue("username")
        ?: loginData.objectValue("user").stringValue("name")
        ?: loginData.objectValue("user").stringValue("nickname")
        ?: loginData.objectValue("user").stringValue("username")
    val email = profileSnapshot.stringValue("email")
        ?: session.userEmail
        ?: loginData.stringValue("email")
        ?: loginData.stringValue("userEmail")
        ?: loginData.objectValue("user").stringValue("email")
    val title = name ?: email ?: AppStrings.ui_logged_user
    val avatarUrl = if (profileSnapshot?.containsKey("avatar") == true) {
        profileSnapshot.stringValue("avatar")
    } else {
        loginData.stringValue("avatar")
            ?: loginData.stringValue("avatarUrl")
            ?: loginData.objectValue("user").stringValue("avatar")
            ?: loginData.objectValue("user").stringValue("avatarUrl")
    }

    return AppDrawerAccountHeader(
        title = title,
        subtitle = email?.takeIf { it != title },
        avatarLabel = accountAvatarLabel(title),
        avatarUrl = avatarUrl,
    )
}

private fun accountAvatarLabel(title: String): String =
    title.trim().firstOrNull()?.toString()?.uppercase() ?: "#"

private fun JsonObject?.stringValue(name: String): String? =
    (this?.get(name) as? JsonPrimitive)
        ?.contentOrNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

private fun JsonObject?.objectValue(name: String): JsonObject? =
    this?.get(name) as? JsonObject
