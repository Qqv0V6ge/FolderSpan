package app.filemanager.pro.data.repository

import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.core.network.cache.ApiCachePolicy
import app.filemanager.pro.data.remote.api.UserApiService
import app.filemanager.pro.data.remote.dto.ChangePasswordRequest
import app.filemanager.pro.data.remote.dto.UpdateProfileRequest
import app.filemanager.pro.domain.model.ChangePasswordCommand
import app.filemanager.pro.domain.model.UpdateProfileCommand
import app.filemanager.pro.domain.repository.UserRepository
import kotlin.time.Duration.Companion.days

class DefaultUserRepository(
    private val userApiService: UserApiService,
) : UserRepository {
    override suspend fun cachedMe(token: String): JsonResult? =
        userApiService.cachedMe(
            token = token,
            cachePolicy = UserProfileCachePolicy,
        )

    override suspend fun me(token: String): JsonResult =
        userApiService.me(
            token = token,
            cachePolicy = UserProfileCachePolicy,
        )

    override suspend fun listDevices(token: String): JsonResult =
        userApiService.listDevices(
            token = token,
            cachePolicy = UserDevicesCachePolicy,
        )

    override suspend fun deleteDevice(id: Long, token: String): JsonResult =
        userApiService.deleteDevice(id, token)

    override suspend fun updateProfile(command: UpdateProfileCommand, token: String): JsonResult =
        userApiService.updateProfile(
            UpdateProfileRequest(
                name = command.name,
                avatar = command.avatar,
                signature = command.signature,
            ),
            token,
        )

    override suspend fun changePassword(command: ChangePasswordCommand, token: String): JsonResult =
        userApiService.changePassword(
            ChangePasswordRequest(
                oldPassword = command.oldPassword,
                newPassword = command.newPassword,
            ),
            token,
        )

    override suspend fun refreshToken(refreshToken: String): JsonResult =
        userApiService.refreshToken(refreshToken)
}

private val UserProfileCachePolicy = ApiCachePolicy(ttl = 30.days)
private val UserDevicesCachePolicy = ApiCachePolicy(ttl = 30.days)
