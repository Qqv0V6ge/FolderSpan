package com.folderspan.service.mcp.tools

import com.folderspan.PlatformType
import com.folderspan.data.StatusEnum
import com.folderspan.service.mcp.auth.McpAccessDecision
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.auth.McpTokenScope
import com.folderspan.service.mcp.auth.decide
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.service.mcp.operations.McpOperationDetails
import com.folderspan.service.mcp.operations.McpOperationItem
import com.folderspan.ui.state.main.TaskState
import com.folderspan.utils.currentAppVersion
import korlibs.crypto.SecureRandom
import korlibs.crypto.sha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock
import strings.AppStrings

fun interface McpUpdateCheck {
    suspend fun check(): String
}

internal data class IndexCacheEntry(val name: String, val identity: String, val size: Long)
internal interface IndexCache {
    suspend fun inspect(): List<IndexCacheEntry>
    suspend fun remove(entry: IndexCacheEntry): Boolean
}
internal expect fun indexCache(): IndexCache?

private const val INDEX = "editor_index"
private fun maintenanceError(code: String): Nothing = throw McpAutomationException(code, "maintenance request rejected")

internal class IndexPreview(
    val owner: String, val generation: Long, val entries: List<IndexCacheEntry>,
    val expiresAt: Long, val id: String = ByteArray(32).also(SecureRandom::nextBytes).sha256().hexLower,
) {
    val bytes = entries.sumOf { it.size }
    val summary get() = "${AppStrings.ui_mcp_cleanup_notice} · ${entries.size} · $bytes B"
}

class McpMaintenanceAccess internal constructor(
    private val updates: McpUpdateCheck?,
    private val cache: IndexCache?,
    private val failures: () -> Int,
) {
    constructor(tasks: TaskState, updates: McpUpdateCheck?) :
        this(updates, indexCache(), { tasks.snapshotTasks().count { it.status == StatusEnum.FAILURE } })

    private val lock = Mutex()
    private val previews = linkedMapOf<String, IndexPreview>()
    internal val categories = listOfNotNull("runtime", "failures", updates?.let { "updates" }, cache?.let { INDEX })

    internal suspend fun inspect(owner: McpTokenPrincipal, category: String): JsonObject {
        owner.requireAccess("maintenance.inspect", category)
        return buildJsonObject {
            put("category", category)
            when (category) {
                "runtime" -> {
                    put("version", currentAppVersion())
                    put("platform", PlatformType.name)
                }
                "failures" -> put("failedTasks", failures())
                "updates" -> put("status", updates?.check() ?: maintenanceError("unsupported"))
                INDEX -> {
                    val entries = cache?.inspect() ?: maintenanceError("unsupported")
                    val now = Clock.System.now().toEpochMilliseconds()
                    val preview = IndexPreview(owner.lookupId, owner.generation, entries, now + 15 * 60_000L)
                    lock.withLock {
                        previews.keys.removeAll(previews.filterValues { it.expiresAt <= now }.keys)
                        if (previews.size >= 64) maintenanceError("conflict")
                        previews[preview.id] = preview
                    }
                    put("previewId", preview.id)
                    put("files", entries.size)
                    put("bytes", preview.bytes)
                    put("expiresAt", preview.expiresAt)
                }
                else -> maintenanceError("unsupported")
            }
        }
    }

    internal suspend fun preview(owner: McpTokenPrincipal, args: JsonObject): IndexPreview {
        if (args.requiredString("category") != INDEX ||
            owner.decide("maintenance.inspect", INDEX) != McpAccessDecision.Allow ||
            owner.decide("maintenance.cleanup", INDEX) == McpAccessDecision.Deny) maintenanceError("permission_denied")
        return lock.withLock {
            previews[args.requiredString("previewId")]?.takeIf {
                it.owner == owner.lookupId && it.generation == owner.generation &&
                    it.expiresAt > Clock.System.now().toEpochMilliseconds()
            } ?: maintenanceError("conflict")
        }
    }

    internal suspend fun clean(owner: McpTokenPrincipal, args: JsonObject, plan: IndexPreview,
        current: suspend () -> McpTokenPrincipal?): McpOperationDetails {
        if (preview(owner, args) !== plan) maintenanceError("conflict")
        lock.withLock { if (previews.remove(plan.id) !== plan) maintenanceError("conflict") }
        val storage = cache ?: maintenanceError("unsupported")
        var bytes = 0L
        val items = plan.entries.mapIndexed { index, entry ->
            val active = current()
            if (active == null || active.lookupId != plan.owner || active.generation != plan.generation ||
                active.decide("maintenance.cleanup", INDEX) == McpAccessDecision.Deny ||
                active.decide("maintenance.inspect", INDEX) != McpAccessDecision.Allow) {
                McpOperationItem(index, "skipped", "permission_denied")
            } else try {
                if (storage.remove(entry)) {
                    bytes += entry.size
                    McpOperationItem(index, "succeeded")
                } else McpOperationItem(index, "skipped", "conflict")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                McpOperationItem(index, "failed", "io_error")
            }
        }
        return McpOperationDetails(items = items, releasedBytes = bytes)
    }
}

internal fun McpToolRegistry.maintenanceTools(service: McpMaintenanceAccess): List<McpRegisteredTool> = buildList {
    add(tool("folderspan_maintenance_inspect", "Read safe diagnostics, check for updates or preview editor index cache cleanup.",
        McpTokenScope.MaintenanceInspect, objectSchema(mapOf("category" to enumSchema(service.categories)), setOf("category")),
        readOnly = true) { args -> service.inspect(this, args.requiredString("category")) })
    if (INDEX in service.categories) {
        val fields = mapOf("category" to enumSchema(listOf(INDEX)), "previewId" to stringSchema(64, 64),
            "requestId" to stringSchema(1, 256))
        add(tool("folderspan_maintenance_cleanup", "Submit one reviewed cache preview for confirmation in FolderSpan.",
            McpTokenScope.MaintenanceCleanup, objectSchema(fields, fields.keys),
            extraScopes = setOf(McpTokenScope.MaintenanceInspect), destructive = true) {
            throw McpAutomationException("approval_required", "cache cleanup requires confirmation")
        })
    }
}
