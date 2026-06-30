package app.filemanager.pro.presentation.navigation

import app.filemanager.pro.core.datastore.AuthSession

fun reconcileBackStackWithSession(
    backStack: MutableList<in ProRoute>,
    session: AuthSession?,
) {
    val currentRoute = backStack.lastOrNull() as? ProRoute
    when {
        backStack.isEmpty() -> backStack.replaceWith(if (session == null) ProLoginRoute else ProUserProfileRoute)
        session == null && currentRoute.isAuthenticatedRoute() -> backStack.replaceWith(ProLoginRoute)
        session != null && currentRoute == ProLoginRoute -> backStack.replaceWith(ProUserProfileRoute)
        session != null && currentRoute.isUnauthenticatedRoute() -> backStack.replaceWith(ProMarketplaceRoute)
    }
}

fun popBackStack(backStack: MutableList<in ProRoute>): Boolean {
    if (backStack.size <= 1) return false
    backStack.removeLast()
    return true
}

fun MutableList<in ProRoute>.replaceWith(route: ProRoute) {
    clear()
    add(route)
}

fun proRouteViewModelKey(serviceScopeKey: String, route: ProRoute): String =
    "ProViewModel:$serviceScopeKey:${route::class.simpleName ?: route.toString()}"

private fun ProRoute?.isAuthenticatedRoute(): Boolean =
    when (this) {
        ProMarketplaceRoute,
        ProUserProfileRoute,
        ProLoginDevicesRoute,
        ProEditProfileRoute,
        ProChangePasswordRoute,
        ProPersonalSettingsRoute,
        ProManualDataSyncRoute,
        -> true

        ProLoginRoute,
        ProRegistrationRoute,
        ProRecoveryRoute,
        null,
        -> false
    }

private fun ProRoute?.isUnauthenticatedRoute(): Boolean =
    when (this) {
        ProLoginRoute,
        ProRegistrationRoute,
        ProRecoveryRoute,
        -> true

        ProMarketplaceRoute,
        ProUserProfileRoute,
        ProLoginDevicesRoute,
        ProEditProfileRoute,
        ProChangePasswordRoute,
        ProPersonalSettingsRoute,
        ProManualDataSyncRoute,
        null,
        -> false
    }
