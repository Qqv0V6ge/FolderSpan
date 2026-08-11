package com.folderspan.pro.presentation.screen.feedback

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.datastore.AuthSession
import com.folderspan.pro.domain.model.FeedbackDownload
import com.folderspan.pro.domain.model.FeedbackUpdate
import com.folderspan.pro.domain.model.FeedbackUpload
import com.folderspan.pro.domain.usecase.FeedbackSessionService
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface FeedbackDetailEffect {
    data object Changed : FeedbackDetailEffect
    data object Deleted : FeedbackDetailEffect
    data class SaveDownload(val file: FeedbackDownload) : FeedbackDetailEffect
}

class FeedbackTicketDetailViewModel(
    uuid: String,
    private val sessionService: FeedbackSessionService,
    private val onUnauthorized: () -> Unit,
    private val metadata: FeedbackClientMetadata = FeedbackClientMetadata(),
) : ViewModel() {
    private val _state = MutableStateFlow(FeedbackTicketDetailUiState(uuid = uuid))
    val state: StateFlow<FeedbackTicketDetailUiState> = _state
    private val _effect = MutableSharedFlow<FeedbackDetailEffect>(extraBufferCapacity = 1)
    val effect: SharedFlow<FeedbackDetailEffect> = _effect
    private var session: AuthSession? = null
    private var loadJob: Job? = null
    private var operationJob: Job? = null

    fun onSessionChanged(session: AuthSession?) {
        this.session = session
    }

    fun load(force: Boolean = false, retainedMessage: String? = null) {
        if (_state.value.isLoading) return
        if (!force && _state.value.ticket != null) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null, refreshMessage = retainedMessage) }
            when (val result = sessionService.detail(_state.value.uuid, session, onUnauthorized)) {
                is ApiResult.Success -> {
                    _state.update {
                        it.copy(
                            ticket = result.data,
                            editContent = result.data.feedback.content,
                            errorMessage = null,
                        )
                    }
                    if (result.data.feedback.unreadCount > 0) markReadInBackground()
                }
                is ApiResult.Failure -> _state.update { state ->
                    if (state.ticket == null) state.copy(errorMessage = result.message)
                    else state.copy(refreshMessage = retainedMessage ?: result.message)
                }
            }
            _state.update { it.copy(isLoading = false) }
        }
    }

    fun onEditContentChange(value: String) = _state.update { it.copy(editContent = value.take(MaxFeedbackContentLength)) }
    fun onSupplementContentChange(value: String) = _state.update {
        it.copy(supplementContent = value.take(MaxFeedbackSupplementLength))
    }
    fun onWithdrawalReasonChange(value: String) = _state.update {
        it.copy(withdrawalReason = value.take(MaxFeedbackWithdrawalReasonLength))
    }

    fun update() = runOperation(
        operation = FeedbackDetailOperation.Update,
        block = { current ->
            val ticket = current.ticket?.feedback
            val error = feedbackContentValidationMessage(current.editContent)
            when {
                ticket == null -> ApiResult.Failure("")
                error != null -> ApiResult.Failure(error)
                else -> sessionService.update(
                    FeedbackUpdate(
                        uuid = current.uuid,
                        content = current.editContent,
                        appVersion = metadata.appVersion,
                        platform = metadata.platform,
                        category = ticket.category,
                    ),
                    session,
                    onUnauthorized,
                )
            }
        },
    )

    fun delete() = runOperation(
        operation = FeedbackDetailOperation.Delete,
        refreshAfterSuccess = false,
        block = { current -> sessionService.delete(current.uuid, session, onUnauthorized) },
        onSuccess = { _effect.tryEmit(FeedbackDetailEffect.Deleted) },
    )

    fun supplement() = runOperation(
        operation = FeedbackDetailOperation.Supplement,
        block = { current ->
            val content = current.supplementContent.trim()
            if (content.isEmpty()) ApiResult.Failure(strings.AppStrings.ui_feedback_supplement_required)
            else sessionService.supplement(current.uuid, content, session, onUnauthorized)
        },
        onSuccess = { _state.update { it.copy(supplementContent = "") } },
    )

    fun withdraw() = runOperation(
        operation = FeedbackDetailOperation.Withdraw,
        block = { current ->
            sessionService.withdraw(
                current.uuid,
                current.withdrawalReason.trim().takeIf(String::isNotEmpty),
                session,
                onUnauthorized,
            )
        },
    )

    fun upload(upload: FeedbackUpload) = runOperation(
        operation = FeedbackDetailOperation.Upload,
        block = { current -> sessionService.upload(current.uuid, upload, session, onUnauthorized) },
    )

    fun deleteAttachment(attachmentUuid: String) = runOperation(
        operation = FeedbackDetailOperation.DeleteAttachment,
        block = { current ->
            sessionService.deleteAttachment(current.uuid, attachmentUuid, session, onUnauthorized)
        },
    )

    fun download(attachmentUuid: String, fallbackFileName: String?) = runOperation(
        operation = FeedbackDetailOperation.Download,
        refreshAfterSuccess = false,
        refreshAfterFailure = false,
        block = { current -> sessionService.download(current.uuid, attachmentUuid, session, onUnauthorized) },
        onSuccess = { result ->
            _effect.tryEmit(
                FeedbackDetailEffect.SaveDownload(
                    result.copy(
                        fileName = sanitizeFeedbackAttachmentFileName(result.fileName)
                            ?: sanitizeFeedbackAttachmentFileName(fallbackFileName),
                    ),
                ),
            )
        },
    )

    fun cancelOperation() {
        operationJob?.cancel()
        operationJob = null
        loadJob?.cancel()
        _state.update { it.copy(operation = null, isLoading = false) }
    }

    fun reportMessage(message: String?) {
        _state.update { it.copy(refreshMessage = message?.takeIf(String::isNotBlank)) }
    }

    private fun markReadInBackground() {
        if (_state.value.operation != null) return
        viewModelScope.launch {
            _state.update { it.copy(operation = FeedbackDetailOperation.MarkRead) }
            val result = sessionService.markRead(_state.value.uuid, session, onUnauthorized)
            if (result is ApiResult.Success) {
                _state.update { state ->
                    state.copy(ticket = state.ticket?.copy(feedback = state.ticket.feedback.copy(unreadCount = 0)))
                }
                _effect.tryEmit(FeedbackDetailEffect.Changed)
            }
            _state.update { it.copy(operation = null) }
        }
    }

    private fun <T> runOperation(
        operation: FeedbackDetailOperation,
        refreshAfterSuccess: Boolean = true,
        refreshAfterFailure: Boolean = true,
        block: suspend (FeedbackTicketDetailUiState) -> ApiResult<T>,
        onSuccess: (T) -> Unit = {},
    ) {
        if (_state.value.operation != null) return
        _state.update { it.copy(operation = operation, refreshMessage = null) }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                when (val result = block(_state.value)) {
                    is ApiResult.Success -> {
                        onSuccess(result.data)
                        if (refreshAfterSuccess) {
                            _effect.tryEmit(FeedbackDetailEffect.Changed)
                            load(force = true)
                        }
                    }
                    is ApiResult.Failure -> _state.update {
                        it.copy(refreshMessage = result.message.takeIf(String::isNotBlank))
                    }.also {
                        if (refreshAfterFailure && _state.value.ticket != null) {
                            load(force = true, retainedMessage = result.message.takeIf(String::isNotBlank))
                        }
                    }
                }
            } finally {
                val currentJob = currentCoroutineContext()[Job]
                if (operationJob === currentJob) {
                    operationJob = null
                    _state.update { it.copy(operation = null) }
                }
            }
        }
        operationJob = job
        job.start()
    }
}

internal const val MaxFeedbackSupplementLength = 4_000
internal const val MaxFeedbackWithdrawalReasonLength = 1_000
