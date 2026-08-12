package com.folderspan.pro.presentation.screen.profile

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.InMemoryAuthSessionStore
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.domain.model.ChangePasswordCommand
import com.folderspan.pro.domain.model.ProfileAvatarUpload
import com.folderspan.pro.domain.model.UpdateProfileCommand
import com.folderspan.pro.domain.repository.UserRepository
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import strings.AppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EditProfileAvatarViewModelTest {
    @Test
    fun deliveredUploadsImmediatelyWhileCancelledAndFailedDoNot() = runTest {
        withViewModel { viewModel, repository ->
            viewModel.onAvatarPictureOutcome(AvatarPictureOutcome.Cancelled)
            assertEquals(0, repository.uploadCount)

            viewModel.onAvatarPictureOutcome(AvatarPictureOutcome.Failed("Choose another picture"))
            assertEquals("Choose another picture", viewModel.state.value.avatarFeedback?.text)
            assertEquals(0, repository.uploadCount)

            viewModel.onAvatarPictureOutcome(delivered())
            advanceUntilIdle()

            assertEquals(1, repository.uploadCount)
            assertEquals("https://cdn.test/new.jpg", viewModel.state.value.profile?.avatar)
            val uploadFeedback = viewModel.state.value.avatarFeedback?.text.orEmpty()
            assertEquals(AppStrings.ui_profile_avatar_upload_success, uploadFeedback)
            assertTrue(
                uploadFeedback.contains("审核") || uploadFeedback.contains("review", ignoreCase = true),
            )
            assertFalse(
                uploadFeedback.contains("已更新") || uploadFeedback.contains("updated", ignoreCase = true),
            )
        }
    }

    @Test
    fun duplicateUploadIsRejectedAndFailureKeepsOldAvatarWithRetry() = runTest {
        withViewModel { viewModel, repository ->
            repository.uploadHandler = {
                delay(1_000)
                ApiResult.Failure("safe failure")
            }

            viewModel.onAvatarPictureOutcome(delivered())
            viewModel.onAvatarPictureOutcome(delivered())
            advanceUntilIdle()

            assertEquals(1, repository.uploadCount)
            assertEquals("https://old.test/avatar.png", viewModel.state.value.profile?.avatar)
            assertTrue(viewModel.state.value.canRetryAvatarAction)

            repository.uploadHandler = { ApiResult.Success(profileJson("https://cdn.test/retry.jpg")) }
            viewModel.retryAvatarAction()
            advanceUntilIdle()

            assertEquals(2, repository.uploadCount)
            assertEquals("https://cdn.test/retry.jpg", viewModel.state.value.profile?.avatar)
            assertFalse(viewModel.state.value.canRetryAvatarAction)
        }
    }

    @Test
    fun profileSaveIsRejectedWhileAvatarUploadIsInFlight() = runTest {
        withViewModel { viewModel, repository ->
            repository.uploadHandler = {
                delay(1_000)
                ApiResult.Success(profileJson("https://cdn.test/new.jpg"))
            }

            viewModel.onAvatarPictureOutcome(delivered())
            viewModel.onNameChange("Must not submit yet")
            viewModel.submit()
            advanceUntilIdle()

            assertEquals(1, repository.uploadCount)
            assertNull(repository.lastUpdate)
        }
    }

    @Test
    fun removalRequiresConfirmationCanBeDeclinedAndMayBeRepeated() = runTest {
        withViewModel { viewModel, repository ->
            viewModel.requestAvatarRemoval()
            assertTrue(viewModel.state.value.isAvatarRemovalConfirmationVisible)
            viewModel.declineAvatarRemoval()
            assertFalse(viewModel.state.value.isAvatarRemovalConfirmationVisible)
            assertEquals(0, repository.removeCount)

            viewModel.requestAvatarRemoval()
            viewModel.confirmAvatarRemoval()
            advanceUntilIdle()
            assertEquals(1, repository.removeCount)
            assertNull(viewModel.state.value.profile?.avatar)

            viewModel.confirmAvatarRemoval()
            advanceUntilIdle()
            assertEquals(2, repository.removeCount)
            assertNull(viewModel.state.value.profile?.avatar)
        }
    }

    @Test
    fun profileSaveDoesNotCarryAnAvatarAddress() = runTest {
        withViewModel { viewModel, repository ->
            viewModel.onNameChange("Updated")
            viewModel.submit()
            advanceUntilIdle()

            assertEquals("Updated", repository.lastUpdate?.name)
            assertEquals("https://old.test/avatar.png", viewModel.state.value.profile?.avatar)
        }
    }

    @Test
    fun unauthorizedAvatarFailureUsesExistingLoggedOutEffect() = runTest {
        withViewModel { viewModel, repository ->
            repository.uploadHandler = {
                ApiResult.Failure(
                    message = "safe",
                    statusCode = HttpStatusCode.Unauthorized.value,
                )
            }
            val effect = async { viewModel.effect.first() }

            viewModel.onAvatarPictureOutcome(delivered())
            advanceUntilIdle()

            assertIs<ProfileEffect.LoggedOut>(effect.await())
        }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.withViewModel(
        block: suspend kotlinx.coroutines.test.TestScope.(EditProfileViewModel, AvatarUserRepository) -> Unit,
    ) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val session = AuthSession(accessToken = "token")
        SessionManager.initialize(InMemoryAuthSessionStore(session))
        val repository = AvatarUserRepository()
        val viewModel = EditProfileViewModel(repository)
        try {
            viewModel.onSessionChanged(session)
            advanceUntilIdle()
            block(viewModel, repository)
        } finally {
            SessionManager.clear()
            Dispatchers.resetMain()
        }
    }

    private fun delivered() = AvatarPictureOutcome.Delivered(
        DeliveredAvatarPicture(byteArrayOf(1, 2, 3), "image/jpeg"),
    )
}

private class AvatarUserRepository : UserRepository {
    var uploadCount = 0
    var removeCount = 0
    var lastUpdate: UpdateProfileCommand? = null
    var uploadHandler: suspend (ProfileAvatarUpload) -> JsonResult = {
        ApiResult.Success(profileJson("https://cdn.test/new.jpg"))
    }
    var removeHandler: suspend () -> JsonResult = {
        ApiResult.Success(profileJson(null))
    }

    override suspend fun cachedMe(token: String): JsonResult? = null
    override suspend fun me(token: String): JsonResult =
        ApiResult.Success(profileJson("https://old.test/avatar.png"))

    override suspend fun listDevices(token: String): JsonResult = ApiResult.Success(JsonNull)
    override suspend fun deleteDevice(id: Long, token: String): JsonResult = ApiResult.Success(JsonNull)
    override suspend fun updateProfile(command: UpdateProfileCommand, token: String): JsonResult {
        lastUpdate = command
        return ApiResult.Success(
            profileJson("https://old.test/avatar.png", name = command.name),
        )
    }

    override suspend fun uploadAvatar(upload: ProfileAvatarUpload, token: String): JsonResult {
        uploadCount += 1
        return uploadHandler(upload)
    }

    override suspend fun removeAvatar(token: String): JsonResult {
        removeCount += 1
        return removeHandler()
    }

    override suspend fun changePassword(command: ChangePasswordCommand, token: String): JsonResult =
        ApiResult.Success(JsonNull)

    override suspend fun refreshToken(refreshToken: String): JsonResult = ApiResult.Failure("unused")
}

private fun profileJson(avatar: String?, name: String = "Alice") = Json.parseToJsonElement(
    """
        {
          "uuid": "user-id",
          "name": "$name",
          "email": "alice@example.test",
          "avatar": ${avatar?.let { "\"$it\"" } ?: "null"},
          "signature": "Hello"
        }
    """.trimIndent(),
)
