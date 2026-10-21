package com.folderspan.pro.presentation.screen.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.folderspan.pro.domain.model.AccountPhase
import com.folderspan.pro.domain.usecase.AccountDeletionController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class AccountDeletionViewModel(val controller: AccountDeletionController) : ViewModel() {
    val state = controller.state
    private var polling: Job? = null
    private var operation: Job? = null

    fun start() {
        polling?.cancel()
        polling = viewModelScope.launch {
            controller.refresh(includeEligibility = true)
            for (wait in listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 30_000L, 30_000L, 30_000L)) {
                if (state.value.current?.phase !in setOf(AccountPhase.Preparing, AccountPhase.Withdrawing)) break
                delay(wait)
                controller.refresh()
            }
        }
    }

    fun apply(password: String, confirmed: Boolean) {
        if (operation?.isActive == true) return
        polling?.cancel()
        operation = viewModelScope.launch { controller.apply(password, confirmed); if (state.value.errorKey != "user.account_deletion.identity_failed") start() }
    }

    fun withdraw() {
        if (operation?.isActive == true) return
        polling?.cancel()
        operation = viewModelScope.launch { controller.withdraw(confirmed = true); start() }
    }

    fun stop() {
        polling?.cancel()
        operation?.cancel()
    }
}
