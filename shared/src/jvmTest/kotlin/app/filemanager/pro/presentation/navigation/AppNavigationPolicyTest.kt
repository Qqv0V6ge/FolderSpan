package app.filemanager.pro.presentation.navigation

import app.filemanager.pro.core.datastore.AuthSession
import kotlin.test.Test
import kotlin.test.assertEquals

class AppNavigationPolicyTest {

    @Test
    fun reconcileBackStackWithSession_movesLoginRouteToUserProfileAfterAuthorization() {
        val backStack = mutableListOf<ProRoute>(ProLoginRoute)

        reconcileBackStackWithSession(backStack, AuthSession(accessToken = "token-value"))

        assertEquals(listOf<ProRoute>(ProUserProfileRoute), backStack)
    }

    @Test
    fun reconcileBackStackWithSession_keepsRegistrationAuthorizationTargetAsMarketplace() {
        val backStack = mutableListOf<ProRoute>(ProRegistrationRoute)

        reconcileBackStackWithSession(backStack, AuthSession(accessToken = "token-value"))

        assertEquals(listOf<ProRoute>(ProMarketplaceRoute), backStack)
    }
}
