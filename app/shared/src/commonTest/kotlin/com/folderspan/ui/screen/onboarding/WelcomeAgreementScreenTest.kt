package com.folderspan.ui.screen.onboarding

import strings.AppStrings

import androidx.compose.ui.unit.dp
import com.folderspan.test.ChineseLocalizationTest
import com.folderspan.ui.screen.webui.applyWebLoginLanguage
import com.folderspan.utils.SettingsUtils
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WelcomeAgreementScreenTest : ChineseLocalizationTest() {
    @Test
    fun softwareDocumentsUseLocalizedExternalLinks() {
        for ((type, path) in listOf(
            WelcomeAgreementDocumentType.UserAgreement to "software-user-agreement",
            WelcomeAgreementDocumentType.PrivacyPolicy to "software-privacy-policy",
        )) {
            assertEquals("https://folderspan.com/legal/$path/", type.url("zhHans"))
            assertEquals("https://folderspan.com/en/legal/$path/", type.url("en"))
            assertEquals(type.url("en"), type.url("en-US"))
        }
    }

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
    fun welcomeAgreementUsesAvailableWidthEvenInShortAndTallWindows() {
        assertEquals(
            WelcomeAgreementContentLayout.Row,
            resolveWelcomeAgreementContentLayout(width = 1080.dp, height = 720.dp)
        )
        assertEquals(
            WelcomeAgreementContentLayout.Column,
            resolveWelcomeAgreementContentLayout(width = 720.dp, height = 1080.dp)
        )
        assertEquals(WelcomeAgreementContentLayout.Column, resolveWelcomeAgreementContentLayout(839.dp, 360.dp))
        assertEquals(WelcomeAgreementContentLayout.Row, resolveWelcomeAgreementContentLayout(840.dp, 1080.dp))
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
    fun welcomeAgreementRequiresConsentBeforeContinuing() {
        assertFalse(canContinueWelcomeAgreement(agreementAccepted = false))
        assertTrue(canContinueWelcomeAgreement(agreementAccepted = true))
    }
}
