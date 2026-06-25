package app.filemanager.pro.presentation.screen.profile

import app.filemanager.pro.core.ui.components.AuthStatusTone
import app.filemanager.pro.core.common.sanitizeUserInput
import app.filemanager.pro.domain.repository.UserRepository
import app.filemanager.pro.domain.usecase.AuthorizedUserRequestExecutor
import app.filemanager.pro.data.mapper.displaySuccessMessageOrNull
import app.filemanager.pro.presentation.screen.profile.ChangePasswordUiState
import app.filemanager.pro.presentation.screen.profile.ProfileEffect
import app.filemanager.pro.presentation.screen.profile.SectionFeedback
import app.filemanager.pro.core.common.ApiResult
import app.filemanager.pro.core.datastore.AuthSession
import app.filemanager.pro.core.datastore.SessionManager
import app.filemanager.pro.core.common.isUnauthorized
import app.filemanager.pro.domain.model.ChangePasswordCommand
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ChangePasswordViewModel(
    private val repository: UserRepository,
) : ViewModel() {
    private val executor = AuthorizedUserRequestExecutor(repository::refreshToken)
    private val _state = MutableStateFlow(ChangePasswordUiState())
    val state: StateFlow<ChangePasswordUiState> = _state
    private val effects = Channel<ProfileEffect>(capacity = Channel.BUFFERED)
    val effect = effects.receiveAsFlow()
    private var session: AuthSession? = null

    fun onSessionChanged(session: AuthSession?) {
        this.session = session
    }

    fun onOldPasswordChange(value: String) {
        _state.update {
            it.copy(
                oldPassword = sanitizeUserInput(value),
                feedback = null,
                oldPasswordFieldError = null,
            )
        }
    }

    fun onNewPasswordChange(value: String) {
        _state.update {
            it.copy(
                newPassword = sanitizeUserInput(value),
                feedback = null,
                newPasswordFieldError = null,
                confirmPasswordFieldError = null,
            )
        }
    }

    fun onConfirmPasswordChange(value: String) {
        _state.update {
            it.copy(
                confirmPassword = sanitizeUserInput(value),
                feedback = null,
                confirmPasswordFieldError = null,
            )
        }
    }

    fun toggleOldPasswordVisibility() {
        _state.update { it.copy(oldPasswordVisible = !it.oldPasswordVisible) }
    }

    fun toggleNewPasswordVisibility() {
        _state.update { it.copy(newPasswordVisible = !it.newPasswordVisible) }
    }

    fun toggleConfirmPasswordVisibility() {
        _state.update { it.copy(confirmPasswordVisible = !it.confirmPasswordVisible) }
    }

    fun submit() {
        val current = _state.value
        if (current.isSubmitting) return
        val oldPasswordError = if (current.oldPassword.isBlank()) "请输入旧密码。" else null
        val newPasswordError = if (current.newPassword.length < 8) "新密码至少需要 8 位。" else null
        val confirmPasswordError = when {
            current.confirmPassword.isBlank() -> "请再次输入新密码。"
            current.newPassword != current.confirmPassword -> "两次输入的新密码不一致。"
            else -> null
        }
        if (oldPasswordError != null || newPasswordError != null || confirmPasswordError != null) {
            _state.update {
                it.copy(
                    oldPasswordFieldError = oldPasswordError,
                    newPasswordFieldError = newPasswordError,
                    confirmPasswordFieldError = confirmPasswordError,
                )
            }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isSubmitting = true, feedback = null) }
            val activeSession = SessionManager.currentSession() ?: session
            when (
                val result = executor.execute(
                    session = activeSession,
                    actionLabel = "修改密码",
                    onUnauthorized = ::emitLoggedOut,
                ) { token ->
                    repository.changePassword(
                        command = ChangePasswordCommand(
                            oldPassword = current.oldPassword,
                            newPassword = current.newPassword,
                        ),
                        token = token,
                    )
                }
            ) {
                is ApiResult.Success -> _state.update {
                    it.copy(
                        oldPassword = "",
                        newPassword = "",
                        confirmPassword = "",
                        oldPasswordVisible = false,
                        newPasswordVisible = false,
                        confirmPasswordVisible = false,
                        feedback = SectionFeedback(
                            tone = AuthStatusTone.Success,
                            text = result.data.displaySuccessMessageOrNull() ?: "密码已更新。",
                        ),
                    )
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
