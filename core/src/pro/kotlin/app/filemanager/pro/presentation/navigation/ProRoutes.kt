package app.filemanager.pro.presentation.navigation

import androidx.compose.runtime.*
import app.filemanager.createSettings
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.pro.di.AppServices
import app.filemanager.ui.navigation.AppScreenRoute
import app.filemanager.ui.navigation.LocalAppNavigator
import app.filemanager.pro.presentation.screen.auth.LoginRoute as LoginScreenRoute
import app.filemanager.pro.presentation.screen.auth.RecoveryRoute as RecoveryScreenRoute
import app.filemanager.pro.presentation.screen.auth.RegistrationRoute as RegistrationScreenRoute
import app.filemanager.pro.presentation.screen.marketplace.MarketplaceRoute as MarketplaceScreenRoute
import app.filemanager.pro.presentation.screen.profile.ChangePasswordRoute as ChangePasswordScreenRoute
import app.filemanager.pro.presentation.screen.profile.EditProfileRoute as EditProfileScreenRoute
import app.filemanager.pro.presentation.screen.profile.LoginDevicesRoute as LoginDevicesScreenRoute
import app.filemanager.pro.presentation.screen.profile.PersonalSettingsRoute as PersonalSettingsScreenRoute
import app.filemanager.pro.presentation.screen.profile.UserProfileRoute as UserProfileScreenRoute
import app.filemanager.pro.presentation.screen.sync.ManualDataSyncRoute as ManualDataSyncScreenRoute

object ProRoutes {
    val allRoutes: List<ProRoute> = listOf(
        ProLoginRoute,
        ProRegistrationRoute,
        ProRecoveryRoute,
        ProMarketplaceRoute,
        ProUserProfileRoute,
        ProLoginDevicesRoute,
        ProEditProfileRoute,
        ProChangePasswordRoute,
        ProPersonalSettingsRoute,
        ProManualDataSyncRoute,
    )

    fun loginScreen(): AppScreenRoute = screen(ProLoginRoute)
    fun registrationScreen(): AppScreenRoute = screen(ProRegistrationRoute)
    fun recoveryScreen(): AppScreenRoute = screen(ProRecoveryRoute)
    fun marketplaceScreen(): AppScreenRoute = screen(ProMarketplaceRoute)
    fun userProfileScreen(): AppScreenRoute = screen(ProUserProfileRoute)
    fun loginDevicesScreen(): AppScreenRoute = screen(ProLoginDevicesRoute)
    fun editProfileScreen(): AppScreenRoute = screen(ProEditProfileRoute)
    fun changePasswordScreen(): AppScreenRoute = screen(ProChangePasswordRoute)
    fun personalSettingsScreen(): AppScreenRoute = screen(ProPersonalSettingsRoute)
    fun manualDataSyncScreen(): AppScreenRoute = screen(ProManualDataSyncRoute)

    fun screen(initialRoute: ProRoute): AppScreenRoute = ProScreen(initialRoute)
}

private class ProScreen(
    private val initialRoute: ProRoute,
) : AppScreenRoute {
    override val routeKey: String = "Pro:${initialRoute::class.simpleName ?: initialRoute.toString()}"

    @Composable
    override fun Content() {
        ProRoutesContent(initialRoute)
    }
}

@Composable
private fun ProRoutesContent(initialRoute: ProRoute) {
    val settings = remember { createSettings() }
    val services = remember(settings) { AppServices(settings) }
    val serviceScopeKey = remember(services) { services.hashCode().toString() }
    val hostNavigator = LocalAppNavigator.current
    val session by SessionManager.session.collectAsState()
    val backStack = remember(initialRoute) { mutableStateListOf(initialRoute) }

    DisposableEffect(services) {
        onDispose {
            services.close()
        }
    }

    LaunchedEffect(session) {
        reconcileBackStackWithSession(backStack, session)
    }

    fun push(route: ProRoute) {
        backStack.add(route)
    }

    fun pop() {
        if (!popBackStack(backStack)) {
            hostNavigator?.pop()
        }
    }

    fun logout() {
        SessionManager.clear()
        backStack.replaceWith(ProLoginRoute)
    }

    when (backStack.lastOrNull()) {
        ProLoginRoute -> LoginScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProLoginRoute),
            repository = services.authRepository,
            onAuthorized = { backStack.replaceWith(ProUserProfileRoute) },
            onNavigateBack = ::pop,
            onNavigateToRegistration = { push(ProRegistrationRoute) },
            onNavigateToRecovery = { push(ProRecoveryRoute) },
            onSessionAuthorized = { token ->
                services.deviceSettingsSyncService.sync(settings, token)
            },
        )

        ProRegistrationRoute -> RegistrationScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProRegistrationRoute),
            repository = services.authRepository,
            onAuthorized = { backStack.replaceWith(ProMarketplaceRoute) },
            onNavigateBack = ::pop,
            onNavigateToLogin = { backStack.replaceWith(ProLoginRoute) },
            onSessionAuthorized = { token ->
                services.deviceSettingsSyncService.sync(settings, token)
            },
        )

        ProRecoveryRoute -> RecoveryScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProRecoveryRoute),
            repository = services.authRepository,
            onNavigateBack = ::pop,
            onNavigateToLogin = { backStack.replaceWith(ProLoginRoute) },
        )

        ProMarketplaceRoute -> MarketplaceScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProMarketplaceRoute),
            repository = services.pluginRepository,
            onNavigateToUserProfile = { push(ProUserProfileRoute) },
        )

        ProUserProfileRoute -> UserProfileScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProUserProfileRoute),
            repository = services.userRepository,
            onNavigateBack = ::pop,
            onNavigateToLoginDevices = { push(ProLoginDevicesRoute) },
            onNavigateToEditProfile = { push(ProEditProfileRoute) },
            onNavigateToChangePassword = { push(ProChangePasswordRoute) },
            onNavigateToPersonalSettings = { push(ProPersonalSettingsRoute) },
            onLogout = ::logout,
        )

        ProLoginDevicesRoute -> LoginDevicesScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProUserProfileRoute),
            repository = services.userRepository,
            onNavigateBack = ::pop,
            onLogout = ::logout,
        )

        ProEditProfileRoute -> EditProfileScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProEditProfileRoute),
            repository = services.userRepository,
            onNavigateBack = ::pop,
            onLogout = ::logout,
        )

        ProChangePasswordRoute -> ChangePasswordScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProChangePasswordRoute),
            repository = services.userRepository,
            onNavigateBack = ::pop,
            onLogout = ::logout,
        )

        ProPersonalSettingsRoute -> PersonalSettingsScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProPersonalSettingsRoute),
            repository = services.settingRepository,
            userRepository = services.userRepository,
            settings = settings,
            deviceSettingsSyncService = services.deviceSettingsSyncService,
            onNavigateBack = ::pop,
            onLogout = ::logout,
        )

        ProManualDataSyncRoute -> ManualDataSyncScreenRoute(
            viewModelKey = proRouteViewModelKey(serviceScopeKey, ProManualDataSyncRoute),
            settings = settings,
            deviceSettingsSyncService = services.deviceSettingsSyncService,
            onNavigateBack = ::pop,
        )

        null -> Unit
    }
}
