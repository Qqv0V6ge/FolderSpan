package com.folderspan.service.mcp.tools

import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.automation.McpFileFacade
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.service.mcp.operations.McpOperationItem
import korlibs.crypto.SecureRandom
import korlibs.crypto.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

internal expect fun McpToolRegistry.archiveTools(fileFacade: () -> McpFileFacade): List<McpRegisteredTool>

internal fun unsupportedZip(): Nothing = throw McpAutomationException("unsupported", "local ZIP is unavailable")
internal fun deniedZip(): Nothing = throw McpAutomationException("permission_denied", "archive access denied")
internal fun changedZip(): Nothing = throw McpAutomationException("conflict", "archive plan changed")

internal class McpArchivePlan(
    val owner: McpTokenPrincipal,
    val action: String,
    val grants: Set<Pair<String, FileLocator>>,
    val summary: String,
    val items: List<JsonObject>,
    val execute: suspend (McpTokenPrincipal, McpArchivePlan) -> Unit,
) {
    val id = ByteArray(24).also(SecureRandom::nextBytes).sha256().hexLower
    val expiresAt = Clock.System.now().toEpochMilliseconds() + 15 * 60_000
    val state = MutableStateFlow("ready")
    val completed = MutableStateFlow(0)

    suspend fun checkActive() {
        currentCoroutineContext().ensureActive()
        if (state.value != "running") throw McpAutomationException("cancelled", "archive canceled")
    }

    fun status(preview: Boolean = false): JsonObject = buildJsonObject {
        val status = state.value
        val progress = completed.value
        val published = if (action == "archives_create" && status != "succeeded") 0 else progress
        put("planId", id)
        put("status", status)
        put("progressCurrent", progress)
        put("progressTotal", items.size)
        if (preview) put("items", json(items))
        else put("items", json(items.indices.map { index ->
            McpOperationItem(index, if (index < published) "succeeded" else status)
        }))
    }
}

internal class McpArchivePlans {
    private val lock = Mutex()
    private val plans = mutableMapOf<String, McpArchivePlan>()

    suspend fun add(plan: McpArchivePlan) = lock.withLock {
        val now = Clock.System.now().toEpochMilliseconds()
        plans.entries.removeAll { it.value.expiresAt <= now && it.value.state.value != "running" }
        if (plans.size >= 64) throw McpAutomationException("conflict", "too many ZIP plans")
        plans[plan.id] = plan
    }

    suspend fun get(caller: McpTokenPrincipal, action: String, args: JsonObject): McpArchivePlan = lock.withLock {
        val plan = plans[args.requiredString("planId")] ?: changedZip()
        if (plan.owner.lookupId != caller.lookupId || plan.owner.generation != caller.generation || plan.action != action) deniedZip()
        if (plan.state.value != "running" && plan.expiresAt <= Clock.System.now().toEpochMilliseconds()) changedZip()
        plan
    }
}

internal suspend fun McpTokenPrincipal.authorizeArchive(action: String, args: JsonObject, plans: McpArchivePlans) {
    val mode = args.requiredString("action")
    if (mode == "preview") {
        val source = if (action == "archives_create") "sources" else "locator"
        if (args.keys != setOf("action", source, "target")) throw IllegalArgumentException("invalid ZIP preview")
        return
    }
    val keys = if (mode == "status") setOf("action", "planId") else setOf("action", "planId", "requestId")
    if (args.keys != keys) throw IllegalArgumentException("invalid ZIP request")
    val plan = plans.get(this, action, args)
    if (mode != "run") return
    var ask = false
    for ((permission, locator) in plan.grants) {
        when (access(permission, locator)) {
            McpAccessDecision.Deny -> deniedZip()
            McpAccessDecision.Ask -> if (permission == "files.list") deniedZip() else ask = true
            McpAccessDecision.Allow -> Unit
        }
    }
    if (ask) throw McpAutomationException("approval_required", "review ZIP operation")
}

internal suspend fun McpTokenPrincipal.archiveSummary(action: String, args: JsonObject, plans: McpArchivePlans): String =
    plans.get(this, action, args).summary

internal suspend fun McpTokenPrincipal.runArchive(action: String, args: JsonObject, plans: McpArchivePlans): JsonObject {
    val plan = plans.get(this, action, args)
    when (args.requiredString("action")) {
        "cancel" -> {
            if (!plan.state.compareAndSet("ready", "canceled") &&
                !plan.state.compareAndSet("running", "canceled")
            ) changedZip()
        }
        "run" -> {
            authorizeArchive(action, args, plans)
            if (!plan.state.compareAndSet("ready", "running")) changedZip()
            try {
                plan.execute(this, plan)
                plan.state.value = "succeeded"
            } catch (cancelled: CancellationException) {
                plan.state.value = "canceled"
                throw cancelled
            } catch (failure: Exception) {
                plan.state.compareAndSet("running", "failed")
                if (plan.action == "archives_create" || plan.completed.value == 0) throw failure
            }
        }
    }
    return plan.status()
}
