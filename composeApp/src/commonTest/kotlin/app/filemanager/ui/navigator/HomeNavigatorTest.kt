package app.filemanager.ui.navigator

import app.filemanager.shouldShowStandaloneOnboarding
import app.filemanager.shouldShowWelcomeAgreement
import app.filemanager.shouldRefreshFileScreenOnResume
import app.filemanager.test.createInMemorySettings
import app.filemanager.ui.navigation.AppRoute
import app.filemanager.ui.navigation.toAppRoute
import app.filemanager.ui.screen.main.ToolboxScreen
import app.filemanager.utils.SettingsUtils
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeNavigatorTest {
    @Test
    fun homeNavigatorInitialScreenIsAlwaysHome() {
        SettingsUtils.init(createInMemorySettings())

        assertTrue(resolveHomeInitialRoute() is AppRoute.Home)
    }

    @Test
    fun resumeRefreshUsesHomeRouteInsteadOfVoyagerScreen() {
        assertTrue(
            shouldRefreshFileScreenOnResume(
                ignoreFirstResume = false,
                currentRoute = AppRoute.Home,
                isFileLoading = false
            )
        )
        assertFalse(
            shouldRefreshFileScreenOnResume(
                ignoreFirstResume = false,
                currentRoute = ToolboxScreen().toAppRoute(),
                isFileLoading = false
            )
        )
        assertFalse(
            shouldRefreshFileScreenOnResume(
                ignoreFirstResume = true,
                currentRoute = AppRoute.Home,
                isFileLoading = false
            )
        )
        assertFalse(
            shouldRefreshFileScreenOnResume(
                ignoreFirstResume = false,
                currentRoute = AppRoute.Home,
                isFileLoading = true
            )
        )
    }

    @Test
    fun appRootShowsWelcomeAgreementBeforeGuideWhenAgreementHasNotAccepted() {
        SettingsUtils.init(createInMemorySettings())

        assertTrue(shouldShowWelcomeAgreement())
        assertFalse(shouldShowStandaloneOnboarding())
    }

    @Test
    fun appRootShowsStandaloneOnboardingAfterAgreementWhenGuideHasNotCompleted() {
        SettingsUtils.init(
            createInMemorySettings(SettingsUtils.KEY_WELCOME_AGREEMENT_ACCEPTED to true)
        )

        assertFalse(shouldShowWelcomeAgreement())
        assertTrue(shouldShowStandaloneOnboarding())
    }

    @Test
    fun appRootDoesNotShowStandaloneOnboardingWhenGuideHasCompleted() {
        SettingsUtils.init(
            createInMemorySettings(
                SettingsUtils.KEY_WELCOME_AGREEMENT_ACCEPTED to true,
                SettingsUtils.KEY_ONBOARDING_COMPLETED to true
            )
        )

        assertFalse(shouldShowWelcomeAgreement())
        assertFalse(shouldShowStandaloneOnboarding())
    }
}
