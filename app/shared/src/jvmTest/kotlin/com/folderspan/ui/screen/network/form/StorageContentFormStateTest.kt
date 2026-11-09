package com.folderspan.ui.screen.network.form

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.mutableStateOf
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.network.CloudDriveExtras
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkDriveExtras
import com.folderspan.data.main.network.StorageContentLocationReference
import com.folderspan.service.network.*
import com.folderspan.service.webui.WebUiAttachment
import kotlinx.coroutines.*
import strings.AppStrings
import kotlin.test.*

internal class PasswordContentOperations(
    var location: StorageContentLocationStatus = StorageContentLocationStatus(available = true, writable = true),
) : StorageContentOperations by StorageContentPlatform {
    val events = mutableListOf<String>()
    val locationReference = StorageContentLocationReference(root = StoragePath("/"), vaultId = "f05ab1e5-aeab-43f9-b123-508994e63cba")
    var unlocked = false
    var receivedPassword = ""
    var setupConnectionId = ""
    var setupFailure: Throwable? = null
    var unlockFailure: Throwable? = null
    var inspectFailure: Throwable? = null
    var setupAction: (suspend () -> Unit)? = null

    override suspend fun inspectPasswordLocation(config: NetworkConnectionConfig): Result<StorageContentLocationStatus> {
        events += "inspect"
        return inspectFailure?.let { Result.failure(it) } ?: Result.success(location)
    }
    override suspend fun status(config: NetworkConnectionConfig) = Result.success(
        StorageContentStatus("test", enabled = config.extras.contentEncryption?.enabled == true,
            unlocked = unlocked, hasKey = true, available = true, metadataProtectionAvailable = true))
    override suspend fun setupPassword(config: NetworkConnectionConfig, password: CharArray): Result<StorageContentLocationReference> {
        events += "setup"
        setupConnectionId = config.extras.cloud.connectionId
        receivedPassword = password.concatToString()
        setupAction?.invoke()
        return setupFailure?.let { Result.failure(it) } ?: Result.success(locationReference).also { unlocked = true }
    }
    override suspend fun unlockPassword(config: NetworkConnectionConfig, password: CharArray): Result<Unit> {
        events += "unlock"
        receivedPassword = password.concatToString()
        return unlockFailure?.let { Result.failure(it) } ?: Result.success(Unit).also { unlocked = true }
    }
    override suspend fun setEnabled(config: NetworkConnectionConfig, enabled: Boolean): Result<Unit> {
        events += "enabled:$enabled"
        return Result.success(Unit)
    }
    override suspend fun lock(config: NetworkConnectionConfig): Result<Unit> {
        events += "lock"
        unlocked = false
        return Result.success(Unit)
    }
}

internal fun passwordTestNetwork(reference: StorageContentLocationReference? = null) =
    Network("Server", "/", "FTP", "nas.example.test", "demo", "connection-password",
        extras = NetworkDriveExtras(contentEncryption = reference))

internal fun passwordTestState(operations: PasswordContentOperations, existing: Boolean = false): StorageContentFormState {
    val network = passwordTestNetwork(if (existing) operations.locationReference else null)
    return StorageContentFormState("FTP", network.connectionConfig(), mutableStateOf(false), operations)
}

class StorageContentFormStateTest {
    @Test
    fun newPasswordIsValidatedAndInitializedOnlyWhenSaving() = runBlocking {
        val operations = PasswordContentOperations()
        val state = passwordTestState(operations)
        state.inspect()
        state.changeEnabled(true)
        state.confirmPassword()
        assertEquals(AppStrings.storage_content_password_required, state.validationMessage)
        state.editPassword("too short")
        state.editConfirmation("too short")
        state.confirmPassword()
        assertEquals(AppStrings.storage_content_password_length, state.validationMessage)
        state.editPassword("  content password  ")
        state.editConfirmation("different content")
        state.confirmPassword()
        assertEquals(AppStrings.storage_content_password_mismatch, state.validationMessage)
        state.editConfirmation("  content password  ")
        state.confirmPassword()
        assertTrue(state.enabled)
        assertTrue(state.passwordReady)
        assertEquals("", state.password)
        assertEquals(listOf("inspect"), operations.events)
        state.save(passwordTestNetwork()) {
            operations.events += "persist"
            assertEquals(operations.locationReference.copy(enabled = true), it.extras.contentEncryption)
            assertEquals("connection-password", it.password)
        }
        assertEquals("  content password  ", operations.receivedPassword)
        assertEquals(listOf("inspect", "setup", "persist"), operations.events)
        assertFalse(state.passwordReady)
    }

    @Test
    fun setupFailureNeverPersistsAPlaintextConnection() = runBlocking {
        val operations = PasswordContentOperations().apply {
            setupFailure = StorageContentException(StorageContentErrorCode.UncertainResult, "private backend detail")
        }
        val state = passwordTestState(operations)
        state.inspect()
        state.changeEnabled(true)
        state.editPassword("content password")
        state.editConfirmation("content password")
        state.confirmPassword()
        assertFailsWith<IllegalStateException> { state.save(passwordTestNetwork()) { fail("Must not persist") } }
        assertEquals(AppStrings.storage_content_result_uncertain, state.message)
        assertFalse(state.passwordReady)
        assertEquals("", state.password)
    }

    @Test
    fun localPersistenceFailureKeepsInitializedReferenceAndRetriesWithoutSetup() = runBlocking {
        val operations = PasswordContentOperations()
        val state = passwordTestState(operations)
        state.inspect()
        state.changeEnabled(true)
        state.editPassword("content password")
        state.editConfirmation("content password")
        state.confirmPassword()
        assertFailsWith<IllegalStateException> { state.save(passwordTestNetwork()) { error("database failed") } }
        assertEquals(operations.locationReference, state.reference)
        state.save(passwordTestNetwork()) { operations.events += "persist" }
        assertEquals(listOf("inspect", "setup", "enabled:true", "persist"), operations.events)
        assertFalse(state.passwordReady)
    }

    @Test
    fun existingLocationAcceptsItsOriginalShortPasswordAndClearsSubmittedInputs() = runBlocking {
        val operations = PasswordContentOperations()
        operations.location = operations.location.copy(reference = operations.locationReference)
        val state = passwordTestState(operations, existing = true)
        state.inspect()
        state.changeEnabled(true)
        state.editPassword(" x ")
        state.confirmPassword()
        assertEquals(" x ", operations.receivedPassword)
        assertEquals("", state.password)
        assertFalse(state.dialogVisible)
        assertTrue(state.enabled)
        assertFalse(state.passwordReady)
        state.save(passwordTestNetwork()) { operations.events += "persist" }
        assertEquals(listOf("inspect", "unlock", "enabled:true", "persist"), operations.events)
    }

    @Test
    fun failedUnlockUsesLocalizedHonestErrorAndClearsPassword() = runBlocking {
        val operations = PasswordContentOperations().apply {
            location = location.copy(reference = locationReference)
            unlockFailure = StorageContentException(StorageContentErrorCode.UnlockFailed, "english secret backend error")
        }
        val state = passwordTestState(operations, existing = true)
        state.inspect()
        state.changeEnabled(true)
        state.editPassword("wrong")
        state.confirmPassword()
        assertEquals(AppStrings.storage_content_password_unlock_failed, state.validationMessage)
        assertEquals("", state.password)
        assertTrue(state.dialogVisible)
        assertFalse(state.enabled)
    }

    @Test
    fun cancellingOrChangingTargetDestroysTheDraftWithoutWriting() = runBlocking {
        val operations = PasswordContentOperations()
        val state = passwordTestState(operations)
        state.inspect()
        state.changeEnabled(true)
        state.editPassword("content password")
        state.editConfirmation("content password")
        state.cancelPassword()
        assertFalse(state.enabled)
        assertEquals("", state.password)
        assertEquals("", state.confirmation)
        state.changeEnabled(true)
        state.editPassword("content password")
        state.editConfirmation("content password")
        state.confirmPassword()
        state.openPassword()
        state.cancelPassword()
        assertFalse(state.enabled)
        assertFalse(state.passwordReady)
        state.changeEnabled(true)
        state.editPassword("content password")
        state.editConfirmation("content password")
        state.confirmPassword()
        state.invalidate()
        assertFalse(state.passwordReady)
        assertFailsWith<CancellationException> { state.save(passwordTestNetwork()) { fail("Stale target") } }
        assertEquals(listOf("inspect"), operations.events)
    }

    @Test
    fun lateSetupAfterTargetChangeLocksItsOldReferenceAndDoesNotPersist() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val operations = PasswordContentOperations().apply {
            setupAction = { withContext(NonCancellable) { entered.complete(Unit); release.await() } }
        }
        val state = passwordTestState(operations)
        state.inspect()
        state.changeEnabled(true)
        state.editPassword("content password")
        state.editConfirmation("content password")
        state.confirmPassword()
        val save = launch { state.save(passwordTestNetwork()) { fail("Stale target must not persist") } }
        entered.await()
        state.invalidate()
        release.complete(Unit)
        save.join()
        assertTrue(save.isCancelled)
        assertEquals(listOf("inspect", "setup", "lock"), operations.events)
        assertFalse(state.passwordReady)
    }

    @Test
    fun readOnlyUnavailableAndDamagedLocationsCannotEnableNewWrites() = runBlocking {
        for (location in listOf(
            StorageContentLocationStatus(available = false),
            StorageContentLocationStatus(available = true, writable = false),
        )) {
            val state = passwordTestState(PasswordContentOperations(location))
            state.inspect()
            state.changeEnabled(true)
            assertFalse(state.enabled)
            assertFalse(state.dialogVisible)
        }
        val operations = PasswordContentOperations().apply {
            inspectFailure = StorageContentException(StorageContentErrorCode.DamagedLocation, "damaged")
        }
        val state = passwordTestState(operations)
        state.inspect()
        state.changeEnabled(true)
        assertFalse(state.dialogVisible)
        assertEquals(AppStrings.storage_content_location_damaged, state.message)
        assertEquals(listOf("inspect"), operations.events)
    }

    @Test
    fun testingConnectionOnlyReadsAndInspectsWithoutInitializingOrPersistingDraft() = runBlocking {
        val operations = PasswordContentOperations()
        val draft = passwordTestState(operations)
        draft.inspect()
        draft.changeEnabled(true)
        draft.editPassword("content password")
        draft.editConfirmation("content password")
        draft.confirmPassword()
        val fake = object : Network("Server", "/", "FTP", "nas.example.test", "demo", "connection-password") {
            override suspend fun getList(path: String, requestId: String?, batchId: String?): Result<List<FileSimpleInfo>> {
                operations.events += "connection-read"
                return Result.success(emptyList())
            }
            override suspend fun close() { operations.events += "connection-close" }
        }
        val snackbar = SnackbarHostState()
        val form = StorageFormState("FTP", mutableStateOf(StorageFormValues(server = "nas.example.test", username = "demo")),
            mutableStateOf("connection-password"), false, this, snackbar, networkFactory = { _, _, _ -> fake }) {
            fail("Testing must never persist a connection")
        }
        form.content = draft
        form.testConnection()
        withTimeout(5000) { while (snackbar.currentSnackbarData == null) yield() }
        snackbar.currentSnackbarData?.dismiss()
        withTimeout(5000) { while (form.busy) yield() }
        assertEquals(listOf("inspect", "connection-read", "inspect", "connection-close"), operations.events)
        assertTrue(draft.passwordReady)
        assertTrue(draft.enabled)
    }

    @Test
    fun runtimeReconnectDiscardsPendingPasswordBeforeAnyWrite() = runBlocking {
        val operations = PasswordContentOperations()
        val state = passwordTestState(operations)
        state.inspect()
        state.changeEnabled(true)
        state.editPassword("content password")
        state.editConfirmation("content password")
        state.confirmPassword()
        WebUiAttachment.reset()
        assertFailsWith<CancellationException> { state.save(passwordTestNetwork()) { fail("Stale Runtime") } }
        assertFalse(state.passwordReady)
        assertEquals("", state.password)
        assertEquals(listOf("inspect"), operations.events)
    }

    @Test
    fun displayNameKeepsReferenceButTargetAndAccountChangesDiscardIt() {
        val reference = PasswordContentOperations().locationReference
        val old = passwordTestNetwork(reference)
        val renamed = Network("New name", old.pathSeparator, old.protocol, old.host, old.username, old.password)
        assertEquals(reference, storageContentConfigForForm(renamed, old)?.extras?.contentEncryption)
        val other = Network("Other", "/", "FTP", "other.example.test", "demo", "connection-password")
        assertNull(storageContentConfigForForm(other, old)?.extras?.contentEncryption)
        val cloud = CloudDriveExtras(accountId = "old-account", connectionId = "connection", rootId = "root")
        val oldCloud = Network("Drive", "/", "GoogleDrive", "", "", "",
            extras = NetworkDriveExtras(cloud = cloud, contentEncryption = reference))
        val otherAccount = Network("Drive", "/", "GoogleDrive", "", "", "",
            extras = NetworkDriveExtras(cloud = cloud.copy(accountId = "new-account")))
        assertNull(storageContentConfigForForm(otherAccount, oldCloud)?.extras?.contentEncryption)
        assertNull(storageContentConfigForForm(Network("HTTP", "/", "HttpDirectory", "https://example.test", "", "")))
    }
}
