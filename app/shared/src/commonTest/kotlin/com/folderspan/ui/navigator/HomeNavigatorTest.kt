package com.folderspan.ui.navigator

import com.folderspan.shouldShowStandaloneOnboarding
import com.folderspan.shouldShowWelcomeAgreement
import com.folderspan.shouldRefreshFileScreenOnResume
import com.folderspan.test.createInMemorySettings
import com.folderspan.ui.navigation.AppRoute
import com.folderspan.ui.navigation.toAppRoute
import com.folderspan.ui.screen.main.ToolboxScreen
import com.folderspan.utils.SettingsUtils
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
