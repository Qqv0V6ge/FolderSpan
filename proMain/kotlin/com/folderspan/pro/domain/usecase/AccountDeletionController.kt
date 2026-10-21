package com.folderspan.pro.domain.usecase

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.datastore.AccountDeletionRecovery
import com.folderspan.pro.core.datastore.AccountDeletionRecoveryStore
import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.domain.model.AccountDeletionApplyRequest
import com.folderspan.pro.domain.model.AccountDeletionEligibility
import com.folderspan.pro.domain.model.AccountDeletionState
import com.folderspan.pro.domain.model.AccountPhase
import com.folderspan.pro.domain.repository.UserRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.uuid.Uuid

data class AccountDeletionUiState(
    val identity: AccountIdentity? = null,
    val current: AccountDeletionState? = null,
    val eligibility: AccountDeletionEligibility? = null,
    val busy: Boolean = false,
    val currentConfirmed: Boolean = false,
    val unknownResult: Boolean = false,
    val recoveryAvailable: Boolean = true,
    val errorKey: String? = null,
    val expired: Boolean = false,
) {
    val canApply: Boolean get() = !busy && currentConfirmed && !expired && recoveryAvailable && current?.phase == AccountPhase.Active &&
        eligibility?.canApply == true && eligibility.blockers.isEmpty()
}

class AccountDeletionController(
    private val repository: UserRepository,
    private val store: AccountDeletionRecoveryStore,
    val origin: String,
    val access: AccountLifecycleAccess = SharedAccountLifecycle,
) {
    private val mutableState = MutableStateFlow(AccountDeletionUiState())
    val state: StateFlow<AccountDeletionUiState> = mutableState
    private val mutex = Mutex()
    private var recovery: AccountDeletionRecovery? = null
    private val executor = AuthorizedUserRequestExecutor(repository::refreshToken)

    private fun bind(): AccountIdentity? {
        val identity = currentAccountIdentity(origin) ?: run {
            mutableState.value = AccountDeletionUiState()
            recovery = null
            return null
        }
        if (mutableState.value.identity != identity) {
            recovery = runCatching { store.read(origin, identity.userUuid) }.getOrNull()
            access.bind(identity, recovery?.lastState)
            mutableState.value = AccountDeletionUiState(identity = identity, current = recovery?.lastState,
                unknownResult = recovery?.pending == true, recoveryAvailable = recovery != null)
        }
        return identity
    }

    private fun matches(identity: AccountIdentity) = currentAccountIdentity(origin) == identity && mutableState.value.identity == identity

    suspend fun ensureWritable(token: String): Boolean {
        val identity = currentAccountIdentity(origin) ?: return false
        if (SessionManager.currentToken() != token) return false
        if (access.state.value.identity != identity || !access.state.value.confirmed) refresh()
        return currentAccountIdentity(origin) == identity && SessionManager.currentToken() == token && access.canWrite(identity)
    }

    suspend fun refresh(includeEligibility: Boolean = false) = mutex.withLock {
        val identity = bind() ?: return@withLock
        refreshCurrent(identity)
        if (includeEligibility && matches(identity)) {
            val result = request(identity) { repository.accountDeletionEligibility(it) }
            if (matches(identity)) mutableState.value = when (result) {
                is ApiResult.Success -> mutableState.value.copy(eligibility = result.data)
                is ApiResult.Failure -> mutableState.value.copy(eligibility = null, errorKey = result.messageKey ?: Unknown)
            }
        }
    }

    private suspend fun refreshCurrent(identity: AccountIdentity) {
        when (val result = request(identity) { repository.accountDeletionCurrent(it) }) {
            is ApiResult.Success -> install(identity, result.data)
            is ApiResult.Failure -> if (matches(identity)) {
                access.restrict(identity, result.messageKey == Expired)
                mutableState.value = mutableState.value.copy(currentConfirmed = false, errorKey = result.messageKey ?: Unknown, expired = access.checkDeadline())
            }
        }
    }

    suspend fun apply(password: String, confirmed: Boolean) = mutex.withLock {
        val identity = bind() ?: return@withLock
        val previous = mutableState.value
        if (!previous.canApply || !confirmed || access.checkDeadline()) return@withLock
        val old = recovery ?: return@withLock
        if (!access.canWrite(identity) && !(old.pending && access.state.value.current?.phase == AccountPhase.Active)) return@withLock
        val intent = if (old.clientRequestId != null && (old.pending || previous.current?.status !in setOf("withdrawn", "blocked", "failed"))) old
            else old.copy(clientRequestId = Uuid.random().toString(), serverRequestId = null, operationId = null, intentRevision = previous.current?.revision)
        val request = AccountDeletionApplyRequest(requireNotNull(intent.clientRequestId), password, confirmed)
        if (!request.isValid()) return@withLock
        if (!persist(intent.copy(pending = true))) return@withLock
        operate(identity) { token -> repository.applyAccountDeletion(request, token) }
    }

    suspend fun withdraw(confirmed: Boolean) = mutex.withLock {
        val identity = bind() ?: return@withLock
        if (!confirmed || mutableState.value.busy || access.checkDeadline()) return@withLock
        val current = mutableState.value.current ?: return@withLock
        if (current.phase !in setOf(AccountPhase.CoolingOff, AccountPhase.Withdrawing)) return@withLock
        val old = recovery ?: return@withLock
        val next = old.copy(serverRequestId = current.requestId,
            operationId = old.operationId ?: Uuid.random().toString(), pending = true,
            intentRevision = if (old.operationId == null) current.revision else old.intentRevision)
        if (!persist(next)) return@withLock
        operate(identity) { token -> repository.withdrawAccountDeletion(requireNotNull(next.serverRequestId), requireNotNull(next.operationId), token) }
    }

    private suspend fun operate(identity: AccountIdentity, action: suspend (String) -> ApiResult<AccountDeletionState>) {
        mutableState.value = mutableState.value.copy(busy = true, errorKey = null, unknownResult = true)
        access.restrict(identity)
        try {
            when (val result = request(identity, action)) {
                is ApiResult.Success -> install(identity, result.data, fromOperation = true)
                is ApiResult.Failure -> if (matches(identity)) {
                    mutableState.value = mutableState.value.copy(errorKey = result.messageKey ?: Unknown)
                    refreshCurrent(identity)
                    // A current active projection cannot resolve a lost apply response.
                    if (result.messageKey?.endsWith("identity_failed") == true) {
                        persist(recovery!!.copy(pending = false))
                        if (mutableState.value.currentConfirmed) mutableState.value.current?.let { access.accept(identity, it) }
                        mutableState.value = mutableState.value.copy(errorKey = result.messageKey, unknownResult = false)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            if (matches(identity)) mutableState.value = mutableState.value.copy(unknownResult = true, errorKey = Unknown)
            throw cancelled
        } finally {
            if (matches(identity)) mutableState.value = mutableState.value.copy(busy = false)
        }
    }

    private suspend fun <T> request(identity: AccountIdentity, action: suspend (String) -> ApiResult<T>): ApiResult<T> {
        if (!matches(identity)) return ApiResult.Failure("Session changed")
        return executor.execute(SessionManager.currentSession(), "account deletion", {}, action)
    }

    private fun install(identity: AccountIdentity, current: AccountDeletionState, fromOperation: Boolean = false) {
        if (!matches(identity)) return
        val old = recovery
        val historicalCompletion = current.status in setOf("withdrawn", "blocked", "failed") &&
            current.revision > (old?.intentRevision ?: Long.MAX_VALUE)
        val pending = old?.pending == true && current.phase == AccountPhase.Active && !fromOperation && !historicalCompletion
        if (!access.accept(identity, current, confirmed = !pending)) return
        mutableState.value = mutableState.value.copy(current = current, currentConfirmed = true, unknownResult = pending,
            errorKey = null, expired = access.checkDeadline())
        if (old != null) persist(old.copy(lastState = current.copy(blockers = emptyList()), serverRequestId = if (pending) old.serverRequestId else current.requestId ?: old.serverRequestId, pending = pending))
    }

    private fun persist(value: AccountDeletionRecovery): Boolean {
        recovery = value
        return runCatching { store.write(value) }.isSuccess.also { success ->
            mutableState.value = mutableState.value.copy(recoveryAvailable = success)
        }
    }

    companion object {
        const val Unknown = "user.account_deletion.unconfirmed"
        const val Expired = "user.account_deletion.expired"
    }
}
