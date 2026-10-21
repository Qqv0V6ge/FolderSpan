package com.folderspan.pro.domain.repository

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.domain.model.AccountDeletionApplyRequest
import com.folderspan.pro.domain.model.AccountDeletionEligibility
import com.folderspan.pro.domain.model.AccountDeletionState
import strings.AppStrings
import com.folderspan.pro.domain.model.ChangePasswordCommand
import com.folderspan.pro.domain.model.ProfileAvatarUpload
import com.folderspan.pro.domain.model.UpdateProfileCommand

interface UserRepository {
    suspend fun accountDeletionCurrent(token: String): ApiResult<AccountDeletionState> =
        ApiResult.Failure(AppStrings.ui_operation_failed_please_try_again_later)
    suspend fun accountDeletionEligibility(token: String): ApiResult<AccountDeletionEligibility> =
        ApiResult.Failure(AppStrings.ui_operation_failed_please_try_again_later)
    suspend fun applyAccountDeletion(request: AccountDeletionApplyRequest, token: String): ApiResult<AccountDeletionState> =
        ApiResult.Failure(AppStrings.ui_operation_failed_please_try_again_later)
    suspend fun withdrawAccountDeletion(requestId: String, operationId: String, token: String): ApiResult<AccountDeletionState> =
        ApiResult.Failure(AppStrings.ui_operation_failed_please_try_again_later)
    suspend fun cachedMe(token: String): JsonResult? = null
    suspend fun me(token: String): JsonResult
    suspend fun listDevices(token: String): JsonResult
    suspend fun deleteDevice(id: Long, token: String): JsonResult
    suspend fun updateProfile(command: UpdateProfileCommand, token: String): JsonResult
    suspend fun uploadAvatar(upload: ProfileAvatarUpload, token: String): JsonResult
    suspend fun removeAvatar(token: String): JsonResult
    suspend fun withdrawProfileReview(token: String): JsonResult
    suspend fun changePassword(command: ChangePasswordCommand, token: String): JsonResult
    suspend fun refreshToken(refreshToken: String): JsonResult
}
