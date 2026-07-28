package com.folderspan.pro.presentation.screen.profile

import strings.AppStrings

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
import com.folderspan.pro.domain.model.UpdateProfileCommand
import com.folderspan.pro.domain.repository.UserRepository
import com.folderspan.pro.domain.usecase.AuthorizedUserRequestExecutor
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class EditProfileViewModel(
    private val repository: UserRepository,
) : ViewModel() {
    private val executor = AuthorizedUserRequestExecutor(repository::refreshToken)
    private val _state = MutableStateFlow(EditProfileUiState())
    val state: StateFlow<EditProfileUiState> = _state
    private val effects = Channel<ProfileEffect>(capacity = Channel.BUFFERED)
    val effect = effects.receiveAsFlow()
    private var session: AuthSession? = null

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
                                avatar = parsedProfile.avatar.orEmpty(),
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

    fun onAvatarChange(value: String) {
        _state.update { it.copy(avatar = sanitizeUserInput(value), feedback = null) }
    }

    fun onSignatureChange(value: String) {
        _state.update { it.copy(signature = sanitizeUserInput(value), feedback = null) }
    }

    fun submit() {
        val current = _state.value
        if (current.isSubmitting) return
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
                            avatar = current.avatar.trim().takeIf { it.isNotEmpty() },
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
                            avatar = current.avatar.trim().takeIf { it.isNotEmpty() },
                            signature = current.signature.trim().takeIf { it.isNotEmpty() },
                        )
                    _state.update {
                        it.copy(
                            profile = updatedProfile,
                            name = updatedProfile?.name ?: trimmedName,
                            avatar = updatedProfile?.avatar ?: current.avatar,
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

    private fun emitLoggedOut() {
        viewModelScope.launch {
            effects.send(ProfileEffect.LoggedOut)
        }
    }
}
