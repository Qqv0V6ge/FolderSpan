package com.folderspan.service.mcp.file

import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.service.mcp.auth.McpTokenPrincipal
import com.folderspan.service.mcp.automation.McpAutomationException
import com.folderspan.ui.state.main.Task
import com.folderspan.ui.state.main.TaskState
import com.folderspan.ui.state.main.TaskType
import com.folderspan.ui.state.main.isPluginTransfer
import com.folderspan.utils.SensitiveFileAccessPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

@Serializable
enum class FileConflictPolicy {
    Error,
    Skip,
    Overwrite,
    Rename,
}

@Serializable
enum class FileTransferItemStatus {
    Copied,
    Skipped,
    Failed,
    SourceDeleteFailed,
}

@Serializable
data class FileTransferItemResult(
    val source: FileLocator,
    val target: FileLocator?,
    val status: FileTransferItemStatus,
    val errorCode: String? = null,
    val message: String? = null,
    val sourceSize: Long? = null,
    val sourceUpdatedAt: Long? = null,
)

@Serializable
data class FileTransferReport(
    val items: List<FileTransferItemResult>,
) {
    val copiedCount: Int get() = items.count { it.status == FileTransferItemStatus.Copied }
    val skippedCount: Int get() = items.count { it.status == FileTransferItemStatus.Skipped }
    val failedCount: Int get() = items.count { it.status == FileTransferItemStatus.Failed }
    val sourceDeleteFailedCount: Int get() = items.count { it.status == FileTransferItemStatus.SourceDeleteFailed }
    val succeeded: Boolean get() = failedCount == 0 && sourceDeleteFailedCount == 0
}

interface FileTransferControl {
    suspend fun ensureActive()
    suspend fun onProgress(completedItems: Int, totalItems: Int, path: String)

    companion object {
        val None = object : FileTransferControl {
            override suspend fun ensureActive() = Unit
            override suspend fun onProgress(completedItems: Int, totalItems: Int, path: String) = Unit
        }
    }
}

/** One durable checkpoint per top-level source, including all descendants of a directory. */
private class PluginTransferProgress(
    private val state: TaskState,
    private val task: Task,
    delegate: FileTransferControl,
) : FileTransferControl by delegate {
    private val retry = mutableListOf<Int>()
    private var touched = false
    private var uncertain = false

    suspend fun beforeMutation() {
        ensureActive()
        if (touched) return
        // Persist the write intent first. A crash before the next checkpoint requires review.
        if (!state.recordPluginTransfer(task.key, listOf("pluginUncertain" to "true"))) {
            throw CancellationException("plugin transfer no longer active")
        }
        touched = true
    }

    fun completed(
        index: Int,
        total: Int,
        path: String,
        items: List<FileTransferItemResult>,
        all: List<FileTransferItemResult>,
    ) {
        val failures = items.filter {
            it.status == FileTransferItemStatus.Failed || it.status == FileTransferItemStatus.SourceDeleteFailed
        }
        if (failures.isNotEmpty()) {
            if (touched || failures.any { it.status == FileTransferItemStatus.SourceDeleteFailed }) {
                uncertain = true
            } else {
                retry += index
            }
            failures.forEach { state.putResult(task, it.source.path, it.message.orEmpty()) }
        }
        val report = FileTransferReport(all)
        val encoded = Json.encodeToString(report)
        val last = index + 1 == total
        val entries = buildList {
            add("path" to path)
            add("progressCur" to (index + 1).toString())
            add("progressMax" to total.toString())
            add("pluginCompleted" to (index + 1).toString())
            add("pluginUncertain" to uncertain.toString())
            add("pluginRetry" to retry.joinToString(","))
            add("pluginReport" to encoded)
            if (last) add("mcpTransferReport" to encoded)
        }
        val terminal = when {
            !last -> null
            report.succeeded -> StatusEnum.SUCCESS
            else -> StatusEnum.FAILURE
        }
        if (!state.recordPluginTransfer(task.key, entries, terminal)) {
            throw CancellationException("plugin transfer no longer active")
        }
        touched = false
    }
}

private suspend fun FileTransferControl.beforePluginMutation() {
    if (this is PluginTransferProgress) beforeMutation()
}

class FileGatewayTransferCoordinator(
    private val resolver: FileEndpointResolver,
    private val chunkBytes: Int = DEFAULT_FILE_RANGE_BYTES,
    private val delegation: McpTransferGrant? = null,
) {
    init {
        require(chunkBytes in 1..MAX_FILE_RANGE_BYTES)
    }

    internal fun delegated(grant: McpTransferGrant) = FileGatewayTransferCoordinator(resolver, chunkBytes, grant)

    internal suspend fun freeze(
        principal: McpTokenPrincipal, sources: List<FileLocator>, target: FileLocator?, move: Boolean, policy: FileConflictPolicy,
    ) = resolver.freezeTransfer(principal, sources, target, move, policy)

    internal suspend fun prepare(
        grant: McpTransferGrant,
        sources: List<FileLocator>,
        target: FileLocator?,
        delete: Boolean,
        policy: FileConflictPolicy = FileConflictPolicy.Error,
    ) {
        grant.preflight(sources, target, delete)
        val destination = target?.let { resolver.resolve(it) }
        if (destination != null && !destination.first.permissions.write) {
            throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "target endpoint does not allow writing")
        }
        for (source in sources) {
            val (gateway, path) = resolver.resolve(source)
            if (target != null && !gateway.permissions.read || delete && !gateway.permissions.delete) {
                throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "source does not allow this operation")
            }
            val entry = gateway.info(path).getOrThrow()
            grant.verify(source.copy(path = path), entry)
            if (destination != null) {
                val (out, parent) = destination
                validateEndpointLeafName(entry.name)
                val child = FileLocator(out.endpoint, joinEndpointPath(parent, entry.name, out.pathSeparator))
                grant.check("files.create", child)
                if (policy == FileConflictPolicy.Overwrite) {
                    val prior = out.info(child.path).getOrElse { error ->
                        if ((error as? FileEndpointException)?.code != FileEndpointErrorCode.NotFound) throw error
                        null
                    }
                    if (prior != null) {
                        grant.verify(child, prior)
                        grant.check("files.overwrite", child)
                    }
                }
            }
        }
    }

    suspend fun copy(
        sources: List<FileLocator>,
        targetDirectory: FileLocator,
        conflictPolicy: FileConflictPolicy = FileConflictPolicy.Error,
        control: FileTransferControl = FileTransferControl.None,
    ): FileTransferReport = transfer(sources, targetDirectory, conflictPolicy, move = false, control)

    suspend fun move(
        sources: List<FileLocator>,
        targetDirectory: FileLocator,
        conflictPolicy: FileConflictPolicy = FileConflictPolicy.Error,
        control: FileTransferControl = FileTransferControl.None,
    ): FileTransferReport = transfer(sources, targetDirectory, conflictPolicy, move = true, control)

    suspend fun delete(
        sources: List<FileLocator>,
        control: FileTransferControl = FileTransferControl.None,
    ): FileTransferReport {
        val results = mutableListOf<FileTransferItemResult>()
        sources.forEachIndexed { index, source ->
            control.ensureActive()
            var prior: FileEndpointEntry? = null
            val item = runCatching {
                val (gateway, normalizedPath) = resolver.resolve(source)
                if (!gateway.permissions.delete) {
                    throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "endpoint does not allow deletion")
                }
                if (delegation != null) {
                    delegation.check("files.delete", source)
                    prior = gateway.info(normalizedPath).getOrThrow().takeUnless { it.isDirectory }
                }
                deleteChecked(gateway, normalizedPath, recursive = true, control = control)
                FileTransferItemResult(source.copy(path = normalizedPath), null, FileTransferItemStatus.Copied)
            }.getOrElse { error ->
                source.failure(null, error).copy(sourceSize = prior?.size, sourceUpdatedAt = prior?.updatedAt)
            }
            results += item
            control.onProgress(index + 1, sources.size, source.path)
        }
        return FileTransferReport(results)
    }

    suspend fun retryDeleteSources(
        priorReport: FileTransferReport,
        control: FileTransferControl = FileTransferControl.None,
    ): FileTransferReport {
        val retryItems = priorReport.items.filter { it.status == FileTransferItemStatus.SourceDeleteFailed }
        val retained = priorReport.items.filterNot { it.status == FileTransferItemStatus.SourceDeleteFailed }.toMutableList()
        retryItems.forEachIndexed { index, item ->
            control.ensureActive()
            val retryResult = runCatching {
                val (gateway, path) = resolver.resolve(item.source)
                deleteChecked(gateway, path, expected = item)
                item.copy(status = FileTransferItemStatus.Copied, errorCode = null, message = null)
            }.getOrElse { error ->
                item.copy(errorCode = error.endpointCode(), message = error.safeTransferMessage())
            }
            retained += retryResult
            control.onProgress(index + 1, retryItems.size, item.source.path)
        }
        return FileTransferReport(retained)
    }

    internal suspend fun retrySelected(
        prior: FileTransferReport,
        indexes: Set<Int>,
        type: TaskType,
        control: FileTransferControl,
    ): FileTransferReport {
        val results = prior.items.toMutableList()
        for (index in indexes) {
            control.ensureActive()
            val item = prior.items[index]
            results[index] = try {
                if (item.status == FileTransferItemStatus.SourceDeleteFailed || type == TaskType.Delete) {
                    val (gateway, path) = resolver.resolve(item.source)
                    deleteChecked(gateway, path, expected = item)
                    item.copy(status = FileTransferItemStatus.Copied, errorCode = null, message = null)
                } else {
                    val target = requireNotNull(item.target)
                    val (out, path) = resolver.resolve(target)
                    val (parent, name) = parentAndName(path, out.pathSeparator)
                    val (source, sourcePath) = resolver.resolve(item.source)
                    val grant = requireNotNull(delegation)
                    grant.check("files.read", item.source)
                    val entry = source.info(sourcePath).getOrThrow()
                    grant.verify(item.source, entry)
                    if (entry.isDirectory || entry.name != name || entry.size != item.sourceSize ||
                        entry.updatedAt != item.sourceUpdatedAt
                    ) throw FileEndpointException(FileEndpointErrorCode.Conflict, "retry source changed")
                    transfer(listOf(item.source), target.copy(path = parent), FileConflictPolicy.Error, type == TaskType.Move, control)
                        .items.single()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                item.copy(errorCode = error.endpointCode(), message = error.safeTransferMessage())
            }
        }
        return FileTransferReport(results)
    }

    private suspend fun deleteChecked(
        gateway: FileEndpointGateway,
        path: String,
        recursive: Boolean = false,
        expected: FileTransferItemResult? = null,
        control: FileTransferControl = FileTransferControl.None,
    ) {
        if (!gateway.permissions.delete) {
            throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "endpoint does not allow deletion")
        }
        if (delegation != null) {
            val locator = FileLocator(gateway.endpoint, path)
            delegation.check("files.delete", locator)
            val entry = gateway.info(path).getOrThrow()
            delegation.verify(locator, entry, deleting = true)
            if (expected != null && (entry.isDirectory != (expected.sourceSize == null) ||
                    !entry.isDirectory && (entry.size != expected.sourceSize || entry.updatedAt != expected.sourceUpdatedAt))
            ) throw FileEndpointException(FileEndpointErrorCode.Conflict, "source changed after copying")
            if (entry.isDirectory) {
                delegation.check("files.delete", locator)
                val children = gateway.list(path).getOrThrow()
                if (recursive) {
                    for (child in children) {
                        control.ensureActive()
                        validateChild(gateway, path, child)
                        deleteChecked(gateway, child.path, recursive = true, control = control)
                    }
                }
                delegation.check("files.delete", locator)
                if (gateway.list(path).getOrThrow().isNotEmpty()) {
                    throw FileEndpointException(FileEndpointErrorCode.Conflict, "directory changed")
                }
            }
            delegation.check("files.delete", locator)
        }
        if (!gateway.delete(path).getOrThrow()) {
            throw FileEndpointException(FileEndpointErrorCode.IoError, "deletion failed")
        }
    }

    private fun validateChild(gateway: FileEndpointGateway, parent: String, child: FileEndpointEntry) {
        if (delegation == null) return
        validateEndpointLeafName(child.name)
        delegation.verify(FileLocator(gateway.endpoint, joinEndpointPath(parent, child.name, gateway.pathSeparator)), child)
    }

    private suspend fun transfer(
        sources: List<FileLocator>,
        targetDirectory: FileLocator,
        conflictPolicy: FileConflictPolicy,
        move: Boolean,
        control: FileTransferControl,
    ): FileTransferReport {
        require(sources.isNotEmpty()) { "sources must not be empty" }
        val (targetGateway, targetDirectoryPath) = resolver.resolve(targetDirectory)
        if (!targetGateway.permissions.write) {
            throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "target endpoint does not allow writing")
        }
        delegation?.check("files.create", targetDirectory)
        val targetInfo = targetGateway.info(targetDirectoryPath).getOrThrow()
        delegation?.verify(targetDirectory.copy(path = targetDirectoryPath), targetInfo)
        if (!targetInfo.isDirectory) throw FileEndpointException(FileEndpointErrorCode.InvalidArgument, "target is not a directory")

        val results = mutableListOf<FileTransferItemResult>()
        sources.forEachIndexed { index, source ->
            control.ensureActive()
            val itemResults = runCatching {
                copyTree(source, targetGateway, targetDirectoryPath, conflictPolicy, move, control)
            }.getOrElse { error ->
                if (control is PluginTransferProgress && error is CancellationException) throw error
                listOf(source.failure(null, error))
            }
            results += itemResults
            if (control is PluginTransferProgress) {
                control.completed(index, sources.size, source.path, itemResults, results)
            } else {
                control.onProgress(index + 1, sources.size, source.path)
            }
        }
        return FileTransferReport(results)
    }

    private suspend fun copyTree(
        source: FileLocator,
        targetGateway: FileEndpointGateway,
        targetDirectoryPath: String,
        conflictPolicy: FileConflictPolicy,
        move: Boolean,
        control: FileTransferControl,
    ): List<FileTransferItemResult> {
        val (sourceGateway, sourcePath) = resolver.resolve(source)
        if (!sourceGateway.permissions.read) {
            throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "source endpoint does not allow reading")
        }
        if (move && !sourceGateway.permissions.delete) {
            throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "source endpoint does not allow deletion")
        }
        delegation?.check("files.read", source)
        if (move) delegation?.check("files.delete", source)
        val sourceInfo = sourceGateway.info(sourcePath).getOrThrow()
        if (delegation != null) {
            delegation.verify(source.copy(path = sourcePath), sourceInfo)
            validateEndpointLeafName(sourceInfo.name)
        }
        val initialTarget = joinEndpointPath(targetDirectoryPath, sourceInfo.name, targetGateway.pathSeparator)
        if (source.endpoint == targetGateway.endpoint && sourcePath == initialTarget && conflictPolicy == FileConflictPolicy.Overwrite) {
            throw FileEndpointException(FileEndpointErrorCode.Conflict, "source and target paths are identical")
        }
        val targetPath = resolveConflictTarget(targetGateway, initialTarget, sourceInfo.isDirectory, conflictPolicy)
            ?: return listOf(
                FileTransferItemResult(
                    source = source.copy(path = sourcePath),
                    target = FileLocator(targetGateway.endpoint, initialTarget),
                    status = FileTransferItemStatus.Skipped,
                )
            )
        val targetLocator = FileLocator(targetGateway.endpoint, targetPath)
        if (source.endpoint == targetGateway.endpoint && sourcePath == targetPath) {
            throw FileEndpointException(FileEndpointErrorCode.Conflict, "source and target paths are identical")
        }

        if (!sourceInfo.isDirectory) {
            try {
                copyFile(sourceGateway, sourceInfo, targetGateway, targetPath, control)
            } catch (error: Exception) {
                if (delegation == null || error is CancellationException) throw error
                return listOf(source.failure(targetLocator, error).copy(
                    sourceSize = sourceInfo.size, sourceUpdatedAt = sourceInfo.updatedAt,
                ))
            }
            val copied = FileTransferItemResult(
                source.copy(path = sourcePath), targetLocator, FileTransferItemStatus.Copied,
                sourceSize = sourceInfo.size.takeIf { delegation != null && move },
                sourceUpdatedAt = sourceInfo.updatedAt.takeIf { delegation != null && move },
            )
            if (!move) return listOf(copied)
            return listOf(deleteMovedSource(sourceGateway, copied, control))
        }

        delegation?.check("files.create", targetLocator)
        targetGateway.createDirectory(targetPath).getOrThrow()
        val childResults = mutableListOf<FileTransferItemResult>()
        delegation?.check("files.read", source)
        val children = sourceGateway.list(sourcePath).getOrThrow()
        children.forEach { child ->
            control.ensureActive()
            validateChild(sourceGateway, sourcePath, child)
            if (!child.isSymbolicLinkKnown || child.isSymbolicLink) {
                throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "symbolic links cannot be traversed")
            }
            childResults += copyTree(
                source = FileLocator(source.endpoint, child.path),
                targetGateway = targetGateway,
                targetDirectoryPath = targetPath,
                conflictPolicy = conflictPolicy,
                move = move,
                control = control,
            )
        }
        val directoryCopied = FileTransferItemResult(source.copy(path = sourcePath), targetLocator, FileTransferItemStatus.Copied)
        if (!move) return listOf(directoryCopied) + childResults
        val hasChildFailure = childResults.any {
            it.status != FileTransferItemStatus.Copied
        }
        return if (hasChildFailure) {
            listOf(directoryCopied.copy(status = FileTransferItemStatus.SourceDeleteFailed, message = "child move is incomplete")) + childResults
        } else {
            listOf(deleteMovedSource(sourceGateway, directoryCopied, control)) + childResults
        }
    }

    private suspend fun copyFile(
        sourceGateway: FileEndpointGateway,
        source: FileEndpointEntry,
        targetGateway: FileEndpointGateway,
        targetPath: String,
        control: FileTransferControl,
    ) {
        val (targetParent) = parentAndName(targetPath, targetGateway.pathSeparator)
        val target = FileLocator(targetGateway.endpoint, targetPath)
        delegation?.check("files.create", target)
        val freeBytes = targetGateway.availableBytes(targetParent)
        if (freeBytes != null && freeBytes < source.size) {
            throw FileEndpointException(FileEndpointErrorCode.IoError, "insufficient staging disk space")
        }
        if (source.size == 0L) {
            delegation?.check("files.create", target)
            targetGateway.createFile(targetPath).getOrThrow()
            return
        }
        var offset = 0L
        var completed = false
        try {
            while (offset < source.size) {
                control.ensureActive()
                val length = minOf(chunkBytes.toLong(), source.size - offset).toInt()
                delegation?.check("files.read", FileLocator(sourceGateway.endpoint, source.path))
                val range = sourceGateway.readRange(source.path, offset, length).getOrThrow()
                if (range.bytes.isEmpty()) throw FileEndpointException(FileEndpointErrorCode.IoError, "source stream ended early")
                delegation?.check("files.create", target)
                if (!targetGateway.writeRange(targetPath, source.size, offset, range.bytes).getOrThrow()) {
                    throw FileEndpointException(FileEndpointErrorCode.IoError, "target write failed")
                }
                offset += range.bytes.size
            }
            completed = true
        } finally {
            if (!completed && (delegation == null || offset > 0L)) {
                delegation?.check("files.create", target)
                targetGateway.abortWrite(targetPath).getOrThrow()
            }
        }
    }

    private suspend fun deleteMovedSource(
        sourceGateway: FileEndpointGateway,
        copied: FileTransferItemResult,
        control: FileTransferControl,
    ): FileTransferItemResult = runCatching {
        deleteChecked(sourceGateway, copied.source.path, expected = copied)
        copied
    }.getOrElse { error ->
        copied.copy(
            status = FileTransferItemStatus.SourceDeleteFailed,
            errorCode = error.endpointCode(),
            message = error.safeTransferMessage(),
        )
    }

    private suspend fun resolveConflictTarget(
        gateway: FileEndpointGateway,
        initialPath: String,
        isDirectory: Boolean,
        policy: FileConflictPolicy,
        control: FileTransferControl,
    ): String? {
        val destination = FileLocator(gateway.endpoint, initialPath)
        delegation?.check("files.create", destination)
        val existing = gateway.info(initialPath).getOrElse { error ->
            if (delegation != null && (error as? FileEndpointException)?.code != FileEndpointErrorCode.NotFound) throw error
            delegation?.approval?.verify(destination, null)
            return initialPath
        }
        delegation?.verify(destination, existing)
        return when (policy) {
            FileConflictPolicy.Error -> throw FileEndpointException(FileEndpointErrorCode.Conflict, "target already exists")
            FileConflictPolicy.Skip -> null
            FileConflictPolicy.Overwrite -> {
                if (delegation != null) {
                    delegation.check("files.overwrite", destination)
                    if (existing.isDirectory) {
                        throw FileEndpointException(FileEndpointErrorCode.Conflict, "cannot replace a directory implicitly")
                    }
                }
                if (!gateway.delete(initialPath).getOrThrow()) {
                    throw FileEndpointException(FileEndpointErrorCode.IoError, "target replacement failed")
                }
                initialPath
            }
            FileConflictPolicy.Rename -> deterministicAvailablePath(gateway, initialPath, isDirectory)
        }
    }

    private suspend fun deterministicAvailablePath(
        gateway: FileEndpointGateway,
        initialPath: String,
        isDirectory: Boolean,
    ): String {
        val (parent, name) = parentAndName(initialPath, gateway.pathSeparator)
        val dot = if (isDirectory) -1 else name.lastIndexOf('.').takeIf { it > 0 } ?: -1
        val stem = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        for (index in 1..10_000) {
            val candidate = joinEndpointPath(parent, "$stem ($index)$extension", gateway.pathSeparator)
            delegation?.check("files.create", FileLocator(gateway.endpoint, candidate))
            gateway.info(candidate).exceptionOrNull()?.let { error ->
                if (delegation != null && (error as? FileEndpointException)?.code != FileEndpointErrorCode.NotFound) throw error
                return candidate
            }
        }
        throw FileEndpointException(FileEndpointErrorCode.Conflict, "no deterministic target name is available")
    }
}

class FileGatewayTaskSubmitter(
    private val taskState: TaskState,
    private val coordinator: FileGatewayTransferCoordinator,
    @Suppress("unused") private val scope: CoroutineScope,
) {
    fun submitCopy(
        sources: List<FileLocator>,
        target: FileLocator,
        policy: FileConflictPolicy = FileConflictPolicy.Error,
        restrictedCoordinator: FileGatewayTransferCoordinator? = null,
    ): Long = submit(TaskType.Copy, sources, target, policy, restrictedCoordinator)

    fun submitMove(
        sources: List<FileLocator>,
        target: FileLocator,
        policy: FileConflictPolicy = FileConflictPolicy.Error,
        restrictedCoordinator: FileGatewayTransferCoordinator? = null,
    ): Long = submit(TaskType.Move, sources, target, policy, restrictedCoordinator)

    suspend fun prepareTransferApproval(
        principal: McpTokenPrincipal,
        sources: List<FileLocator>,
        target: FileLocator?,
        move: Boolean,
        policy: FileConflictPolicy,
    ): McpTransferApproval = coordinator.freeze(principal, sources, target, move, policy)

    suspend fun submitApproved(approval: McpTransferApproval, delegation: McpTransferGrant): Long {
        val (sources, target) = approval.sources to approval.target
        if (approval.caller != delegation.principal) {
            throw McpAutomationException("permission_denied", "transfer owner changed")
        }
        val grant = delegation.approved(approval)
        grant.preflight(sources, target, approval.move || target == null)
        approval.consume(coordinator.freeze(delegation.principal, sources, target, approval.move, approval.policy))
        return when {
            target == null -> submitAuthorizedDelete(sources, grant)
            approval.move -> submitAuthorizedMove(sources, target, approval.policy, grant)
            else -> submitAuthorizedCopy(sources, target, approval.policy, grant)
        }
    }

    suspend fun submitAuthorizedCopy(
        sources: List<FileLocator>, target: FileLocator, policy: FileConflictPolicy, delegation: McpTransferGrant,
    ): Long {
        coordinator.prepare(delegation, sources, target, delete = false, policy = policy)
        return submit(TaskType.Copy, sources.toList(), target, policy, delegation = delegation)
    }

    suspend fun submitAuthorizedMove(
        sources: List<FileLocator>, target: FileLocator, policy: FileConflictPolicy, delegation: McpTransferGrant,
    ): Long {
        coordinator.prepare(delegation, sources, target, delete = true, policy = policy)
        return submit(TaskType.Move, sources.toList(), target, policy, delegation = delegation)
    }

    suspend fun submitAuthorizedDelete(sources: List<FileLocator>, delegation: McpTransferGrant): Long {
        coordinator.prepare(delegation, sources, target = null, delete = true)
        return submitDelete(sources.toList(), delegation)
    }

    fun submitDelete(sources: List<FileLocator>): Long = submitDelete(sources, null)

    private fun submitDelete(sources: List<FileLocator>, delegation: McpTransferGrant?): Long {
        rejectProtectedLocalPaths(sources)
        val task = createTask(TaskType.Delete, sources, null, null, delegation)
        taskState.addOrUpdate(task)
        taskState.registerTaskHandler(task) {
            val execution = delegation?.let(coordinator::delegated) ?: coordinator
            executeTask(task) { control -> execution.delete(sources, control) }
        }
        return task.key
    }

    private val retryMutex = Mutex()

    internal suspend fun retryAuthorizedItems(
        taskKey: Long,
        prior: FileTransferReport,
        indexes: Set<Int>,
        delegation: McpTransferGrant,
    ): Boolean = retryMutex.withLock {
        val task = taskState.getTask(taskKey) ?: return@withLock false
        if (indexes.isEmpty() || task.status != StatusEnum.FAILURE ||
            task.values["mcpCaller"] != delegation.principal.lookupId ||
            task.values["mcpGeneration"] != delegation.principal.generation.toString() ||
            task.values[REPORT_VALUE_KEY] != JSON.encodeToString(prior)
        ) return@withLock false
        for (index in indexes) {
            val item = prior.items.getOrNull(index) ?: return@withLock false
            if (item.sourceSize == null || (item.sourceUpdatedAt ?: 0L) <= 0L) return@withLock false
            when (item.status) {
                FileTransferItemStatus.SourceDeleteFailed -> delegation.check("files.delete", item.source)
                FileTransferItemStatus.Failed -> {
                    if (task.taskType == TaskType.Delete) delegation.check("files.delete", item.source)
                    else {
                        delegation.check("files.read", item.source)
                        delegation.check("files.create", item.target ?: return@withLock false)
                        if (task.taskType == TaskType.Move) delegation.check("files.delete", item.source)
                    }
                }
                else -> return@withLock false
            }
        }
        if (!taskState.updateStatus(task, StatusEnum.LOADING)) return@withLock false
        taskState.registerTaskHandler(task) {
            executeTask(task) { control ->
                coordinator.delegated(delegation).retrySelected(prior, indexes, task.taskType, control)
            }
        }
        true
    }

    suspend fun retryAuthorizedDeleteSources(taskKey: Long, delegation: McpTransferGrant): Boolean {
        val task = taskState.getTask(taskKey) ?: return false
        if (task.values["mcpCaller"] != delegation.principal.lookupId ||
            task.values["mcpGeneration"] != delegation.principal.generation.toString()
        ) return false
        val failed = task.values[REPORT_VALUE_KEY]?.let { JSON.decodeFromString<FileTransferReport>(it) }
            ?.items?.filter { it.status == FileTransferItemStatus.SourceDeleteFailed } ?: return false
        if (failed.isEmpty()) return false
        delegation.preflight(failed.map { it.source }, target = null, delete = true)
        return retryDeleteSources(taskKey, delegation)
    }

    fun retryDeleteSources(taskKey: Long): Boolean = retryDeleteSources(taskKey, null)

    private fun retryDeleteSources(taskKey: Long, delegation: McpTransferGrant?): Boolean {
        val task = taskState.getTask(taskKey) ?: return false
        // Scoped plugin work cannot regain the application's ordinary filesystem authority.
        if (task.values["pluginDirectoryScoped"] == "true") return false
        if (task.values["mcpCaller"] != delegation?.principal?.lookupId ||
            task.values["mcpGeneration"] != delegation?.principal?.generation?.toString()
        ) return false
        val report = task.values[REPORT_VALUE_KEY]?.let { runCatching { JSON.decodeFromString<FileTransferReport>(it) }.getOrNull() }
            ?: return false
        if (report.sourceDeleteFailedCount == 0) return false
        rejectProtectedLocalPaths(
            report.items
                .filter { item -> item.status == FileTransferItemStatus.SourceDeleteFailed }
                .map { item -> item.source },
        )
        taskState.updateStatus(task, StatusEnum.LOADING)
        taskState.registerTaskHandler(task) {
            val execution = delegation?.let(coordinator::delegated) ?: coordinator
            executeTask(task) { control -> execution.retryDeleteSources(report, control) }
        }
        return true
    }

    private fun submit(
        type: TaskType,
        sources: List<FileLocator>,
        target: FileLocator,
        policy: FileConflictPolicy,
        restrictedCoordinator: FileGatewayTransferCoordinator? = null,
        delegation: McpTransferGrant? = null,
    ): Long {
        rejectProtectedLocalPaths(sources + target)
        val created = createTask(type, sources, target, policy, delegation)
        val task = if (restrictedCoordinator == null) created else created.copy(values = created.values + ("pluginDirectoryScoped" to "true"))
        taskState.addOrUpdate(task)
        taskState.registerTaskHandler(task) {
            if (pluginId != null && !taskState.recordPluginTransfer(task.key, listOf("pluginStarted" to "true"))) {
                throw CancellationException("plugin transfer no longer active")
            }
            executeTask(task) { control ->
                val execution = restrictedCoordinator ?: delegation?.let(coordinator::delegated) ?: coordinator
                if (type == TaskType.Move) execution.move(sources, target, policy, control)
                else execution.copy(sources, target, policy, control)
            }
        }
        return task.key
    }

    private fun rejectProtectedLocalPaths(locators: List<FileLocator>) {
        val protected = locators.asSequence()
            .filter { locator -> locator.endpoint.protocol == FileProtocol.Local }
            .map { locator -> SensitiveFileAccessPolicy.classify(locator.path) }
            .firstOrNull { classification -> classification.isProtected }
        if (protected != null) {
            throw FileEndpointException(
                FileEndpointErrorCode.PermissionDenied,
                SensitiveFileAccessPolicy.protectedPathMessage(protected),
            )
        }
    }

    private suspend fun executeTask(
        task: Task,
        operation: suspend (FileTransferControl) -> FileTransferReport,
    ) {
        val control = object : FileTransferControl {
            override suspend fun ensureActive() {
                if (!taskState.awaitIfPaused(task.key) || taskState.isTaskCancelled(task.key)) {
                    throw CancellationException("task was cancelled")
                }
            }

            override suspend fun onProgress(completedItems: Int, totalItems: Int, path: String) {
                taskState.putValues(
                    task,
                    listOf(
                        "progressCur" to completedItems.toString(),
                        "progressMax" to totalItems.toString(),
                        "path" to path,
                    ),
                )
            }
        }
        if (task.isPluginTransfer) {
            operation(PluginTransferProgress(taskState, task, control))
            return
        }
        val report = operation(control)
        taskState.putValue(task, REPORT_VALUE_KEY, JSON.encodeToString(report))
        if (!report.succeeded) {
            taskState.putValue(task, "mcpFailedAt", Clock.System.now().toEpochMilliseconds().toString())
            val previous = task.values["mcpFailureRevision"]?.toLongOrNull() ?: 0L
            taskState.putValue(task, "mcpFailureRevision", (previous + 1L).toString())
        }
        if (task.values.containsKey(REPORT_VALUE_KEY)) {
            report.items.filter { it.status == FileTransferItemStatus.Copied }
                .forEach { taskState.removeResult(task, it.source.path) }
        }
        report.items.filter { it.status == FileTransferItemStatus.Failed || it.status == FileTransferItemStatus.SourceDeleteFailed }
            .forEach { item -> taskState.putResult(task, item.source.path, item.message.orEmpty()) }
        taskState.updateStatus(task, if (report.succeeded) StatusEnum.SUCCESS else StatusEnum.FAILURE)
    }

    private fun createTask(
        type: TaskType,
        sources: List<FileLocator>,
        target: FileLocator?,
        policy: FileConflictPolicy?,
        delegation: McpTransferGrant?,
    ): Task = Task(
        taskType = type,
        status = StatusEnum.LOADING,
        protocol = target?.endpoint?.protocol ?: sources.firstOrNull()?.endpoint?.protocol ?: FileProtocol.Local,
        protocolId = target?.endpoint?.sourceId ?: sources.firstOrNull()?.endpoint?.sourceId.orEmpty(),
        values = buildMap {
            delegation?.let {
                put("mcpCaller", it.principal.lookupId)
                put("mcpGeneration", it.principal.generation.toString())
            }
            put("mcpSources", JSON.encodeToString(sources))
            target?.let { put("mcpTarget", JSON.encodeToString(it)) }
            policy?.let { put("mcpConflictPolicy", it.name.lowercase()) }
        },
    )

    private companion object {
        val JSON = Json { ignoreUnknownKeys = true }
        val PLUGIN_METADATA_KEYS = setOf("pluginRef", "pluginOwner", "pluginSelection", "pluginCreated")
        const val REPORT_VALUE_KEY = "mcpTransferReport"
    }
}

private fun FileLocator.failure(target: FileLocator?, error: Throwable): FileTransferItemResult =
    FileTransferItemResult(
        source = this,
        target = target,
        status = FileTransferItemStatus.Failed,
        errorCode = error.endpointCode(),
        message = error.safeTransferMessage(),
    )

private fun Throwable.endpointCode(): String =
    (this as? FileEndpointException)?.code?.wireValue ?: (this as? McpAutomationException)?.code ?: FileEndpointErrorCode.IoError.wireValue

private fun Throwable.safeTransferMessage(): String = when (this) {
    is FileEndpointException -> message.orEmpty()
    is CancellationException -> "operation cancelled"
    else -> "file operation failed"
}
