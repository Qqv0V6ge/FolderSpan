package app.filemanager.ui.navigator

import app.filemanager.shouldShowStandaloneOnboarding
import app.filemanager.test.createInMemorySettings
import app.filemanager.ui.screen.main.HomeScreen
import app.filemanager.utils.SettingsUtils
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HomeNavigatorTest {
    @Test
    fun homeNavigatorInitialScreenIsAlwaysHome() {
        SettingsUtils.init(createInMemorySettings())

        assertSame(HomeScreen, resolveHomeInitialScreen())
    }

    @Test
    fun appRootShowsStandaloneOnboardingWhenGuideHasNotCompleted() {
        SettingsUtils.init(createInMemorySettings())

        assertTrue(shouldShowStandaloneOnboarding())
    }

    @Test
    fun appRootDoesNotShowStandaloneOnboardingWhenGuideHasCompleted() {
        SettingsUtils.init(
            createInMemorySettings(SettingsUtils.KEY_ONBOARDING_COMPLETED to true)
        )

        assertFalse(shouldShowStandaloneOnboarding())
    }
}
