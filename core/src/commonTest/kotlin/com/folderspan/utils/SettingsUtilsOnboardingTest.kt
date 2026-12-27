package com.folderspan.utils

import com.folderspan.test.createInMemorySettings
import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test
    fun existingWelcomeConsentIsPreservedWhenUpdatingWithUnchangedTerms() {
        // Seed the preference used by the previous release, independently of the current writer.
        for (accepted in listOf(true, false)) {
            val previous = createInMemorySettings()
            previous.putBoolean("settings.app.welcomeAgreement.accepted.2.0", accepted)
            SettingsUtils.init(previous)

            assertEquals(accepted, SettingsUtils.isWelcomeAgreementAccepted())
            assertEquals(accepted, SettingsUtils.welcomeAgreementAccepted.value)
        }
    }

    @Test
    fun withdrawalPersistsWithoutRemovingFilesOrOtherPreferences() {
        val settings = createInMemorySettings()
        SettingsUtils.init(settings)
        settings.putString("settings.test.keep", "value")
        SettingsUtils.setWelcomeAgreementAccepted(true)
        assertTrue(SettingsUtils.welcomeAgreementAccepted.value)
        SettingsUtils.setWelcomeAgreementAccepted(false)
        assertFalse(SettingsUtils.welcomeAgreementAccepted.value)
        SettingsUtils.init(settings)
        assertFalse(SettingsUtils.isWelcomeAgreementAccepted())
        assertEquals("value", settings.getString("settings.test.keep", ""))
    }

    @Test
    fun appUpdateChannelDefaultsToReleaseAndPersistsSelection() {
        SettingsUtils.init(createInMemorySettings())

        assertEquals(SettingsUtils.DEFAULT_APP_UPDATE_CHANNEL, SettingsUtils.appUpdateChannel())

        SettingsUtils.setAppUpdateChannel("beta")

        assertEquals("beta", SettingsUtils.appUpdateChannel())
    }
}
