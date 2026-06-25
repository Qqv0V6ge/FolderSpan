package app.filemanager.pro.presentation.screen.profile

import app.filemanager.pro.core.ui.components.AuthStatusTone
import app.filemanager.pro.core.common.sanitizeUserInput
import app.filemanager.pro.domain.repository.UserRepository
import app.filemanager.pro.domain.usecase.AuthorizedUserRequestExecutor
import app.filemanager.pro.data.mapper.displaySuccessMessageOrNull
import app.filemanager.pro.data.mapper.toUserProfileViewData
import app.filemanager.pro.presentation.screen.profile.EditProfileUiState
import app.filemanager.pro.presentation.screen.profile.ProfileEffect
import app.filemanager.pro.presentation.screen.profile.SectionFeedback
import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.datastore.AuthSession
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.pro.core.common.isUnauthorized
import app.filemanager.pro.domain.model.UpdateProfileCommand
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
                    actionLabel = "加载资料编辑页",
                    onUnauthorized = ::emitLoggedOut,
                ) { token ->
                    repository.me(token)
                }
            ) {
                is ApiResult.Success -> {
                    val parsedProfile = result.data.toUserProfileViewData()
                    if (parsedProfile == null) {
                        _state.update { it.copy(pageErrorMessage = "资料接口返回的数据格式不正确。") }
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
            _state.update { it.copy(nameFieldError = "请输入昵称。") }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isSubmitting = true, feedback = null) }
            val activeSession = SessionManager.currentSession() ?: session
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = "更新用户资料",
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
                                text = result.data.displaySuccessMessageOrNull() ?: "资料已更新。",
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
