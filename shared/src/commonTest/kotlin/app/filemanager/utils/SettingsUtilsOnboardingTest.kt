package app.filemanager.utils

import app.filemanager.test.createInMemorySettings
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SettingsUtilsOnboardingTest {
    @Test
    fun onboardingCompletedDefaultsToFalseAndCanBeUpdated() {
        SettingsUtils.init(createInMemorySettings())

        assertFalse(SettingsUtils.isOnboardingCompleted())

        SettingsUtils.setOnboardingCompleted(true)

        assertTrue(SettingsUtils.isOnboardingCompleted())
    }

    @Test
    fun welcomeAgreementAcceptedDefaultsToFalseAndCanBeUpdated() {
        SettingsUtils.init(createInMemorySettings())

        assertFalse(SettingsUtils.isWelcomeAgreementAccepted())

        SettingsUtils.setWelcomeAgreementAccepted(true)

        assertTrue(SettingsUtils.isWelcomeAgreementAccepted())
    }
}
