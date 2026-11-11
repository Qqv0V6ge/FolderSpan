package com.folderspan.ui.screen.network.form

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.StorageContentLocationReference
import com.folderspan.service.network.*
import com.folderspan.service.webui.WebUiAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import strings.AppStrings

internal val contentEncryptionProtocols = setOf("FTP", "SFTP", "SMB", "NFS", "WebDav", "S3",
    "GoogleDrive", "Dropbox", "Nextcloud", "Seafile")

internal fun storageContentRuntimeKey(): String =
    WebUiAttachment.target?.httpUrl("/").orEmpty() + "|" + WebUiAttachment.sessionToken + "|" + WebUiAttachment.sessionGeneration

private fun NetworkConnectionConfig.withoutContentReference() =
    copy(extras = extras.copy(contentEncryption = null))

private fun NetworkConnectionConfig.remoteTarget() =
    copy(extras = extras.copy(contentEncryption = null, cloud = extras.cloud.copy(connectionId = "")))

internal fun storageContentConfigForForm(network: Network?, existing: Network? = null, connectionId: String = ""): NetworkConnectionConfig? {
    val config = network?.connectionConfig()?.takeIf { it.protocol in contentEncryptionProtocols } ?: return null
    val old = existing?.connectionConfig()
    return config.copy(extras = config.extras.copy(
        cloud = config.extras.cloud.copy(connectionId = config.extras.cloud.connectionId.ifEmpty {
            old?.extras?.cloud?.connectionId.orEmpty().ifEmpty { connectionId }
        }),
        contentEncryption = old?.extras?.contentEncryption?.takeIf {
            old.remoteTarget() == config.remoteTarget()
        }))
}

private fun Network.withConnectionId(connectionId: String): Network =
    Network(name, pathSeparator, protocol, host, username, password, pinned,
        extras.copy(cloud = extras.cloud.copy(connectionId = connectionId)))

private fun Network.withContentReference(reference: StorageContentLocationReference?): Network =
    Network(name, pathSeparator, protocol, host, username, password, pinned,
        extras.copy(contentEncryption = reference))

internal fun storageContentFailureMessage(failure: Throwable): String = when ((failure as? StorageContentException)?.code) {
    StorageContentErrorCode.Unavailable -> AppStrings.storage_content_unavailable
    StorageContentErrorCode.Locked -> AppStrings.storage_content_password_required
    StorageContentErrorCode.UnlockFailed -> AppStrings.storage_content_password_unlock_failed
    StorageContentErrorCode.UnsupportedFormat -> AppStrings.storage_content_format_unsupported
    StorageContentErrorCode.DamagedLocation -> AppStrings.storage_content_location_damaged
    StorageContentErrorCode.InitializationConflict -> AppStrings.storage_content_initialization_conflict
    StorageContentErrorCode.ReadOnly -> AppStrings.ui_read_only
    StorageContentErrorCode.UncertainResult -> AppStrings.storage_content_result_uncertain
    StorageContentErrorCode.Conflict -> AppStrings.storage_content_location_conflict
    StorageContentErrorCode.SourceChanged -> AppStrings.storage_content_target_changed
    null -> AppStrings.storage_content_action_failed
}

@Stable
internal class StorageContentFormState(
    val protocol: String,
    val config: NetworkConnectionConfig?,
    private val enabledState: MutableState<Boolean>,
    private val operations: StorageContentOperations = StorageContentPlatform,
    private val runtime: String = storageContentRuntimeKey(),
    private val onInvalidate: () -> Unit = {},
) {
    var enabled: Boolean
        get() = enabledState.value
        private set(value) { enabledState.value = value }
    var location by mutableStateOf<StorageContentLocationStatus?>(null)
        private set
    var reference by mutableStateOf(config?.extras?.contentEncryption)
        private set
    var status by mutableStateOf<StorageContentStatus?>(null)
        private set
    var password by mutableStateOf("")
        private set
    var confirmation by mutableStateOf("")
        private set
    var dialogVisible by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var validationMessage by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var pendingPassword = ""
    private var active = true
    private var saved = false
    private var enableAfterDialog = false
    private var previousEnabled = enabled
    private var saveJob: Job? = null
    private var pendingLock: NetworkConnectionConfig? = null

    val supportedProtocol get() = protocol in contentEncryptionProtocols
    val existingLocation get() = reference != null
    val canConfigure get() = location?.available == true && location?.writable == true
    val canUnlock get() = location?.available == true && reference != null
    val passwordReady get() = pendingPassword.isNotEmpty()

    private fun current() {
        if (!active || runtime != storageContentRuntimeKey()) {
            invalidate(notify = false)
            throw CancellationException(AppStrings.storage_content_target_changed)
        }
    }

    private fun configured(reference: StorageContentLocationReference): NetworkConnectionConfig =
        checkNotNull(config).copy(extras = config.extras.copy(contentEncryption = reference))

    suspend fun inspect() {
        if (config == null || !supportedProtocol) return
        current()
        busy = true
        message = null
        try {
            val result = operations.inspectPasswordLocation(config).getOrThrow()
            current()
            location = result
            reference = result.reference ?: reference
            status = reference?.let { operations.status(configured(it)).getOrThrow() }
            current()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Throwable) { if (active) message = storageContentFailureMessage(failure) }
        finally { busy = false }
    }

    fun changeEnabled(value: Boolean) {
        if (!active || busy) return
        if (!value) {
            enabled = false
            clearPasswords()
            return
        }
        if (!canConfigure) return
        if (status?.unlocked == true && reference != null || pendingPassword.isNotEmpty()) enabled = true
        else openPassword(enable = true)
    }

    fun openPassword(enable: Boolean = reference == null || enabled) {
        if (!active || busy || !(canConfigure || canUnlock)) return
        previousEnabled = enabled
        enableAfterDialog = enable
        password = ""
        confirmation = ""
        validationMessage = null
        message = null
        dialogVisible = true
    }

    fun editPassword(value: String) { if (!busy && active) { password = value; validationMessage = null } }
    fun editConfirmation(value: String) { if (!busy && active) { confirmation = value; validationMessage = null } }

    fun cancelPassword() {
        if (busy) return
        dialogVisible = false
        enabled = previousEnabled && reference != null
        clearPasswords()
        validationMessage = null
    }

    suspend fun confirmPassword() {
        current()
        if (busy || !dialogVisible) return
        val error = when {
            password.isEmpty() -> AppStrings.storage_content_password_required
            password.length > 1024 || !existingLocation && password.length < 12 -> AppStrings.storage_content_password_length
            !existingLocation && password != confirmation -> AppStrings.storage_content_password_mismatch
            else -> null
        }
        if (error != null) { validationMessage = error; return }
        if (!existingLocation) {
            pendingPassword = password
            enabled = enableAfterDialog
            password = ""
            confirmation = ""
            dialogVisible = false
            return
        }
        busy = true
        val pass = password.toCharArray()
        val selected = checkNotNull(reference)
        try {
            operations.unlockPassword(configured(selected), pass).getOrThrow()
            current()
            status = operations.status(configured(selected)).getOrThrow()
            current()
            enabled = enableAfterDialog
            dialogVisible = false
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Throwable) { if (active) validationMessage = storageContentFailureMessage(failure) }
        finally {
            pass.fill('\u0000')
            if (!active && runtime == storageContentRuntimeKey()) withContext(NonCancellable) {
                withTimeoutOrNull(3500) { operations.lock(configured(selected)) }
            }
            password = ""
            confirmation = ""
            busy = false
        }
    }

    suspend fun save(network: Network, persist: suspend (Network) -> Unit) {
        current()
        val connection = if (network.extras.cloud.connectionId.isEmpty())
            network.withConnectionId(config?.extras?.cloud?.connectionId.orEmpty()) else network
        check(connection.connectionConfig().withoutContentReference() == config?.withoutContentReference()) {
            AppStrings.storage_content_target_changed
        }
        saveJob = currentCoroutineContext().job
        busy = true
        message = null
        try {
            var selected = reference
            if (enabled) {
                check(canConfigure) { AppStrings.storage_content_unavailable }
                if (pendingPassword.isNotEmpty()) {
                    val pass = pendingPassword.toCharArray()
                    try {
                        val root = selected?.root ?: checkNotNull(location).root
                        val candidate = selected ?: StorageContentLocationReference(root = root)
                        selected = operations.setupPassword(configured(candidate), pass).getOrThrow()
                        current()
                        reference = selected
                        status = operations.status(configured(checkNotNull(selected))).getOrThrow()
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Throwable) {
                        message = storageContentFailureMessage(failure)
                        error(checkNotNull(message))
                    } finally {
                        pass.fill('\u0000')
                        if (!active && selected != null && runtime == storageContentRuntimeKey()) withContext(NonCancellable) {
                            withTimeoutOrNull(3500) { operations.lock(configured(selected)) }
                        }
                    }
                } else {
                    check(selected != null && status?.unlocked == true) { AppStrings.storage_content_password_required }
                    try { operations.setEnabled(configured(checkNotNull(selected).copy(enabled = true)), true).getOrThrow() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Throwable) {
                        message = storageContentFailureMessage(failure)
                        error(checkNotNull(message))
                    }
                }
            }
            current()
            val selectedReference = selected?.copy(enabled = enabled)
            val persistedConnection = if (selectedReference == null) network else connection
            persist(persistedConnection.withContentReference(selectedReference))
            current()
            saved = true
        } finally {
            clearPasswords()
            saveJob = null
            busy = false
        }
    }

    fun invalidate() = invalidate(notify = true)

    private fun invalidate(notify: Boolean) {
        if (!active) return
        pendingLock = if (!saved) reference?.let(::configured) else null
        active = false
        saveJob?.cancel()
        status = null
        dialogVisible = false
        clearPasswords()
        if (notify) onInvalidate()
    }

    fun detach(): NetworkConnectionConfig? {
        invalidate(notify = false)
        return pendingLock
    }

    private fun clearPasswords() {
        password = ""
        confirmation = ""
        pendingPassword = ""
    }
}

@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun rememberStorageContentFormState(
    protocol: String,
    network: Network?,
    existing: Network? = null,
    operations: StorageContentOperations = StorageContentPlatform,
): StorageContentFormState {
    val localConnectionId = rememberSaveable(protocol, existing?.extras?.cloud?.connectionId) { Uuid.random().toString() }
    val config = storageContentConfigForForm(network, existing, localConnectionId)
    val runtime = storageContentRuntimeKey()
    var revision by remember(protocol) { mutableIntStateOf(0) }
    val enabled = remember(protocol, config, runtime, revision) { mutableStateOf(config?.extras?.contentEncryption?.enabled == true) }
    val state = remember(protocol, config, runtime, operations, revision) {
        StorageContentFormState(protocol, config, enabled, operations, runtime) { revision++ }
    }
    LaunchedEffect(state) { state.inspect() }
    DisposableEffect(state) {
        onDispose {
            val previous = state.detach()
            if (previous != null && runtime == storageContentRuntimeKey()) CoroutineScope(Dispatchers.Default).launch {
                if (runtime == storageContentRuntimeKey()) withTimeoutOrNull(3500) { operations.lock(previous) }
            }
        }
    }
    return state
}
