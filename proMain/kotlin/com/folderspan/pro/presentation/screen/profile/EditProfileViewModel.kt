package com.folderspan.pro.presentation.screen.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.isUnauthorized
import com.folderspan.pro.core.common.sanitizeUserInput
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.core.ui.components.AuthStatusTone
import com.folderspan.pro.data.mapper.displaySuccessMessageOrNull
import com.folderspan.pro.data.mapper.toUserProfileViewData
import com.folderspan.pro.domain.model.ProfileAvatarUpload
import com.folderspan.pro.domain.model.UpdateProfileCommand
import com.folderspan.pro.domain.repository.UserRepository
import com.folderspan.pro.domain.usecase.AuthorizedUserRequestExecutor
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import strings.AppStrings

class EditProfileViewModel(
    private val repository: UserRepository,
) : ViewModel() {
    private val executor = AuthorizedUserRequestExecutor(repository::refreshToken)
    private val _state = MutableStateFlow(EditProfileUiState())
    val state: StateFlow<EditProfileUiState> = _state
    private val effects = Channel<ProfileEffect>(capacity = Channel.BUFFERED)
    val effect = effects.receiveAsFlow()
    private var session: AuthSession? = null
    private var lastAvatarAction: AvatarAction? = null

    fun onSessionChanged(session: AuthSession?) {
        this.session = session
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, pageErrorMessage = null) }
            val activeSession = SessionManager.currentSession() ?: session
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = AppStrings.ui_load_data_editing_page,
                    onUnauthorized = ::emitLoggedOut,
                ) { token ->
                    repository.me(token)
                }
            ) {
                is ApiResult.Success -> {
                    val parsedProfile = result.data.toUserProfileViewData()
                    if (parsedProfile == null) {
                        _state.update { it.copy(pageErrorMessage = AppStrings.ui_data_cannot_displayed_moment_please_try_again_later) }
                    } else {
                        _state.update {
                            it.copy(
                                profile = parsedProfile,
                                name = parsedProfile.name,
                                signature = parsedProfile.signature.orEmpty(),
                            )
                        }
                    }
                }

                is ApiResult.Failure -> {
                    if (!result.isUnauthorized()) {
                        _state.update { it.copy(pageErrorMessage = result.message) }
                    }
                }
            }
            _state.update { it.copy(isLoading = false) }
        }
    }

    fun onNameChange(value: String) {
        _state.update {
            it.copy(
                name = sanitizeUserInput(value),
                feedback = null,
                nameFieldError = null,
            )
        }
    }

    fun onSignatureChange(value: String) {
        _state.update { it.copy(signature = sanitizeUserInput(value), feedback = null) }
    }

    fun onAvatarPictureOutcome(outcome: AvatarPictureOutcome) {
        if (_state.value.isAvatarSubmitting || _state.value.isSubmitting) return
        when (outcome) {
            AvatarPictureOutcome.Cancelled -> Unit
            is AvatarPictureOutcome.Failed -> {
                _state.update {
                    it.copy(
                        avatarFeedback = SectionFeedback(
                            tone = AuthStatusTone.Error,
                            text = outcome.message,
                        ),
                        canRetryAvatarAction = false,
                    )
                }
            }
            is AvatarPictureOutcome.Delivered -> startAvatarAction(
                AvatarAction.Upload(outcome.picture),
            )
        }
    }

    fun requestAvatarRemoval() {
        val current = _state.value
        if (current.isAvatarSubmitting || current.isSubmitting || current.profile?.avatar.isNullOrBlank()) return
        _state.update { it.copy(isAvatarRemovalConfirmationVisible = true) }
    }

    fun declineAvatarRemoval() {
        _state.update { it.copy(isAvatarRemovalConfirmationVisible = false) }
    }

    fun confirmAvatarRemoval() {
        _state.update { it.copy(isAvatarRemovalConfirmationVisible = false) }
        startAvatarAction(AvatarAction.Remove)
    }

    fun retryAvatarAction() {
        val action = lastAvatarAction ?: return
        if (!_state.value.canRetryAvatarAction) return
        startAvatarAction(action)
    }

    fun submit() {
        val current = _state.value
        if (current.isSubmitting || current.isAvatarSubmitting) return
        val trimmedName = current.name.trim()
        if (trimmedName.isBlank()) {
            _state.update { it.copy(nameFieldError = AppStrings.ui_please_enter_nickname) }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isSubmitting = true, feedback = null) }
            val activeSession = SessionManager.currentSession() ?: session
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = AppStrings.ui_update_user_profile,
                    onUnauthorized = ::emitLoggedOut,
                ) { token ->
                    repository.updateProfile(
                        command = UpdateProfileCommand(
                            name = trimmedName,
                            signature = current.signature.trim().takeIf { it.isNotEmpty() },
                        ),
                        token = token,
                    )
                }
            ) {
                is ApiResult.Success -> {
                    val updatedProfile = result.data.toUserProfileViewData()
                        ?: current.profile?.copy(
                            name = trimmedName,
                            signature = current.signature.trim().takeIf { it.isNotEmpty() },
                        )
                    _state.update {
                        it.copy(
                            profile = updatedProfile,
                            name = updatedProfile?.name ?: trimmedName,
                            signature = updatedProfile?.signature ?: current.signature,
                            feedback = SectionFeedback(
                                tone = AuthStatusTone.Success,
                                text = result.data.displaySuccessMessageOrNull() ?: AppStrings.ui_information_has_been_updated,
                            ),
                        )
                    }
                }

                is ApiResult.Failure -> {
                    if (!result.isUnauthorized()) {
                        _state.update {
                            it.copy(
                                feedback = SectionFeedback(
                                    tone = AuthStatusTone.Error,
                                    text = result.message,
                                ),
                            )
                        }
                    }
                }
            }
            _state.update { it.copy(isSubmitting = false) }
        }
    }

    private fun startAvatarAction(action: AvatarAction) {
        val current = _state.value
        if (current.isAvatarSubmitting || current.isSubmitting) return
        lastAvatarAction = action
        _state.update {
            it.copy(
                isAvatarSubmitting = true,
                isAvatarRemovalConfirmationVisible = false,
                avatarFeedback = null,
                canRetryAvatarAction = false,
            )
        }
        viewModelScope.launch {
            val activeSession = SessionManager.currentSession() ?: session
            val isRemoval = action is AvatarAction.Remove
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = if (isRemoval) {
                        AppStrings.ui_profile_avatar_remove
                    } else {
                        AppStrings.ui_profile_avatar_choose
                    },
                    onUnauthorized = ::emitLoggedOut,
                ) { token ->
                    when (action) {
                        AvatarAction.Remove -> repository.removeAvatar(token)
                        is AvatarAction.Upload -> repository.uploadAvatar(
                            upload = ProfileAvatarUpload(
                                bytes = action.picture.bytes,
                                contentType = action.picture.contentType,
                            ),
                            token = token,
                        )
                    }
                }
            ) {
                is ApiResult.Success -> {
                    val updatedProfile = result.data.toUserProfileViewData()
                    if (updatedProfile == null) {
                        _state.update {
                            it.copy(
                                avatarFeedback = SectionFeedback(
                                    tone = AuthStatusTone.Error,
                                    text = if (isRemoval) {
                                        AppStrings.ui_profile_avatar_remove_failed
                                    } else {
                                        AppStrings.ui_profile_avatar_upload_failed
                                    },
                                ),
                                canRetryAvatarAction = true,
                            )
                        }
                    } else {
                        lastAvatarAction = null
                        _state.update {
                            it.copy(
                                profile = updatedProfile,
                                avatarFeedback = SectionFeedback(
                                    tone = AuthStatusTone.Success,
                                    text = if (isRemoval) {
                                        AppStrings.ui_profile_avatar_remove_success
                                    } else {
                                        AppStrings.ui_profile_avatar_upload_success
                                    },
                                ),
                                canRetryAvatarAction = false,
                            )
                        }
                    }
                }
                is ApiResult.Failure -> {
                    if (result.isUnauthorized()) {
                        lastAvatarAction = null
                    } else {
                        _state.update {
                            it.copy(
                                avatarFeedback = SectionFeedback(
                                    tone = AuthStatusTone.Error,
                                    text = result.message,
                                ),
                                canRetryAvatarAction = true,
                            )
                        }
                    }
                }
            }
            _state.update { it.copy(isAvatarSubmitting = false) }
        }
    }

    private fun emitLoggedOut() {
        viewModelScope.launch {
            effects.send(ProfileEffect.LoggedOut)
        }
    }
}

private sealed interface AvatarAction {
    data class Upload(val picture: DeliveredAvatarPicture) : AvatarAction
    data object Remove : AvatarAction
}
