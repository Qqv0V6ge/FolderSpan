package com.folderspan.service.mcp.operations

import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenRepository
import com.folderspan.service.mcp.automation.McpAutomationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock

private val unsafeNotice = Regex(
    """fmcp_|authorization\s*[:=]|bearer\s+|https?://[^\s/]+@|https?://\S*\?|(?:password|secret|token)\s*[:=]""",
    RegexOption.IGNORE_CASE,
)

data class McpApproval(
    val operationId: String,
    val caller: String,
    val action: String,
    val summary: String,
    val expiresAt: Long,
)

class McpApprovalQueue(
    private val store: McpOperationStore,
    private val tokens: McpTokenRepository,
    private val scope: CoroutineScope,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private data class Request(
        val notice: McpApproval,
        val owner: McpTokenPrincipal,
        val status: String,
        val businessReady: (() -> Boolean)?,
        val resume: suspend (McpTokenPrincipal) -> McpOperationDetails,
    )

    private val lock = Mutex()
    private val requests = mutableMapOf<String, Request>()
    private val notices = MutableStateFlow<List<McpApproval>>(emptyList())
    val pending: StateFlow<List<McpApproval>> = notices.asStateFlow()

    // Only the in-process continuation holds the request. Restart invalidates unfinished approvals.
    internal suspend fun submit(
        owner: McpTokenPrincipal,
        action: String,
        plan: JsonObject,
        summary: String,
        requestId: String? = null,
        businessReady: (() -> Boolean)? = null,
        planExpiresAt: Long? = null,
        resume: suspend (McpTokenPrincipal) -> McpOperationDetails,
    ): McpOperationRecord = lock.withLock {
        // A truncated or redacted target cannot be meaningfully approved.
        if (summary.isBlank() || summary.length > 16_384 || unsafeNotice.containsMatchIn(summary) ||
            summary.any { it.isISOControl() && it != '\n' }) {
            throw McpAutomationException("unsupported", "review this operation in FolderSpan")
        }
        if (requests.size >= 64) throw McpAutomationException("conflict", "too many pending approvals")
        val status = if (businessReady?.invoke() == false) "pending_business" else "pending_approval"
        val expiresAt = listOfNotNull(owner.policy.expiresAt, planExpiresAt).minOrNull()
        val submission = store.begin(owner, action, plan, requestId, status, expiresAt)
        val operation = submission.operation
        if (submission.created) {
            val id = operation.operationId
            val expires = checkNotNull(operation.expiresAt)
            val label = owner.name.takeUnless { unsafeNotice.containsMatchIn(it) || it.any(Char::isISOControl) }
                ?: owner.lookupId
            val notice = McpApproval(id, label, action, summary, expires)
            requests[id] = Request(notice, owner, status, businessReady, resume)
            notices.value = requests.values.map { it.notice }
            scope.launch {
                delay((expires - now()).coerceAtLeast(0L))
                if (remove(id) != null) store.get(owner, id)
            }
        }
        operation
    }

    private suspend fun remove(operationId: String, approving: Boolean = false): Request? = lock.withLock {
        if (approving && requests[operationId]?.businessReady?.invoke() == false) return@withLock null
        val request = requests.remove(operationId) ?: return@withLock null
        notices.value = requests.values.map { it.notice }
        request
    }

    suspend fun respond(operationId: String, approved: Boolean): Boolean {
        return withContext(NonCancellable) { resolve(operationId, approved) }
    }

    private suspend fun resolve(operationId: String, approved: Boolean): Boolean {
        val request = remove(operationId, approved) ?: return false
        val owner = request.owner
        val current = tokens.current(owner.lookupId, owner.generation)
        if (!approved || current == null || now() >= request.notice.expiresAt) {
            return store.transition(owner, operationId, request.status, if (approved) "expired" else "denied")
        }
        if (!store.transition(owner, operationId, request.status, "running")) return false
        return try {
            val details = request.resume(current)
            store.transition(owner, operationId, "running", details.resultStatus(), details)
        } catch (e: CancellationException) {
            store.transition(owner, operationId, "running", "uncertain", McpOperationDetails(code = "interrupted"))
            throw e
        } catch (e: McpAutomationException) {
            val status = if (e.code == "denied") "denied" else "failed"
            store.transition(owner, operationId, "running", status, McpOperationDetails(code = e.code))
        } catch (_: Exception) {
            store.transition(owner, operationId, "running", "uncertain", McpOperationDetails(code = "uncertain"))
        }
    }
}
