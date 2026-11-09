package com.folderspan.ui.screen.network.form

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import com.folderspan.data.main.network.Network
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import com.folderspan.service.network.StorageContentLocationStatus
import com.folderspan.service.network.StorageContentException
import com.folderspan.service.network.StorageContentErrorCode
import androidx.compose.ui.text.AnnotatedString
import com.folderspan.ui.components.grid.GridList
import kotlinx.coroutines.runBlocking
import strings.AppStrings
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class StorageContentSectionTest {
    @Test
    fun newPasswordDialogRequiresConfirmationAndKeepsThePasswordHiddenAcrossWindowSizes() {
        for ((width, height) in listOf(360 to 720, 900 to 360, 1600 to 900)) {
            runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat())) {
                val operations = PasswordContentOperations()
                val state = passwordTestState(operations)
                runBlocking { state.inspect() }
                setContent {
                    MaterialTheme {
                        Surface(Modifier.fillMaxSize()) {
                            GridList(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), fixedColumnCount = 1) {
                                item { StorageContentSection(state) }
                            }
                        }
                    }
                }
                onNodeWithTag("storage-content-toggle").assertIsOff().performClick()
                onNodeWithText(AppStrings.storage_content_set_password_title).assertIsDisplayed()
                onNodeWithTag("storage-content-password-input").performScrollTo().performTextInput("content password")
                onNodeWithTag("storage-content-password-input").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
                onNodeWithTag("storage-content-password-confirmation").performScrollTo().performTextInput("content password")
                val evidence = File("build/network-content-ui-evidence/new-password-${width}x${height}.png")
                evidence.parentFile.mkdirs()
                ImageIO.write(onAllNodes(isRoot())[1].captureToImage().toAwtImage(), "png", evidence)
                onNodeWithText(AppStrings.ui_confirm).assertIsDisplayed().performClick()
                onNodeWithTag("storage-content-password-dialog").assertDoesNotExist()
                onNodeWithText(AppStrings.storage_content_password_ready).assertIsDisplayed()
                onNodeWithTag("storage-content-toggle").assertIsOn()
                assertEquals(listOf("inspect"), operations.events)
                assertEquals("", state.password)
                assertEquals("", state.confirmation)
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png",
                    File("build/network-content-ui-evidence/pending-${width}x${height}.png"))
            }
        }
    }

    @Test
    fun existingLocationShowsOnlyOnePasswordAndClearsItAfterUnlock() = runSkikoComposeUiTest(size = Size(390f, 844f)) {
        val operations = PasswordContentOperations().apply { location = location.copy(reference = locationReference) }
        val state = passwordTestState(operations, existing = true)
        runBlocking { state.inspect() }
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    GridList(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), fixedColumnCount = 1) {
                        item { StorageContentSection(state) }
                    }
                }
            }
        }
        onNodeWithText(AppStrings.storage_content_password_locked).performClick()
        onNodeWithText(AppStrings.storage_content_unlock_title).assertIsDisplayed()
        onNodeWithTag("storage-content-password-confirmation").assertDoesNotExist()
        onNodeWithTag("storage-content-password-input").performTextInput("x")
        val evidence = File("build/network-content-ui-evidence/unlock-password-390x844.png")
        evidence.parentFile.mkdirs()
        ImageIO.write(onAllNodes(isRoot())[1].captureToImage().toAwtImage(), "png", evidence)
        onNodeWithText(AppStrings.storage_content_unlock_action).performClick()
        onNodeWithTag("storage-content-password-dialog").assertDoesNotExist()
        onNodeWithText(AppStrings.storage_content_password_unlocked).assertIsDisplayed()
        assertEquals("", state.password)
        assertEquals(listOf("inspect", "unlock"), operations.events)
    }

    @Test
    fun cancelDestroysDraftAndLeavesEncryptionOff() = runSkikoComposeUiTest(size = Size(360f, 720f)) {
        val operations = PasswordContentOperations()
        val state = passwordTestState(operations)
        runBlocking { state.inspect() }
        setContent { MaterialTheme { StorageContentSection(state) } }
        onNodeWithTag("storage-content-toggle").performClick()
        onNodeWithTag("storage-content-password-input").performTextInput("temporary password")
        onNodeWithText(AppStrings.ui_cancel).performClick()
        onNodeWithTag("storage-content-toggle").assertIsOff()
        onNodeWithTag("storage-content-password-dialog").assertDoesNotExist()
        assertEquals("", state.password)
        assertEquals("", state.confirmation)
        assertFalse(state.passwordReady)
        assertEquals(listOf("inspect"), operations.events)
    }

    @Test
    fun dialogShowsEmptyShortAndMismatchedPasswordErrorsWithoutSubmitting() = runSkikoComposeUiTest(size = Size(390f, 844f)) {
        val operations = PasswordContentOperations()
        val state = passwordTestState(operations)
        runBlocking { state.inspect() }
        setContent { MaterialTheme { StorageContentSection(state) } }
        onNodeWithTag("storage-content-toggle").performClick()
        onNodeWithText(AppStrings.ui_confirm).performClick()
        onNodeWithText(AppStrings.storage_content_password_required).assertIsDisplayed()
        onNodeWithTag("storage-content-password-input").performTextInput("short")
        onNodeWithTag("storage-content-password-confirmation").performTextInput("short")
        onNodeWithText(AppStrings.ui_confirm).performClick()
        onAllNodesWithText(AppStrings.storage_content_password_length).assertCountEquals(2)
        onNodeWithTag("storage-content-password-input").performTextReplacement("content password")
        onNodeWithTag("storage-content-password-confirmation").performTextReplacement("another password")
        onNodeWithText(AppStrings.ui_confirm).performClick()
        onNodeWithText(AppStrings.storage_content_password_mismatch).assertIsDisplayed()
        assertEquals(listOf("inspect"), operations.events)
        onNodeWithText(AppStrings.ui_cancel).performClick()
        assertEquals("", state.password)
        assertEquals("", state.confirmation)
    }

    @Test
    fun wrongExistingPasswordClearsTheFieldAndLeavesTheDialogRetryable() = runSkikoComposeUiTest(size = Size(390f, 844f)) {
        val operations = PasswordContentOperations().apply {
            location = location.copy(reference = locationReference)
            unlockFailure = StorageContentException(StorageContentErrorCode.UnlockFailed, "backend detail")
        }
        val state = passwordTestState(operations, existing = true)
        runBlocking { state.inspect() }
        setContent { MaterialTheme { StorageContentSection(state) } }
        onNodeWithTag("storage-content-password-entry").performClick()
        onNodeWithTag("storage-content-password-input").performTextInput("wrong")
        onNodeWithText(AppStrings.storage_content_unlock_action).performClick()
        onNodeWithText(AppStrings.storage_content_password_unlock_failed).assertIsDisplayed()
        onNodeWithTag("storage-content-password-input").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        onNodeWithTag("storage-content-password-confirmation").assertDoesNotExist()
        onNodeWithText(AppStrings.storage_content_unlock_action).assertIsEnabled()
        onNodeWithText(AppStrings.ui_cancel).performClick()
        assertFalse(state.enabled)
        assertEquals(listOf("inspect", "unlock"), operations.events)
    }

    @Test
    fun twoNewFormsForTheSameHostAndVaultHaveSeparateStableAuthorizationOwners() = runSkikoComposeUiTest(size = Size(390f, 844f)) {
        val firstOps = PasswordContentOperations().apply { location = location.copy(reference = locationReference) }
        val secondOps = PasswordContentOperations().apply { location = location.copy(reference = locationReference) }
        lateinit var first: StorageContentFormState
        lateinit var second: StorageContentFormState
        var displayName by mutableStateOf("Server")
        setContent {
            val network = Network(displayName, "/", "FTP", "nas.example.test", "demo", "connection-password")
            first = rememberStorageContentFormState("FTP", network, operations = firstOps)
            second = rememberStorageContentFormState("FTP", network, operations = secondOps)
        }
        waitUntil { first.reference != null && second.reference != null }
        lateinit var firstId: String
        runOnIdle {
            firstId = first.config!!.extras.cloud.connectionId
            val secondId = second.config!!.extras.cloud.connectionId
            assertTrue(firstId.isNotBlank())
            assertTrue(secondId.isNotBlank())
            assertNotEquals(firstId, secondId)
            assertEquals(first.reference?.vaultId, second.reference?.vaultId)
            displayName = "Renamed display label"
        }
        runOnIdle { assertEquals(firstId, first.config!!.extras.cloud.connectionId) }
    }

    @Test
    fun ordinarySaveKeepsItsExtrasWhileSetupAndEditShareOnePersistedOwnerId() = runSkikoComposeUiTest(size = Size(390f, 844f)) {
        val ordinaryOps = PasswordContentOperations()
        val encryptedOps = PasswordContentOperations()
        lateinit var ordinary: StorageContentFormState
        lateinit var encrypted: StorageContentFormState
        lateinit var edited: StorageContentFormState
        var existing by mutableStateOf<Network?>(null)
        setContent {
            val saved = existing
            if (saved == null) {
                ordinary = rememberStorageContentFormState("FTP", passwordTestNetwork(), operations = ordinaryOps)
                encrypted = rememberStorageContentFormState("FTP", passwordTestNetwork(), operations = encryptedOps)
            } else {
                val values = Network("Edited label", saved.pathSeparator, saved.protocol, saved.host, saved.username,
                    saved.password, saved.pinned, saved.extras.copy(contentEncryption = null))
                edited = rememberStorageContentFormState("FTP", values, saved, encryptedOps)
            }
        }
        waitUntil { ordinary.location != null && encrypted.location != null }
        lateinit var savedEncrypted: Network
        runOnIdle {
            runBlocking {
                ordinary.save(passwordTestNetwork()) {
                    assertEquals("", it.extras.cloud.connectionId)
                    assertNull(it.extras.contentEncryption)
                }
                encrypted.changeEnabled(true)
                encrypted.editPassword("content password")
                encrypted.editConfirmation("content password")
                encrypted.confirmPassword()
                encrypted.save(passwordTestNetwork()) { savedEncrypted = it }
            }
            assertEquals(encrypted.config!!.extras.cloud.connectionId, encryptedOps.setupConnectionId)
            assertEquals(encryptedOps.setupConnectionId, savedEncrypted.extras.cloud.connectionId)
            assertTrue(savedEncrypted.extras.cloud.connectionId.isNotBlank())
            existing = savedEncrypted
        }
        runOnIdle {
            assertEquals(savedEncrypted.extras.cloud.connectionId, edited.config!!.extras.cloud.connectionId)
            assertEquals(savedEncrypted.extras.contentEncryption?.vaultId, edited.config!!.extras.contentEncryption?.vaultId)
        }
    }

    @Test
    fun readOnlyAndUnavailableHostsOfferNoEnableAction() {
        for (location in listOf(
            StorageContentLocationStatus(available = false),
            StorageContentLocationStatus(available = true, writable = false),
        )) runSkikoComposeUiTest(size = Size(360f, 720f)) {
            val state = passwordTestState(PasswordContentOperations(location))
            runBlocking { state.inspect() }
            setContent { MaterialTheme { StorageContentSection(state) } }
            onNodeWithTag("storage-content-toggle").assertDoesNotExist()
            onNodeWithTag("storage-content-password-entry").assertDoesNotExist()
            onNodeWithText(if (location.available) AppStrings.ui_read_only else AppStrings.storage_content_unavailable).assertIsDisplayed()
        }
    }
}
