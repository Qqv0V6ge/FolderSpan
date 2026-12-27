package com.folderspan.ui.screen.webui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.folderspan.localization.AppLanguageMode
import com.folderspan.localization.DefaultAppLanguagePlatform
import com.folderspan.localization.resolveAppLanguage
import com.folderspan.service.webui.*
import com.folderspan.ui.components.fields.PasswordOutlinedTextField
import com.folderspan.ui.effects.OnAppResumeEffect
import com.folderspan.ui.theme.FolderSpanTheme
import io.github.skeptick.libres.LibresSettings
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import strings.AppStrings

@Composable
fun WebUiAttachedOverlay() {
    if (!WebUiAttachment.isAttached) return
    val scope = rememberCoroutineScope()
    val client = remember(scope) { WebUiRemoteClient(scope) }
    var remoteLogout by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val exiting = WebUiAttachment.logoutRequested
    val stale = WebUiAttachment.stale
    OnAppResumeEffect { scope.launch { client.checkConnection() } }
    LaunchedEffect(client) {
        val stop = WebUiRememberedLogin.listenLogout { remoteLogout = true }
        try {
            awaitCancellation()
        } finally {
            stop()
            withContext(NonCancellable) { client.disconnect() }
        }
    }

    // Keep the session above theme changes. Only the explicit exit action forgets the key.
    LaunchedEffect(client, exiting, remoteLogout, stale) {
        if (exiting || remoteLogout) {
            error = null
            if (!remoteLogout) {
                try {
                    WebUiRememberedLogin.clear()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    error = AppStrings.ui_web_ui_storage_failed
                    return@LaunchedEffect
                }
            }
            client.logout()
            WebUiBrowserHttp.reload()
        } else if (stale) {
            // Recreate host-bound dependencies only when the server is reachable again.
            client.disconnect()
            retryWebUiConnection { WebUiBrowserHttp.probeBootstrap() }
            WebUiBrowserHttp.reload()
        } else if (!WebUiAttachment.hasSession) {
            try {
                val key = WebUiRememberedLogin.read()
                if (key != null) {
                    retryWebUiConnection {
                        val failure = client.login(key).exceptionOrNull()
                        if (failure is WebUiLoginRejected) {
                            error = failure.message
                            WebUiRememberedLogin.clear()
                        }
                        failure == null || failure is WebUiLoginRejected
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                error = AppStrings.ui_web_ui_storage_failed
            } finally {
                restoring = false
            }
        }
    }
    if (!exiting && !remoteLogout && WebUiAttachment.hasSession && WebUiAttachment.connected) return

    FolderSpanTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                    modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (exiting || remoteLogout) {
                        if (error == null) CircularProgressIndicator() else {
                            Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                            Button(onClick = { WebUiAttachment.logoutRequested = false }) {
                                Text(AppStrings.ui_cancel)
                            }
                        }
                    } else if (stale || restoring) {
                        CircularProgressIndicator()
                        Text(AppStrings.ui_web_ui_runtime_reconnecting)
                        TextButton(onClick = { WebUiAttachment.logoutRequested = true }) {
                            Text(AppStrings.ui_exit_software)
                        }
                    } else {
                        WebUiLoginContent(client, error) { error = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun WebUiLoginContent(client: WebUiRemoteClient, error: String?, onError: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(WebUiAttachment.target?.origin ?: WebUiBrowserHttp.origin()) }
    var addressError by remember { mutableStateOf<String?>(null) }
    val parsedTarget = remember(address) {
        runCatching { WebUiRuntimeAddress.parse(address, securePage = !WebUiBrowserHttp.isPlainHttp()) }
    }
    var secret by remember { mutableStateOf("") }
    var rememberPassword by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    Text(
        text = AppStrings.ui_web_ui_login_title,
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics { heading() },
    )
    Text(AppStrings.ui_web_ui_login_host_notice, style = MaterialTheme.typography.bodyMedium)
    val addressLabel = AppStrings.ui_web_ui_runtime_address
    OutlinedTextField(
        value = address,
        onValueChange = {
            address = it
            secret = ""
            addressError = null
            onError(null)
        },
        label = { Text(addressLabel) },
        singleLine = true,
        enabled = !busy,
        isError = addressError != null,
        supportingText = addressError?.let { message -> { Text(message) } },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = addressLabel },
    )
    if (parsedTarget.getOrNull()?.plaintext == true) {
        Text(
            text = AppStrings.ui_web_ui_login_http_warning,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (parsedTarget.isFailure || parsedTarget.getOrNull()?.origin != WebUiAttachment.target?.origin) {
        Text(AppStrings.ui_web_ui_runtime_switch_note)
        Button(
            onClick = {
                parsedTarget.onSuccess { WebUiBrowserHttp.reload(it) }
                    .onFailure { addressError = it.message }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(AppStrings.ui_web_ui_runtime_reload) }
        return
    }
    val secretLabel = AppStrings.ui_web_ui_login_secret
    PasswordOutlinedTextField(
        value = secret,
        onValueChange = {
            secret = it
            onError(null)
        },
        label = { Text(secretLabel) },
        enabled = !busy,
        isError = error != null,
        supportingText = error?.let { message -> { Text(message) } },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = secretLabel },
    )
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(rememberPassword, enabled = !busy, role = Role.Switch) { rememberPassword = it },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(AppStrings.ui_web_ui_remember_password, modifier = Modifier.weight(1f))
        Switch(checked = rememberPassword, onCheckedChange = null, enabled = !busy)
    }
    Button(
        onClick = {
            if (busy) return@Button
            busy = true
            onError(null)
            scope.launch {
                val result = client.login(secret, remember = rememberPassword)
                busy = false
                if (result.isSuccess) secret = ""
                else onError(result.exceptionOrNull()?.message ?: AppStrings.ui_web_ui_login_failed)
            }
        },
        enabled = !busy && secret.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp).padding(end = 8.dp), strokeWidth = 2.dp)
        Text(AppStrings.ui_web_ui_login_submit)
    }
}

/** Settings and HTTP clients capture their host when Koin creates them. */
suspend fun awaitWebUiSession() {
    snapshotFlow { WebUiAttachment.hasSession && WebUiAttachment.connected }.first { it }
}

// The login form is shown before the host's language settings are loaded.
internal fun applyWebLoginLanguage(preferredLanguageTags: List<String>) {
    LibresSettings.languageCode = resolveAppLanguage(AppLanguageMode.System, preferredLanguageTags).libresLanguageCode
}

suspend fun detectWebUiAttachment() {
    applyWebLoginLanguage(DefaultAppLanguagePlatform.preferredLanguageTags())
    WebUiAttachment.mode = WebUiMode.Attached
    WebUiAttachment.target = runCatching {
        WebUiRuntimeAddress.parse(WebUiBrowserHttp.origin(), securePage = !WebUiBrowserHttp.isPlainHttp())
    }.getOrNull()
    WebUiAttachment.plaintextHttp = WebUiAttachment.target?.plaintext == true
}
