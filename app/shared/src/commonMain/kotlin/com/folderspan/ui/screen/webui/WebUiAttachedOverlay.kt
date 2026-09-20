package com.folderspan.ui.screen.webui

import strings.AppStrings

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import com.folderspan.ui.components.status.StatusWidget
import com.folderspan.ui.effects.OnAppResumeEffect
import com.folderspan.service.webui.DEFAULT_WEB_UI_ADDRESS
import com.folderspan.service.webui.WebUiRuntimeAddress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.service.webui.WebUiBrowserHttp
import com.folderspan.service.webui.WebUiMode
import com.folderspan.service.webui.WebUiRemoteClient
import com.folderspan.service.webui.WebUiDevicesSnapshot
import com.folderspan.service.webui.WebUiIntent
import com.folderspan.service.webui.WebUiIntentType
import com.folderspan.data.main.device.DeviceConnectType
import com.folderspan.ui.components.dialog.DeviceRoleSelectionDialog
import com.folderspan.ui.components.model.DeviceRoleOptionUiState
import com.folderspan.ui.components.model.DeviceRoleOptionsUiState
import com.folderspan.ui.components.fields.PasswordOutlinedTextField
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.settings.SettingsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun WebUiAttachedOverlay() {
    if (!WebUiAttachment.isAttached) return
    val fileState = koinInject<FileState>()
    val settingsState = koinInject<SettingsState>()
    val client = remember(fileState, settingsState) {
        WebUiRemoteClient(fileState, settingsState).also { remote ->
            WebUiAttachment.host = remote
        }
    }
    val signedIn = WebUiAttachment.hasSession
    val connected = WebUiAttachment.connected
    val showLogin = WebUiAttachment.showConnectionDialog
    var address by remember(showLogin) {
        mutableStateOf(
            WebUiAttachment.target?.origin
                ?: WebUiBrowserHttp.selectedTarget()?.takeIf(String::isNotBlank)
                ?: DEFAULT_WEB_UI_ADDRESS,
        )
    }
    var secret by remember(showLogin) { mutableStateOf("") }
    var addressError by remember(showLogin) { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val parsedTarget = remember(address) {
        runCatching { WebUiRuntimeAddress.parse(address, securePage = !WebUiBrowserHttp.isPlainHttp()) }
    }
    val changingTarget = WebUiAttachment.target == null ||
        parsedTarget.getOrNull()?.origin != WebUiAttachment.target?.origin
    val canDismiss = signedIn && connected && !busy
    OnAppResumeEffect { scope.launch { client.checkConnection() } }

    LaunchedEffect(client) {
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { client.disconnect() }
            if (WebUiAttachment.host === client) WebUiAttachment.host = null
        }
    }

    if (signedIn && connected && !showLogin) {
        WebUiDeviceRequests(client)
        return
    }

    Dialog(
        onDismissRequest = { if (canDismiss) WebUiAttachment.showConnectionDialog = false },
        properties = DialogProperties(dismissOnBackPress = canDismiss, dismissOnClickOutside = canDismiss),
    ) {
        Surface(
            tonalElevation = 2.dp,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier
                .padding(24.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = AppStrings.ui_web_ui_login_title,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = {
                        address = it
                        secret = ""
                        addressError = null
                        error = null
                    },
                    label = { Text(AppStrings.ui_web_ui_runtime_address) },
                    singleLine = true,
                    enabled = !busy,
                    isError = addressError != null,
                    supportingText = addressError?.let { message -> { Text(message) } },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (WebUiAttachment.stale) {
                    Text(
                        text = AppStrings.ui_web_ui_session_expired,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (parsedTarget.getOrNull()?.plaintext == true) {
                    Text(
                        text = AppStrings.ui_web_ui_login_http_warning,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (changingTarget) {
                    Text(AppStrings.ui_web_ui_runtime_switch_note)
                    Button(
                        onClick = {
                            try {
                                WebUiBrowserHttp.selectTargetAndReload(parsedTarget.getOrThrow().origin)
                            } catch (failure: Exception) {
                                addressError = failure.message
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(AppStrings.ui_web_ui_runtime_reload) }
                } else if (signedIn) {
                    StatusWidget(
                        title = if (connected) AppStrings.ui_connected else AppStrings.ui_web_ui_runtime_reconnecting,
                        actionLabel = AppStrings.ui_web_ui_runtime_logout,
                        onAction = { scope.launch { client.logout() } },
                        visualContent = { if (!connected) CircularProgressIndicator() },
                    )
                } else {
                    PasswordOutlinedTextField(
                        value = secret,
                        onValueChange = {
                            secret = it
                            error = null
                        },
                        label = { Text(AppStrings.ui_web_ui_login_secret) },
                        isError = error != null,
                        supportingText = error?.let { message -> { Text(message) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (busy) return@Button
                            scope.launch {
                                busy = true
                                error = null
                                val result = client.login(secret)
                                busy = false
                                if (result.isSuccess) {
                                    secret = ""
                                    WebUiAttachment.showConnectionDialog = false
                                    runCatching {
                                        fileState.getRootPaths()
                                        fileState.updateFileAndFolder()
                                    }
                                } else {
                                    error = result.exceptionOrNull()?.message ?: AppStrings.ui_web_ui_login_failed
                                }
                            }
                        },
                        enabled = !busy && secret.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp).padding(end = 8.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                        Text(AppStrings.ui_web_ui_login_submit)
                    }
                }
                if (canDismiss) {
                    TextButton(onClick = { WebUiAttachment.showConnectionDialog = false }) {
                        Text(AppStrings.ui_close)
                    }
                }
            }
        }
    }
}

@Composable
private fun WebUiDeviceRequests(client: WebUiRemoteClient) {
    val devices by WebUiAttachment.devices.collectAsState()
    val error by WebUiAttachment.deviceError.collectAsState()
    val scope = rememberCoroutineScope()
    val request = devices.requests.firstOrNull()
    var roleId by remember(request?.device?.id, request?.requestedAt) { mutableStateOf<Long?>(null) }
    var busy by remember(request?.device?.id, request?.requestedAt) { mutableStateOf(false) }
    if (error != null) {
        AlertDialog(
            onDismissRequest = { WebUiAttachment.deviceError.value = null },
            title = { Text(AppStrings.ui_connection_failed) },
            text = { Text(error.orEmpty()) },
            confirmButton = {
                TextButton(onClick = { WebUiAttachment.deviceError.value = null }) { Text(AppStrings.ui_close) }
            },
        )
    } else if (request != null) {
        fun decide(decision: DeviceConnectType) {
            if (busy) return
            scope.launch {
                busy = true
                try {
                    client.deviceIntent(WebUiIntent(
                        type = WebUiIntentType.DecideDeviceRequest,
                        deviceId = request.device.id,
                        deviceTransport = request.device.transportType,
                        deviceDecision = decision.name,
                        requestedAt = request.requestedAt,
                        roleId = roleId ?: -1L,
                    ))
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // The client publishes the error for the dialog above.
                } finally {
                    busy = false
                }
            }
        }
        DeviceRoleSelectionDialog(
            title = AppStrings.notification_device_connect_title,
            prompt = "${request.device.name} (${request.device.host})",
            roleOptions = DeviceRoleOptionsUiState(devices.roles.map { DeviceRoleOptionUiState(it.id, it.name) }),
            selectedRoleId = roleId,
            onRoleSelect = { if (!busy) roleId = it },
            onConfirm = { decide(DeviceConnectType.APPROVED) },
            onCancel = { decide(DeviceConnectType.REJECTED) },
            confirmText = AppStrings.android_action_approve,
            cancelText = AppStrings.ui_reject,
            emptyHint = AppStrings.ui_no_available_permissions_configured,
        )
    }
}

suspend fun detectWebUiAttachment() {
    WebUiAttachment.mode = WebUiMode.Attached
    val address = WebUiBrowserHttp.selectedTarget()?.takeIf(String::isNotBlank)
        ?: if (WebUiBrowserHttp.probeBootstrap()) WebUiBrowserHttp.origin() else DEFAULT_WEB_UI_ADDRESS
    WebUiAttachment.target = runCatching {
        WebUiRuntimeAddress.parse(address, securePage = !WebUiBrowserHttp.isPlainHttp())
    }.getOrNull()
    WebUiAttachment.plaintextHttp = WebUiAttachment.target?.plaintext == true
}
