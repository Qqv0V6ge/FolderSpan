package com.folderspan.pro.domain.usecase

import com.folderspan.pro.core.datastore.SessionManager
import com.folderspan.pro.domain.model.AccountDeletionState
import com.folderspan.pro.domain.model.AccountPhase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TimeSource

data class AccountIdentity(val origin: String, val userUuid: String, val generation: Long)

data class AccountLifecycleView(
    val identity: AccountIdentity? = null,
    val current: AccountDeletionState? = null,
    val confirmed: Boolean = false,
    val expired: Boolean = false,
    internal val expiresAtElapsedMillis: Long? = null,
) {
    val canWrite: Boolean get() = confirmed && !expired && current?.phase == AccountPhase.Active
}

/** Only server state is shared; credentials remain in SessionManager. */
class AccountLifecycleAccess(
    private val now: () -> Instant = { Clock.System.now() },
    private val elapsedMillis: () -> Long = monotonicElapsed(),
) {
    private val mutableState = MutableStateFlow(AccountLifecycleView())
    val state: StateFlow<AccountLifecycleView> = mutableState

    fun bind(identity: AccountIdentity, hint: AccountDeletionState? = null) {
        while (true) {
            val previous = mutableState.value
            if (previous.identity == identity || (previous.identity?.generation ?: -1) > identity.generation) return
            val next = AccountLifecycleView(identity, hint, expiresAtElapsedMillis = deadlineMark(hint, null))
            if (mutableState.compareAndSet(previous, next)) { checkDeadline(); return }
        }
    }

    fun accept(identity: AccountIdentity, current: AccountDeletionState, confirmed: Boolean = true): Boolean {
        current.validate()
        while (true) {
            val previous = mutableState.value
            if (previous.identity != identity || current.revision < (previous.current?.revision ?: -1)) return false
            if (previous.current != null && current.revision == previous.current.revision &&
                (current.phase != previous.current.phase || current.requestId != previous.current.requestId ||
                    current.coolingOffEndsAt != previous.current.coolingOffEndsAt)) return false
            if (previous.expired && current.phase == AccountPhase.Active) return false
            val previousMark = previous.expiresAtElapsedMillis.takeIf { previous.current?.requestId == current.requestId }
            val next = AccountLifecycleView(identity, current, confirmed = confirmed,
                expired = previous.expired || current.phase.expired, expiresAtElapsedMillis = deadlineMark(current, previousMark))
            if (mutableState.compareAndSet(previous, next)) { checkDeadline(); return true }
        }
    }

    fun restrict(identity: AccountIdentity, expired: Boolean = false) {
        while (true) {
            val previous = mutableState.value
            if (previous.identity != identity) return
            if (mutableState.compareAndSet(previous, previous.copy(confirmed = false, expired = previous.expired || expired))) return
        }
    }

    fun checkDeadline(): Boolean {
        while (true) {
            val current = mutableState.value
            val deadline = current.current?.deadline
            if (current.expired) return true
            if (deadline == null || current.current.phase == AccountPhase.Active ||
                now() < deadline && current.expiresAtElapsedMillis?.let { elapsedMillis() < it } != false) return false
            if (mutableState.compareAndSet(current, current.copy(expired = true, confirmed = false))) return true
        }
    }

    fun canWrite(identity: AccountIdentity): Boolean = !checkDeadline() &&
        mutableState.value.identity == identity && mutableState.value.canWrite

    private fun deadlineMark(current: AccountDeletionState?, previous: Long?): Long? {
        if (current?.phase == AccountPhase.Active) return null
        val deadline = current?.deadline ?: return null
        val candidate = elapsedMillis() + (deadline - now()).inWholeMilliseconds.coerceAtLeast(0)
        return previous?.let { minOf(it, candidate) } ?: candidate
    }

    fun clear() { mutableState.value = AccountLifecycleView() }
}

val SharedAccountLifecycle = AccountLifecycleAccess()

fun currentAccountIdentity(origin: String): AccountIdentity? = SessionManager.currentSession()?.userUuid
    ?.takeIf { it.isNotBlank() }?.let { AccountIdentity(origin, it, SessionManager.generation) }

private fun monotonicElapsed(): () -> Long {
    val start = TimeSource.Monotonic.markNow()
    return { start.elapsedNow().inWholeMilliseconds }
}
