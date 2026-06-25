package app.filemanager.pro.presentation.screen.profile

import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.core.datastore.AuthSession
import app.filemanager.pro.core.datastore.InMemoryAuthSessionStore
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.pro.domain.model.ChangePasswordCommand
import app.filemanager.pro.domain.model.UpdateProfileCommand
import app.filemanager.pro.domain.repository.UserRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class UserProfileViewModelRemoveDeviceTest {
    @get:Rule
    val mainDispatcherRule = UserProfileMainDispatcherRule()

    @AfterTest
    fun tearDown() {
        SessionManager.clear()
    }

    @Test
    fun removeCurrentDeviceEmitsLoggedOutAfterSuccessfulRemoval() = runTest {
        SessionManager.initialize(
            InMemoryAuthSessionStore(
                AuthSession(accessToken = "access-token"),
            ),
        )
        val viewModel = UserProfileViewModel(RecordingUserRepository())

        viewModel.removeDevice(deviceId = 7L, isCurrentDevice = true)
        advanceUntilIdle()

        assertEquals(null, SessionManager.currentSession())
        assertEquals(ProfileEffect.LoggedOut, viewModel.effect.first())
    }

    @Test
    fun removeOtherDeviceDoesNotEmitLoggedOutAfterSuccessfulRemoval() = runTest {
        SessionManager.initialize(
            InMemoryAuthSessionStore(
                AuthSession(accessToken = "access-token"),
            ),
        )
        val viewModel = UserProfileViewModel(RecordingUserRepository())

        viewModel.removeDevice(deviceId = 7L, isCurrentDevice = false)
        advanceUntilIdle()

        assertEquals(null, withTimeoutOrNull(100.milliseconds) { viewModel.effect.firstOrNull() })
    }

    private class RecordingUserRepository : UserRepository {
        override suspend fun me(token: String): JsonResult = ApiResult.Success(JsonNull)
        override suspend fun listDevices(token: String): JsonResult = ApiResult.Success(JsonNull)
        override suspend fun deleteDevice(id: Long, token: String): JsonResult = ApiResult.Success(JsonNull)
        override suspend fun updateProfile(command: UpdateProfileCommand, token: String): JsonResult =
            ApiResult.Success(JsonNull)

        override suspend fun changePassword(command: ChangePasswordCommand, token: String): JsonResult =
            ApiResult.Success(JsonNull)

        override suspend fun refreshToken(refreshToken: String): JsonResult =
            ApiResult.Failure("refresh is not used in this test")
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class UserProfileMainDispatcherRule(
    private val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
