package app.filemanager.pro.presentation.screen.profile

import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.core.datastore.AuthSession
import app.filemanager.pro.core.datastore.InMemoryAuthSessionStore
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.pro.core.network.DeviceIdentity
import app.filemanager.pro.domain.model.CloneSettingTargetCommand
import app.filemanager.pro.domain.model.DeviceSettingEntry
import app.filemanager.pro.domain.repository.SettingRepository
import app.filemanager.pro.domain.repository.UserRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.JsonNull
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class PersonalSettingsViewModelCloneTest {
    @get:Rule
    val mainDispatcherRule = PersonalSettingsMainDispatcherRule()

    @AfterTest
    fun tearDown() {
        SessionManager.clear()
    }

    @Test
    fun cloneTargetUsesRuntimeDeviceIdentityAsCloneRequestParameters() = runTest {
        SessionManager.initialize(
            InMemoryAuthSessionStore(
                AuthSession(accessToken = "access-token"),
            ),
        )
        val settingRepository = RecordingSettingRepository()
        val viewModel = PersonalSettingsViewModel(
            repository = settingRepository,
            userRepository = NoopUserRepository,
            onUnauthorized = {},
            deviceIdentityProvider = {
                DeviceIdentity(
                    type = "JVM",
                    key = "current-device-id",
                    name = "Workstation",
                )
            },
        )

        viewModel.cloneTarget(
            SettingTargetViewData(
                id = "source-target-id",
                name = "源设备",
                deviceKey = "source-device-key",
                type = "device",
                description = "源设备描述",
            ),
        )
        advanceUntilIdle()

        assertEquals(
            CloneSettingTargetCommand(
                type = "device",
                sourceTargetId = "source-target-id",
                targetId = "current-device-id",
                name = "Workstation",
                description = null,
                subType = "JVM",
            ),
            settingRepository.lastCloneCommand,
        )
    }

    @Test
    fun cloneTargetKeepsMissingRuntimeDeviceIdentityParametersEmpty() = runTest {
        SessionManager.initialize(
            InMemoryAuthSessionStore(
                AuthSession(accessToken = "access-token"),
            ),
        )
        val settingRepository = RecordingSettingRepository()
        val viewModel = PersonalSettingsViewModel(
            repository = settingRepository,
            userRepository = NoopUserRepository,
            onUnauthorized = {},
            deviceIdentityProvider = {
                DeviceIdentity(
                    type = "",
                    key = "",
                    name = "",
                )
            },
        )

        viewModel.cloneTarget(
            SettingTargetViewData(
                id = "source-target-id",
                name = "源设备",
                deviceKey = null,
                type = null,
                description = null,
            ),
        )
        advanceUntilIdle()

        assertEquals(
            CloneSettingTargetCommand(
                type = "device",
                sourceTargetId = "source-target-id",
                targetId = "",
                name = "",
                description = null,
                subType = "",
            ),
            settingRepository.lastCloneCommand,
        )
    }

    private class RecordingSettingRepository : SettingRepository {
        var lastCloneCommand: CloneSettingTargetCommand? = null

        override suspend fun listDeviceTargets(token: String): JsonResult =
            ApiResult.Success(JsonNull)

        override suspend fun listDeviceSettings(
            targetId: String,
            timestamp: Long,
            token: String,
        ): ApiResult<List<DeviceSettingEntry>> =
            ApiResult.Success(emptyList())

        override suspend fun saveDeviceSetting(
            targetId: String,
            entry: DeviceSettingEntry,
            token: String,
        ): JsonResult =
            ApiResult.Success(JsonNull)

        override suspend fun cloneTargetSettings(command: CloneSettingTargetCommand, token: String): JsonResult {
            lastCloneCommand = command
            return ApiResult.Success(JsonNull)
        }

        override suspend fun deleteTargetSettings(type: String, targetId: String, token: String): JsonResult =
            ApiResult.Success(JsonNull)
    }
}

private object NoopUserRepository : UserRepository {
    override suspend fun me(token: String): JsonResult = ApiResult.Success(JsonNull)
    override suspend fun listDevices(token: String): JsonResult = ApiResult.Success(JsonNull)
    override suspend fun deleteDevice(id: Long, token: String): JsonResult = ApiResult.Success(JsonNull)
    override suspend fun updateProfile(
        command: app.filemanager.pro.domain.model.UpdateProfileCommand,
        token: String,
    ): JsonResult = ApiResult.Success(JsonNull)

    override suspend fun changePassword(
        command: app.filemanager.pro.domain.model.ChangePasswordCommand,
        token: String,
    ): JsonResult = ApiResult.Success(JsonNull)

    override suspend fun refreshToken(refreshToken: String): JsonResult =
        ApiResult.Failure("refresh is not used in this test")
}

@OptIn(ExperimentalCoroutinesApi::class)
class PersonalSettingsMainDispatcherRule(
    private val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
