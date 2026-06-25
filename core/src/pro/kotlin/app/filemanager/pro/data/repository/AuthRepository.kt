package app.filemanager.pro.data.repository

import app.filemanager.pro.core.common.JsonResult
import app.filemanager.pro.data.remote.api.UserApiService
import app.filemanager.pro.data.remote.dto.LoginRequest
import app.filemanager.pro.data.remote.dto.RegisterRequest
import app.filemanager.pro.data.remote.dto.ResetPasswordRequest
import app.filemanager.pro.domain.repository.AuthRepository

class DefaultAuthRepository(
    private val userApiService: UserApiService,
) : AuthRepository {
    override suspend fun login(email: String, password: String): JsonResult =
        userApiService.login(LoginRequest(email = email, password = password))

    override suspend fun register(name: String, email: String, password: String): JsonResult =
        userApiService.register(RegisterRequest(name = name, email = email, password = password))

    override suspend fun requestPasswordReset(email: String): JsonResult =
        userApiService.forgotPassword(email)

    override suspend fun resetPassword(email: String, code: String, newPassword: String): JsonResult =
        userApiService.resetPassword(
            ResetPasswordRequest(
                email = email,
                code = code,
                newPassword = newPassword,
            ),
        )
}
