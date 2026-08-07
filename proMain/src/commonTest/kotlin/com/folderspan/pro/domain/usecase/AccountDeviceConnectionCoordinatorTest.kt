package com.folderspan.pro.domain.usecase

import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.network.AccountDeviceDeclarationPayload
import com.folderspan.pro.core.network.AccountDeviceServerMessage
import com.folderspan.pro.core.network.AccountDeviceServerEnvelope
import com.folderspan.pro.core.network.AccountDeviceReadyPayload
import com.folderspan.service.account.AccountDeviceConnectionPhase
import com.folderspan.service.account.AccountDeviceConnectionStatusStore
import com.folderspan.service.account.AccountDeviceAutomation
import com.folderspan.service.account.AccountDevicePresence
import com.folderspan.service.account.InMemoryAccountDevicePresenceRegistry
import com.folderspan.service.account.NoOpAccountDeviceAutomation
import com.folderspan.ui.state.settings.SettingsState
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AccountDeviceConnectionCoordinatorTest {
    @Test
    fun disabledAndSignedOutStatesMakeNoChannelCalls() = runTest {
        val fixture = fixture()
        fixture.coordinator.start(backgroundScope)
        runCurrent()

        assertEquals(0, fixture.channel.runCount)
        assertEquals(AccountDeviceConnectionPhase.Disabled, fixture.status.state.value.phase)

        fixture.settingsState.setFileShareAccountDeviceAutoConnectEnabled(true)
        runCurrent()

        assertEquals(0, fixture.channel.runCount)
        assertEquals(AccountDeviceConnectionPhase.WaitingForLogin, fixture.status.state.value.phase)
    }

    @Test
    fun enablingWithSessionConnectsAndDisablingClearsPresence() = runTest {
        val fixture = fixture(channel = FakeChannel(emitReady = true))
        fixture.session.value = AuthSession(accessToken = "access-token", userUuid = "user-1")
        fixture.settingsState.setFileShareAccountDeviceAutoConnectEnabled(true)

        fixture.coordinator.start(backgroundScope)
        runCurrent()

        assertEquals(1, fixture.channel.runCount)
        assertEquals(AccountDeviceConnectionPhase.Active, fixture.status.state.value.phase)
        assertTrue(fixture.registry.state.value.authoritative)

        fixture.settingsState.setFileShareAccountDeviceAutoConnectEnabled(false)
        runCurrent()

        assertEquals(AccountDeviceConnectionPhase.Disabled, fixture.status.state.value.phase)
        assertFalse(fixture.registry.state.value.authoritative)
        assertTrue(fixture.registry.state.value.devices.isEmpty())
    }

    @Test
    fun transientFailureRetriesWithANewChannelRun() = runTest {
        val channel = FakeChannel(transientFailures = 1, emitReady = true)
        val automation = TrackingAutomation()
        val fixture = fixture(channel = channel, delayMillis = {}, automation = automation)
        fixture.session.value = AuthSession(accessToken = "access-token", userUuid = "user-1")
        fixture.settingsState.setFileShareAccountDeviceAutoConnectEnabled(true)

        fixture.coordinator.start(backgroundScope)
        runCurrent()

        assertEquals(2, channel.runCount)
        assertEquals(AccountDeviceConnectionPhase.Active, fixture.status.state.value.phase)
        assertTrue(automation.clearTemporaryTrustCount >= 1)
    }

    @Test
    fun logoutCancelsActiveChannelAndClearsPresence() = runTest {
        val fixture = fixture(channel = FakeChannel(emitReady = true))
        fixture.session.value = AuthSession(accessToken = "access-token", userUuid = "user-1")
        fixture.settingsState.setFileShareAccountDeviceAutoConnectEnabled(true)
        fixture.coordinator.start(backgroundScope)
        runCurrent()

        fixture.session.value = null
        runCurrent()

        assertEquals(AccountDeviceConnectionPhase.WaitingForLogin, fixture.status.state.value.phase)
        assertFalse(fixture.registry.state.value.authoritative)
    }

    private fun fixture(
        channel: FakeChannel = FakeChannel(),
        delayMillis: suspend (Long) -> Unit = {},
        automation: AccountDeviceAutomation = NoOpAccountDeviceAutomation,
    ): Fixture {
        val settings = MapSettings()
        val state = SettingsState(settings)
        val registry = InMemoryAccountDevicePresenceRegistry()
        val status = AccountDeviceConnectionStatusStore()
        val session = MutableStateFlow<AuthSession?>(null)
        val coordinator = AccountDeviceConnectionCoordinator(
            settingsState = state,
            registry = registry,
            statusStore = status,
            channel = channel,
            automation = automation,
            sessionFlow = session,
            declarationProvider = {
                AccountDeviceDeclarationPayload(
                    name = "local",
                    type = "JVM",
                    pathSeparator = "/",
                    appVersion = "1",
                    capabilities = listOf("webrtc"),
                )
            },
            localDeviceKeyProvider = { "device-a" },
            nowEpochSeconds = { 1L },
            delayMillis = delayMillis,
            jitterMillis = { 0L },
        )
        return Fixture(state, registry, status, session, channel, coordinator)
    }

    private data class Fixture(
        val settingsState: SettingsState,
        val registry: InMemoryAccountDevicePresenceRegistry,
        val status: AccountDeviceConnectionStatusStore,
        val session: MutableStateFlow<AuthSession?>,
        val channel: FakeChannel,
        val coordinator: AccountDeviceConnectionCoordinator,
    )

    private class FakeChannel(
        private var transientFailures: Int = 0,
        private val emitReady: Boolean = false,
    ) : AccountDeviceChannel {
        var runCount = 0
            private set

        override suspend fun run(
            token: String,
            declaration: AccountDeviceDeclarationPayload,
            listener: AccountDeviceChannelListener,
        ) {
            runCount++
            if (transientFailures > 0) {
                transientFailures--
                throw AccountDeviceChannelFailure(
                    AccountDeviceChannelFailureKind.Transient,
                    "temporary",
                )
            }
            listener.onConnecting()
            if (emitReady) {
                listener.onMessage(
                    AccountDeviceServerMessage.Ready(
                        envelope = AccountDeviceServerEnvelope(
                            version = 1,
                            type = "session.ready",
                            messageId = "ready-$runCount",
                            sentAt = 1L,
                            revision = 1L,
                        ),
                        payload = AccountDeviceReadyPayload(
                            sessionId = "session-1",
                            deviceKey = "device-a",
                            heartbeatIntervalMs = 20_000L,
                            heartbeatTimeoutMs = 60_000L,
                        ),
                    )
                )
            }
            awaitCancellation()
        }
    }

    private class TrackingAutomation : AccountDeviceAutomation {
        var clearTemporaryTrustCount = 0
            private set

        override suspend fun isPermanentlyRejected(deviceKey: String): Boolean = false

        override suspend fun isConnectedOrConnecting(deviceKey: String): Boolean = false

        override suspend fun connect(device: AccountDevicePresence): Result<Unit> = Result.success(Unit)

        override suspend fun revokeTemporaryTrust(deviceKey: String, disconnect: Boolean) = Unit

        override suspend fun clearTemporaryTrust(disconnect: Boolean) {
            clearTemporaryTrustCount++
        }
    }
}
