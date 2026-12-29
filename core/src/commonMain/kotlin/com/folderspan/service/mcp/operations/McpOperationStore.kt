package com.folderspan.service.mcp.operations

import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.db.SqlDriver
import com.folderspan.db.FolderSpanDatabase
import com.folderspan.db.McpOperation
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.utils.DatabaseReady
import com.folderspan.utils.executeAsListAwait
import com.folderspan.utils.executeAsOneOrNullAwait
import korlibs.crypto.SecureRandom
import korlibs.crypto.sha256
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

@Serializable
data class McpOperationItem(val index: Int, val status: String, val code: String? = null, val taskId: Long? = null)

@Serializable
data class McpOperationDetails(
    val taskId: Long? = null,
    val runId: Long? = null,
    val downloadId: String? = null,
    val businessId: String? = null,
    val progressCurrent: Long? = null,
    val progressTotal: Long? = null,
    val code: String? = null,
    val items: List<McpOperationItem> = emptyList(),
    val availableActions: List<String> = emptyList(),
    val releasedBytes: Long? = null,
) {
    internal fun resultStatus(): String = when {
        items.any { it.status == "queued" } -> "queued"
        items.any { it.status == "running" } -> "running"
        items.any { it.status == "waiting_conditions" } -> "waiting_conditions"
        items.any { it.status == "uncertain" } -> "uncertain"
        items.any { it.status == "canceled" } -> if (items.any { it.status == "succeeded" }) "partial" else "canceled"
        items.any { it.status == "failed" } -> if (items.all { it.status == "failed" }) "failed" else "partial"
        items.any { it.status == "skipped" } -> "partial"
        taskId != null || downloadId != null -> "queued"
        else -> "succeeded"
    }
}

@Serializable
data class McpOperationRecord(
    val operationId: String,
    val action: String,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
    val expiresAt: Long?,
    val details: McpOperationDetails,
    @Transient val lookupId: String = "",
    @Transient val generation: Long = 0L,
)

data class McpSubmission(val operation: McpOperationRecord, val created: Boolean)

data class McpAuditEntry(
    val operationId: String,
    val lookupId: String,
    val action: String,
    val status: String,
    val createdAt: Long,
    val code: String?,
)

private const val DAY = 86_400_000L
private const val APPROVAL_TIMEOUT = 15 * 60_000L
private val waiting = setOf("pending_approval", "pending_business")
private val terminal = setOf("succeeded", "partial", "failed", "denied", "expired", "canceled")
private val states = waiting + terminal + setOf("accepted", "queued", "waiting_conditions", "running", "uncertain")
private val actionName = Regex("[a-z][a-z0-9_.]{0,119}")
private val stableId = Regex("[A-Za-z0-9_-]{1,128}")
private val errorCodes = setOf(
    "approval_required", "preview_required", "pending_deletions", "invalid_argument", "invalid_state",
    "conflict", "not_connected", "not_found", "permission_denied", "unsupported", "task_cleanup_failed",
    "io_error", "internal_error", "cancelled", "interrupted", "expired", "waiting_conditions", "uncertain",
    "denied", "confirmation_unavailable", "plugin_failed", "signer_mismatch", "timeout",
    "account_required", "purchase_required", "refunded", "revoked", "credential_expired",
    "authorization_unreachable", "package_untrusted", "device_proof_invalid", "challenge_expired",
    "session_expired", "request_conflict", "authorization_unavailable",
)
private val nextActions = setOf(
    "pause", "resume", "cancel", "start", "retry", "verify", "delete", "restart", "update_source",
    "resolve_conflict", "review", "open_preview", "reauthorize", "wait", "refresh", "keep_both", "overwrite",
)

private fun String?.safeCode(): String? = this?.let { if (it in errorCodes) it else "internal_error" }
private fun String?.safeId(): String? = this?.takeIf { it.matches(stableId) && !it.startsWith("fmcp_") }

private fun McpOperationDetails.sanitized(): McpOperationDetails = copy(
    code = code.safeCode(),
    downloadId = downloadId.safeId(),
    businessId = businessId.safeId(),
    items = items.map {
        require(it.index >= 0 && (it.status in states || it.status == "skipped"))
        it.copy(code = it.code.safeCode())
    },
    availableActions = availableActions.filter { it in nextActions },
)

private fun JsonElement.canonical(): JsonElement = when (this) {
    is JsonObject -> JsonObject(keys.sorted().associateWith { getValue(it).canonical() })
    is JsonArray -> JsonArray(map { it.canonical() })
    else -> this
}

private fun String.digest(): String = encodeToByteArray().sha256().hexLower
private fun requestHash(action: String, arguments: JsonObject) =
    (action + "\n" + JsonObject(arguments - "requestId").canonical()).digest()

private fun McpOperation.checkRequest(hash: String) {
    if (planHash != hash) throw McpAutomationException("conflict", "requestId was already used for a different plan")
}
private fun newOperationId() = ByteArray(32).also(SecureRandom::nextBytes).sha256().hexLower

class McpOperationStore(
    database: FolderSpanDatabase,
    driver: SqlDriver,
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val queries = database.mcpOperationQueries
    private val transactions = object : SuspendingTransacterImpl(driver) {}
    private val mutex = Mutex()
    private var recovered = false

    private suspend fun <T> atomic(block: suspend (Long) -> T): T = mutex.withLock {
        DatabaseReady.await()
        val now = nowMillis()
        if (!recovered) {
            transactions.transactionWithResult {
                for (row in queries.interrupted().executeAsListAwait()) {
                    val next = if (row.status in waiting) "expired" else "uncertain"
                    move(row, next, row.details().copy(code = "interrupted", availableActions = emptyList()), now)
                }
            }
            recovered = true
        }
        transactions.transactionWithResult {
            queries.prune(now - DAY).await()
            queries.pruneLog(now - 30 * DAY).await()
            for (row in queries.expired(now).executeAsListAwait()) {
                move(row, "expired", McpOperationDetails(code = "expired"), now)
            }
            block(now)
        }
    }

    suspend fun recoverInterrupted() = atomic { Unit }

    // A retry may arrive after the first request changed or removed the resource.
    suspend fun replay(
        principal: McpTokenPrincipal,
        action: String,
        arguments: JsonObject,
        requestId: String,
    ): McpOperationRecord? = atomic {
        val row = queries.byRequest(principal.lookupId, principal.generation, requestId.digest())
            .executeAsOneOrNullAwait() ?: return@atomic null
        row.checkRequest(requestHash(action, arguments))
        row.record()
    }

    suspend fun begin(
        principal: McpTokenPrincipal,
        action: String,
        arguments: JsonObject,
        requestId: String?,
        status: String = "accepted",
        expiresAt: Long? = null,
    ): McpSubmission = atomic { now ->
        require(actionName.matches(action) && !action.startsWith("fmcp_"))
        require(status == "accepted" || status in waiting)
        if (requestId == null && status !in waiting || requestId != null && (requestId.isBlank() || requestId.length > 256)) {
            throw McpAutomationException("invalid_argument", "a valid requestId is required")
        }
        val key = requestId?.digest()
        val plan = requestHash(action, arguments)
        val owner = principal.lookupId
        val generation = principal.generation
        val expiry = if (status in waiting) minOf(expiresAt ?: Long.MAX_VALUE, now + APPROVAL_TIMEOUT) else null
        if (expiry != null && expiry <= now) throw McpAutomationException("invalid_state", "approval expired")
        if (key == null) {
            queries.pendingPlan(owner, generation, plan).executeAsOneOrNullAwait()?.let {
                return@atomic McpSubmission(it.record(), false)
            }
        }
        val id = newOperationId()
        queries.reserve(id, owner, generation, key, plan, action, status, now, expiry).await()
        val row = checkNotNull(
            if (key != null) queries.byRequest(owner, generation, key).executeAsOneOrNullAwait()
            else queries.owned(owner, generation, id).executeAsOneOrNullAwait()
        )
        row.checkRequest(plan)
        val created = row.operationId == id
        if (created) log(id, owner, action, status, now, null)
        McpSubmission(row.record(), created)
    }

    suspend fun get(principal: McpTokenPrincipal, operationId: String): McpOperationRecord? = atomic {
        queries.owned(principal.lookupId, principal.generation, operationId).executeAsOneOrNullAwait()?.record()
    }

    suspend fun list(principal: McpTokenPrincipal, offset: Int = 0, limit: Int = 50): List<McpOperationRecord> = atomic {
        require(offset >= 0 && limit in 1..201)
        queries.ownedPage(principal.lookupId, principal.generation, limit.toLong(), offset.toLong())
            .executeAsListAwait().map { it.record() }
    }

    suspend fun transition(
        principal: McpTokenPrincipal,
        operationId: String,
        expected: String,
        status: String,
        details: McpOperationDetails = McpOperationDetails(),
    ): Boolean = atomic { now ->
        val row = queries.owned(principal.lookupId, principal.generation, operationId).executeAsOneOrNullAwait()
            ?: return@atomic false
        if (row.status != expected || expected in terminal || status !in states) return@atomic false
        if (status == expected && status != "running" &&
            (status !in setOf("queued", "waiting_conditions", "uncertain") || details == row.details())) return@atomic false
        if (expected == "running" && details.items.isEmpty() &&
            status in setOf("failed", "canceled", "denied", "uncertain")
        ) {
            // A late exception or revocation must not erase already recorded file operations.
            val progress = row.details()
            if (progress.items.isNotEmpty()) {
                val next = if (status != "uncertain" && progress.items.any { it.status == "succeeded" }) "partial" else status
                return@atomic move(row, next, progress.copy(code = details.code.safeCode(), availableActions = emptyList()), now)
            }
        }
        move(row, status, details.sanitized(), now)
    }

    private suspend fun move(row: McpOperation, status: String, details: McpOperationDetails, now: Long): Boolean {
        val expiry = if (status in waiting) row.expiresAt ?: now + APPROVAL_TIMEOUT else null
        val changed = queries.transition(status, now, expiry, Json.encodeToString(details), row.operationId,
            row.tokenLookupId, row.generation, row.status).await()
        if (changed == 0L) return false
        if (status != row.status) log(row.operationId, row.tokenLookupId, row.action, status, now, details.code)
        return true
    }

    private suspend fun log(id: String, owner: String, action: String, status: String, now: Long, code: String?) {
        queries.appendLog(id, owner, action, status, now, code.safeCode()).await()
    }

    suspend fun recordAudit(principal: McpTokenPrincipal, action: String, status: String, code: String? = null) =
        atomic { now ->
            require(status in states && actionName.matches(action) && !action.startsWith("fmcp_"))
            log(newOperationId(), principal.lookupId, action, status, now, code)
        }

    suspend fun audit(
        lookupId: String? = null, from: Long? = null, until: Long? = null, action: String? = null,
        status: String? = null, offset: Int = 0, limit: Int = 50,
    ): List<McpAuditEntry> = atomic {
        require(offset >= 0 && limit in 1..201)
        queries.audit(lookupId.orEmpty(), from ?: 0L, until ?: Long.MAX_VALUE, action.orEmpty(),
            status.orEmpty(), limit.toLong(), offset.toLong()).executeAsListAwait().map {
            McpAuditEntry(it.operationId, it.tokenLookupId, it.action, it.status, it.createdAt, it.code)
        }
    }

    suspend fun clearAudit() = atomic { queries.clearLog().await(); Unit }

    private fun McpOperation.details() = Json.decodeFromString<McpOperationDetails>(detailsJson)
    private fun McpOperation.record(): McpOperationRecord {
        val summary = when (status) {
            "pending_approval" -> McpOperationDetails(code = "approval_required", availableActions = listOf("review"))
            "pending_business" -> if (action != "folderspan_sync_run") {
                McpOperationDetails(code = "confirmation_unavailable", availableActions = listOf("review"))
            } else McpOperationDetails(code = "preview_required", availableActions = listOf("open_preview"))
            else -> details()
        }
        return McpOperationRecord(operationId, action, status, createdAt, updatedAt, expiresAt, summary, tokenLookupId, generation)
    }
}
