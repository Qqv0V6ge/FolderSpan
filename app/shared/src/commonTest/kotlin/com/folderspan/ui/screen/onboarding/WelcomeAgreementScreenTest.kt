package com.folderspan.ui.screen.onboarding

import strings.AppStrings

import androidx.compose.ui.unit.dp
import com.folderspan.test.ChineseLocalizationTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WelcomeAgreementScreenTest : ChineseLocalizationTest() {
    @Test
    fun welcomeAgreementIntroducesFolderSpanCapabilities() {
        assertEquals(AppStrings.ui_welcome_folderspan, welcomeAgreementTitle())
        assertEquals(
            listOf(AppStrings.ui_local_file_management, AppStrings.ui_quick_link_sharing, AppStrings.ui_transmission_between_devices_same_network, AppStrings.ui_remote_connection_network_disk),
            welcomeAgreementFeatures.map { item -> item.title }
        )
        assertFalse(welcomeAgreementFeatures.first().requiresSoftwareConsent)
        assertTrue(welcomeAgreementFeatures.drop(1).all { it.requiresSoftwareConsent })
        assertTrue(
            welcomeAgreementFeatures.any { item ->
                item.description.contains("WebDAV") &&
                        item.description.contains("S3") &&
                        item.description.contains("SMB")
            }
        )
    }

    @Test
    fun softwareDocumentsUseLocalizedExternalLinks() {
        for ((type, path) in listOf(
            WelcomeAgreementDocumentType.UserAgreement to "software-user-agreement",
            WelcomeAgreementDocumentType.PrivacyPolicy to "software-privacy-policy",
        )) {
            assertEquals("https://folderspan.com/legal/$path/", type.url("zhHans"))
            assertEquals("https://folderspan.com/en/legal/$path/", type.url("en"))
        }
    }

    @Test
    fun welcomeAgreementLayoutUsesRowOnlyForWideScreensAndLimitsWidth() {
        assertEquals(
            WelcomeAgreementContentLayout.Row,
            resolveWelcomeAgreementContentLayout(width = 1080.dp, height = 720.dp)
        )
        assertEquals(
            WelcomeAgreementContentLayout.Column,
            resolveWelcomeAgreementContentLayout(width = 720.dp, height = 1080.dp)
        )
        assertEquals(1120.dp, welcomeAgreementContentMaxWidth(WelcomeAgreementContentLayout.Row))
        assertEquals(720.dp, welcomeAgreementContentMaxWidth(WelcomeAgreementContentLayout.Column))
        assertEquals(
            WelcomeAgreementContentPlacement.Center,
            welcomeAgreementContentPlacement(WelcomeAgreementContentLayout.Row)
        )
        assertEquals(
            WelcomeAgreementContentPlacement.Top,
            welcomeAgreementContentPlacement(WelcomeAgreementContentLayout.Column)
        )
    }

    @Test
    fun welcomeAgreementContentAlwaysAllowsScrollAndRequiresConsentBeforeContinuing() {
        assertTrue(shouldScrollWelcomeAgreementContent())
        assertFalse(canContinueWelcomeAgreement(agreementAccepted = false))
        assertTrue(canContinueWelcomeAgreement(agreementAccepted = true))
    }
}
