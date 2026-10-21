package com.folderspan.pro.presentation.screen.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.domain.model.*
import com.folderspan.pro.domain.repository.AccountManagementRepository
import com.folderspan.pro.domain.repository.UserRepository
import com.folderspan.pro.domain.usecase.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import strings.AppStrings

data class AccountManagementUiState(
    val section: AccountManagementSection = AccountManagementSection.Publications,
    val page: Int = 1,
    val data: AccountManagementData = AccountManagementData(),
    val selected: String? = null,
    val loading: Boolean = true,
    val submitting: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
)

class AccountManagementViewModel(
    private val repository: AccountManagementRepository,
    userRepository: UserRepository,
    private val lifecycle: AccountDeletionController,
    initialSection: AccountManagementSection,
) : ViewModel() {
    private val owner = currentAccountIdentity(lifecycle.origin)
    private val mutableState = MutableStateFlow(AccountManagementUiState(section = initialSection))
    val state: StateFlow<AccountManagementUiState> = mutableState
    private val executor = AuthorizedUserRequestExecutor(userRepository::refreshToken)
    private var job: Job? = null

    fun refresh(section: AccountManagementSection = state.value.section, page: Int = state.value.page) {
        if (owner != currentAccountIdentity(lifecycle.origin) || state.value.submitting || page < 1) return
        job?.cancel()
        mutableState.value = if (section != state.value.section || page != state.value.page) AccountManagementUiState(section, page)
            else state.value.copy(loading = true, error = null, notice = null)
        job = viewModelScope.launch {
            lifecycle.refresh()
            load()
        }
    }

    fun select(id: String?) { mutableState.value = state.value.copy(selected = id) }

    fun unpublish(publication: AccountPublication) {
        if (owner != currentAccountIdentity(lifecycle.origin) || state.value.submitting) return
        val identity = currentAccountIdentity(lifecycle.origin) ?: return
        mutableState.value = state.value.copy(submitting = true, error = null, notice = null)
        job?.cancel()
        job = viewModelScope.launch {
            try {
                val result = executor.execute(SessionManager.currentSession(), "unpublish", {}) { token ->
                    if (!lifecycle.ensureWritable(token)) ApiResult.Failure(AppStrings.ui_account_deletion_restricted)
                    else repository.unpublish(publication, token)
                }
                if (currentAccountIdentity(lifecycle.origin) != identity) return@launch
                when (result) {
                    is ApiResult.Success -> {
                        load()
                        mutableState.value = state.value.copy(notice = AppStrings.ui_account_management_unpublished)
                    }
                    is ApiResult.Failure -> mutableState.value = state.value.copy(error = result.message)
                }
            } finally {
                if (currentAccountIdentity(lifecycle.origin) == identity) mutableState.value = state.value.copy(submitting = false)
            }
        }
    }

    private suspend fun load() {
        val identity = currentAccountIdentity(lifecycle.origin) ?: return
        val current = state.value
        val result = executor.execute(SessionManager.currentSession(), "account management", {}) {
            repository.load(current.section, current.page, it)
        }
        if (currentAccountIdentity(lifecycle.origin) != identity) return
        mutableState.value = when (result) {
            is ApiResult.Success -> state.value.copy(data = result.data, loading = false, error = null)
            is ApiResult.Failure -> state.value.copy(loading = false, error = result.message)
        }
    }

    fun stop() { job?.cancel() }
}
