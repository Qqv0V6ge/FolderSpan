package com.folderspan.ui.screen.onboarding

import androidx.compose.ui.unit.dp
import com.folderspan.test.ChineseLocalizationTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WelcomeAgreementScreenTest : ChineseLocalizationTest() {
    @Test
    fun welcomeAgreementIntroducesFolderSpanCapabilities() {
        assertEquals("欢迎使用 FolderSpan", welcomeAgreementTitle())
        assertEquals(
            listOf("本地文件管理", "快捷链接分享", "同网设备传输", "远端与网盘连接"),
            welcomeAgreementFeatures.map { item -> item.title }
        )
        assertTrue(
            welcomeAgreementFeatures.any { item ->
                item.description.contains("WebDAV") &&
                        item.description.contains("S3") &&
                        item.description.contains("SMB")
            }
        )
    }

    @Test
    fun agreementDocumentsMatchFolderSpanDataAndNetworkBehavior() {
        val userAgreement = welcomeAgreementDocument(WelcomeAgreementDocumentType.UserAgreement)
        val privacyPolicy = welcomeAgreementDocument(WelcomeAgreementDocumentType.PrivacyPolicy)
        val combinedText = (userAgreement.paragraphs + privacyPolicy.paragraphs).joinToString()

        assertEquals("用户协议", userAgreement.title)
        assertEquals("隐私政策", privacyPolicy.title)
        assertTrue(combinedText.contains("本地文件"))
        assertTrue(combinedText.contains("局域网"))
        assertTrue(combinedText.contains("第三方网盘"))
        assertTrue(combinedText.contains("主动"))
        assertTrue(combinedText.contains("不会主动上传"))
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
