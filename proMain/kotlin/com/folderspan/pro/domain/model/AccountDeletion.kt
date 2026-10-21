package com.folderspan.pro.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import com.folderspan.pro.core.common.apiDataOrSelf
import kotlin.time.Instant
import kotlin.uuid.Uuid

const val ACCOUNT_DELETION_CONTRACT = "account-deletion.v1"

@Serializable
enum class AccountPhase {
    @kotlinx.serialization.SerialName("active") Active,
    @kotlinx.serialization.SerialName("preparing") Preparing,
    @kotlinx.serialization.SerialName("cooling_off") CoolingOff,
    @kotlinx.serialization.SerialName("withdrawing") Withdrawing,
    @kotlinx.serialization.SerialName("pending_deletion") PendingDeletion,
    @kotlinx.serialization.SerialName("deleting") Deleting,
    @kotlinx.serialization.SerialName("deleted") Deleted;

    val expired: Boolean get() = this in setOf(PendingDeletion, Deleting, Deleted)
}

@Serializable
data class AccountDeletionBlocker(
    val ruleId: String,
    val messageKey: String,
    val message: String,
    val params: Map<String, String> = emptyMap(),
)

@Serializable
data class AccountDeletionEligibility(
    val canApply: Boolean,
    val contractVersion: String,
    val ruleSetDigest: String,
    val blockers: List<AccountDeletionBlocker>,
) {
    fun validate(): AccountDeletionEligibility = apply {
        require(contractVersion == ACCOUNT_DELETION_CONTRACT)
        require(Digest.matches(ruleSetDigest))
        require(!canApply || blockers.isEmpty())
    }
}

@Serializable
data class AccountDeletionState(
    val phase: AccountPhase,
    val revision: Long,
    val contractVersion: String,
    val ruleSetDigest: String,
    val blockers: List<AccountDeletionBlocker>,
    val requestId: String? = null,
    val status: String? = null,
    val acceptedAt: String? = null,
    val coolingOffEndsAt: String? = null,
) {
    val deadline: Instant? get() = coolingOffEndsAt?.let(Instant::parse)

    fun validate(): AccountDeletionState = apply {
        require(contractVersion == ACCOUNT_DELETION_CONTRACT && revision >= 0)
        require(Digest.matches(ruleSetDigest))
        requestId?.let { require(validAccountOperationId(it)) }
        status?.let { require(it in RequestStatuses) }
        acceptedAt?.let(Instant::parse)
        deadline
        if (phase != AccountPhase.Active || revision > 0) {
            require(revision > 0 && requestId != null && status != null)
        }
        if (phase == AccountPhase.Active) {
            require(if (revision == 0L) requestId == null && status == null else status in setOf("withdrawn", "blocked", "failed"))
        } else {
            require(status == when (phase) {
                AccountPhase.Preparing -> "preparing"
                AccountPhase.CoolingOff -> "cooling_off"
                AccountPhase.Withdrawing -> "withdrawing"
                AccountPhase.PendingDeletion -> "pending_deletion"
                AccountPhase.Deleting -> "deleting"
                AccountPhase.Deleted -> status.takeIf { it == "completed" || it == "deleted" }
                AccountPhase.Active -> null
            })
        }
        if (phase in setOf(AccountPhase.CoolingOff, AccountPhase.PendingDeletion, AccountPhase.Deleting, AccountPhase.Deleted)) {
            require(acceptedAt != null && deadline != null)
        }
        if (acceptedAt != null && deadline != null) require(Instant.parse(acceptedAt) < deadline!!)
    }
}

@Serializable
class AccountDeletionApplyRequest(val requestId: String, val password: String, val confirm: Boolean) {
    override fun toString(): String = "AccountDeletionApplyRequest(redacted)"
    fun isValid(): Boolean = validAccountOperationId(requestId) && confirm && validDeletionPassword(password)
}

@Serializable
data class AccountDeletionWithdrawRequest(val operationId: String)

fun validDeletionPassword(password: String): Boolean = password.isNotEmpty() && password.encodeToByteArray().size <= 72

fun validAccountOperationId(value: String): Boolean = runCatching {
    val uuid = Uuid.parse(value)
    uuid != Uuid.NIL && uuid.toString() == value
}.getOrDefault(false)

private val Digest = Regex("[a-f0-9]{64}")
private val RequestStatuses = setOf("preparing", "cooling_off", "withdrawing", "withdrawn", "blocked", "failed", "pending_deletion", "deleting", "deleted", "completed")
private val ContractJson = Json { ignoreUnknownKeys = true }

fun parseAccountDeletionState(payload: JsonElement): AccountDeletionState =
    ContractJson.decodeFromJsonElement(AccountDeletionState.serializer(), payload.apiDataOrSelf()).validate()

fun parseAccountDeletionEligibility(payload: JsonElement): AccountDeletionEligibility =
    ContractJson.decodeFromJsonElement(AccountDeletionEligibility.serializer(), payload.apiDataOrSelf()).validate()
