package com.folderspan.ui.screen.network.form

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import com.folderspan.data.main.network.CloudDriveExtras
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkDriveExtras
import com.folderspan.service.network.StorageContentStatus
import com.folderspan.service.network.NetworkConnectionConfig
import com.folderspan.ui.components.grid.GridList
import java.util.UUID
import strings.AppStrings
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class StorageContentSectionTest {
    @Test
    fun unavailableHostExposesNoKeyOrEnableAction() = runComposeUiTest {
        setContent {
            MaterialTheme {
                StorageContentSectionContent(StorageContentStatus("", available = false), true, false, "", null,
                    {}, {}, {}, {}, {}, {}, {})
            }
        }
        onNodeWithText(AppStrings.storage_content_unavailable).assertIsDisplayed()
        onNodeWithText(AppStrings.storage_content_create_export).assertDoesNotExist()
        onNodeWithText(AppStrings.storage_content_unlock).assertDoesNotExist()
    }

    @Test
    fun backendWithoutSafeMetadataBlocksCreationAndEnabling() = runComposeUiTest {
        setContent {
            MaterialTheme {
                StorageContentSectionContent(StorageContentStatus("scope"), true, false,
                    "test-recovery-password", null, {}, {}, {}, {}, {}, {}, {})
            }
        }
        onNodeWithText(AppStrings.storage_content_metadata_unsupported).assertIsDisplayed()
        onNodeWithText(AppStrings.storage_content_create_export).assertIsNotEnabled()
        onNodeWithText(AppStrings.storage_content_enable).assertIsNotEnabled()
        onNodeWithText(AppStrings.storage_content_import_verify).assertIsEnabled()
    }

    @Test
    fun verifiedBackupNeedsUnlockAndExplicitConfirmationBeforeEnabling() = runComposeUiTest {
        var status by mutableStateOf(StorageContentStatus("scope", backupVerified = true,
            hasKey = true, metadataProtectionAvailable = true))
        var enabled = 0
        setContent {
            MaterialTheme {
                StorageContentSectionContent(status, true, false, "", null, {}, {}, {},
                    { status = status.copy(unlocked = true) }, {}, {}, { enabled++ })
            }
        }
        onNodeWithText(AppStrings.storage_content_enable).assertIsNotEnabled()
        onNodeWithText(AppStrings.storage_content_unlock).performClick()
        onNodeWithText(AppStrings.storage_content_enable).assertIsEnabled().performClick()
        onNodeWithText(AppStrings.storage_content_enable_confirm_title).assertIsDisplayed()
        assertEquals(0, enabled)
        onNodeWithText(AppStrings.ui_cancel).performClick()
        onNodeWithText(AppStrings.storage_content_enable_confirm_title).assertDoesNotExist()
        assertEquals(0, enabled)
        onNodeWithText(AppStrings.storage_content_enable).performClick()
        onNodeWithText(AppStrings.storage_confirm_action).performClick()
        assertEquals(1, enabled)
        onNodeWithText(AppStrings.storage_content_enable_confirm_title).assertDoesNotExist()
    }

    @Test
    fun everyRequiredEnableConditionIsEnforced() {
        val ready = StorageContentStatus("scope", backupVerified = true, hasKey = true,
            unlocked = true, metadataProtectionAvailable = true)
        for ((status, busy) in listOf(
            ready.copy(metadataProtectionAvailable = false) to false,
            ready.copy(backupVerified = false) to false,
            ready.copy(hasKey = false) to false,
            ready.copy(unlocked = false) to false,
            ready to true,
        )) {
            runComposeUiTest {
                setContent {
                    MaterialTheme {
                        StorageContentSectionContent(status, true, busy, "", null, {}, {}, {}, {}, {}, {}, {})
                    }
                }
                onNodeWithText(AppStrings.storage_content_enable).assertIsNotEnabled()
                onNodeWithText(AppStrings.storage_content_enable_confirm_title).assertDoesNotExist()
            }
        }
    }

    @Test
    fun changingCapabilityDismissesAnUnconfirmedEnableRequest() = runComposeUiTest {
        var status by mutableStateOf(StorageContentStatus("scope", backupVerified = true,
            hasKey = true, unlocked = true, metadataProtectionAvailable = true))
        var enabled = 0
        setContent {
            MaterialTheme {
                StorageContentSectionContent(status, true, false, "", null,
                    {}, {}, {}, {}, {}, {}, { enabled++ })
            }
        }
        onNodeWithText(AppStrings.storage_content_enable).performClick()
        onNodeWithText(AppStrings.storage_content_enable_confirm_title).assertIsDisplayed()
        runOnIdle { status = status.copy(metadataProtectionAvailable = false) }
        onNodeWithText(AppStrings.storage_content_enable_confirm_title).assertDoesNotExist()
        onNodeWithText(AppStrings.storage_content_enable).assertIsNotEnabled()
        assertEquals(0, enabled)
    }

    @Test
    fun backupRecoveryAndLockActionsRemainReachableAcrossWindowSizes() {
        for ((width, height) in listOf(360 to 720, 640 to 360, 720 to 900, 1024 to 768, 1366 to 900, 1600 to 900)) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat())) {
                var password by mutableStateOf("")
                var status by mutableStateOf(StorageContentStatus(
                    "scope", enabled = true, unlocked = true, backupVerified = true, hasKey = true,
                    metadataProtectionAvailable = true))
                var exported = 0
                var imported = 0
                var locked = 0
                var unlocked = 0
                var enabled = 0
                setContent {
                    MaterialTheme {
                        GridList(fixedColumnCount = 1) {
                            item {
                                StorageContentSectionContent(status, true, false, password, null,
                                    { password = it }, { exported++ }, { imported++ },
                                    { unlocked++; status = status.copy(unlocked = true) },
                                    { locked++; status = status.copy(unlocked = false) },
                                    { status = status.copy(enabled = false) },
                                    { enabled++; status = status.copy(enabled = true) })
                            }
                        }
                    }
                }
                onNodeWithText(AppStrings.storage_content_export_backup).performScrollTo()
                    .assertIsDisplayed().assertIsNotEnabled()
                onNodeWithText(AppStrings.storage_content_backup_password).performScrollTo()
                    .assertIsDisplayed().performTextInput("test-recovery-password")
                onNode(hasSetTextAction()).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
                onNodeWithText(AppStrings.storage_content_export_backup).performScrollTo().assertIsDisplayed().performClick()
                onNodeWithText(AppStrings.storage_content_import_verify).performScrollTo().assertIsDisplayed().performClick()
                onNodeWithText(AppStrings.storage_content_lock).performScrollTo().assertIsDisplayed().performClick()
                onNodeWithText(AppStrings.storage_content_unlock).performScrollTo().assertIsDisplayed().performClick()
                assertEquals(1, exported)
                assertEquals(1, imported)
                assertEquals(1, locked)
                assertEquals(1, unlocked)
                onNodeWithText(AppStrings.storage_content_disable).performScrollTo().assertIsDisplayed().performClick()
                onNodeWithText(AppStrings.storage_content_enable).performScrollTo().assertIsDisplayed().performClick()
                onNodeWithText(AppStrings.storage_content_enable_confirm_title).assertIsDisplayed()
                onNodeWithText(AppStrings.storage_confirm_action).assertIsDisplayed().performClick()
                assertEquals(1, enabled)
            }
        }
    }

    @Test
    fun cancellingTheRealRecoveryImportSelectorClearsThePasswordAcrossWindowSizes() {
        for ((width, height) in listOf(360 to 720, 900 to 360, 1600 to 900)) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat())) {
                val config = NetworkConnectionConfig("GoogleDrive", "", "", "",
                    extras = NetworkDriveExtras(cloud = CloudDriveExtras(
                        accountId = "ui-test-account", connectionId = UUID.randomUUID().toString(), rootId = "root")))
                setContent {
                    MaterialTheme {
                        GridList(fixedColumnCount = 1) {
                            item { StorageContentSection(config) }
                        }
                    }
                }
                waitUntil {
                    onAllNodesWithText(AppStrings.storage_content_backup_password).fetchSemanticsNodes().isNotEmpty()
                }
                for ((action, title) in listOf(
                    AppStrings.storage_content_import_verify to AppStrings.storage_content_select_backup_file,
                )) {
                    onNodeWithText(AppStrings.storage_content_backup_password).performScrollTo()
                        .assertIsDisplayed().performTextInput("temporary-recovery-password")
                    onNodeWithText(action).performScrollTo().assertIsDisplayed().performClick()
                    onNodeWithText(title).assertIsDisplayed()
                    onNodeWithText(AppStrings.ui_cancel).assertIsDisplayed().performClick()
                    onNodeWithText(title).assertDoesNotExist()
                    onNode(hasSetTextAction()).assert(
                        SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
                    onNodeWithText(action).performScrollTo().assertIsDisplayed().assertIsNotEnabled()
                }
            }
        }
    }

    @Test
    fun contentKeyManagementRequiresTheSavedExactExplicitScope() {
        val cloud = CloudDriveExtras(accountId = "account", connectionId = "connection", rootId = "root")
        val network = Network("drive", "/", "GoogleDrive", "", "", "", extras = NetworkDriveExtras(cloud = cloud))
        val values = StorageFormValues(name = "drive", account = "account", connection = "connection", root = "root")
        assertNotNull(storageContentConfigForForm("GoogleDrive", values, network))
        assertNull(storageContentConfigForForm("GoogleDrive", values, null))
        assertNull(storageContentConfigForForm("GoogleDrive", values.copy(root = "other"), network))
        assertNull(storageContentConfigForForm("GoogleDrive", values.copy(account = "other"), network))
        assertNull(storageContentConfigForForm("GoogleDrive", values.copy(connection = "other"), network))
        assertNull(storageContentConfigForForm("GoogleDrive", values.copy(root = ""), network))
    }
}
