package com.folderspan.pro.di

import com.folderspan.pro.core.network.httpClient
import com.folderspan.pro.data.remote.account.KtorAccountDeviceChannel
import com.folderspan.pro.data.remote.api.UserApiService
import com.folderspan.pro.domain.usecase.AccountDeviceConnectionCoordinator
import com.folderspan.service.account.AccountDeviceAutomation
import com.folderspan.service.account.AccountDeviceConnectionStatusStore
import com.folderspan.service.account.AccountDevicePresenceRegistry
import com.folderspan.ui.state.settings.SettingsState
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope

class AccountDeviceConnectionRuntime(
    settingsState: SettingsState,
    registry: AccountDevicePresenceRegistry,
    statusStore: AccountDeviceConnectionStatusStore,
    automation: AccountDeviceAutomation,
    private val client: HttpClient = httpClient(),
) {
    private val coordinator = AccountDeviceConnectionCoordinator(
        settingsState = settingsState,
        registry = registry,
        statusStore = statusStore,
        channel = KtorAccountDeviceChannel(
            client = client,
            userApiService = UserApiService(client),
        ),
        automation = automation,
    )

    fun start(scope: CoroutineScope) {
        coordinator.start(scope)
    }

    fun cancel() {
        coordinator.cancel()
    }

    suspend fun stop() {
        coordinator.stop()
        client.close()
    }
}
