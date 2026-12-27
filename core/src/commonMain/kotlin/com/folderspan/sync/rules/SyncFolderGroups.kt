package com.folderspan.sync.rules

import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.SyncFolderLink
import com.folderspan.ui.state.main.SyncMode
import com.folderspan.ui.state.main.SyncRunStatus
import com.folderspan.ui.state.main.SyncState
import com.folderspan.ui.state.main.SyncTask
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid
import strings.AppStrings

const val SOURCE_FOLDER_NAME = "\$sourceName"
const val MAX_SYNC_PAIRS = 64

@Serializable
data class SyncFolderSource<T>(val location: T, val subdirectory: String)

@Serializable
data class SyncFolderGroup<T>(val sources: List<SyncFolderSource<T>>, val targets: List<T>) {
    fun addSource(location: T) = copy(
        sources = sources.map { if (it.subdirectory.isEmpty()) it.copy(subdirectory = SOURCE_FOLDER_NAME) else it } +
            SyncFolderSource(location, if (sources.isEmpty()) "" else SOURCE_FOLDER_NAME),
    )
}

fun <T> List<SyncFolderGroup<T>>.validFolderCounts(): Boolean =
    size in 1..MAX_SYNC_PAIRS && all { it.sources.size in 1..MAX_SYNC_PAIRS && it.targets.size in 1..MAX_SYNC_PAIRS } &&
        sumOf { it.sources.size * it.targets.size } <= MAX_SYNC_PAIRS

fun validSyncSubdirectory(value: String, required: Boolean): Boolean {
    if (value.isEmpty()) return !required
    return try {
        SyncRuleVariables.validate(emptyList(), listOf("\$backup/$value"))
        SyncRulePackage.checkPath(value)
        value.split('/').none { it.startsWith('$') && it != SOURCE_FOLDER_NAME }
    } catch (_: IllegalArgumentException) {
        false
    }
}

fun RuleLocation.folderName() = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')

fun SyncFolderSource<RuleLocation>.outputFolder(): String = subdirectory.split('/').joinToString("/") {
    if (it == SOURCE_FOLDER_NAME) SyncRuleVariables.fragment(location.folderName()) else it
}

fun SyncState.folderTasks(task: SyncTask): List<SyncTask> {
    val link = task.folderLink ?: return listOf(task)
    return snapshotTasks().filter { it.folderLink?.batch == link.batch && it.ownerDeviceId == task.ownerDeviceId }
        .sortedWith(compareBy({ it.folderLink!!.group }, { it.folderLink!!.source }, { it.folderLink!!.target }))
}

fun SyncTask.folderSource() = RuleLocation(sourceType, sourceRef, sourcePath, sourceStorageReference,
    folderLink?.sourceEntryId, folderLink?.sourceBinding.orEmpty())

/** Deleting one member must never recreate its missing pair on edit or export. */
fun restoreFolderGroups(tasks: List<SyncTask>): List<SyncFolderGroup<RuleLocation>> =
    tasks.groupBy { it.folderLink?.group }.values.flatMap { members ->
        val rows = members.groupBy { it.folderLink?.source }.values.map { row ->
            val first = row.first()
            val source = SyncFolderSource(first.folderSource(), first.folderLink?.subdirectory.orEmpty())
            SyncFolderGroup(listOf(source), row.flatMap { it.folderLink?.bases ?: it.configuredTargets() })
        }
        rows.groupBy { it.targets }.map { (targets, shared) -> SyncFolderGroup(shared.flatMap { it.sources }, targets) }
    }

internal data class SyncFolderRow(
    val group: Int,
    val index: Int,
    val source: SyncFolderSource<RuleLocation>,
    val bases: List<RuleLocation>,
    val targets: List<RuleLocation>,
    val selectedTargets: List<RuleLocation> = emptyList(),
)

private fun RuleLocation.intersects(other: RuleLocation): Boolean {
    if (type != other.type || ref != other.ref) return false
    if (storageReference?.id?.takeIf { it.isNotBlank() }?.let { it == other.storageReference?.id } == true) return true
    fun normalized(value: String) = value.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        .joinToString("/", prefix = "/").trimEnd('/').lowercase() + "/"
    val a = normalized(path)
    val b = normalized(other.path)
    return a.startsWith(b) || b.startsWith(a)
}

internal fun List<SyncFolderRow>.folderError(mode: SyncMode): String? {
    val outputs = flatMap { it.targets }
    for ((i, target) in outputs.withIndex()) {
        if (outputs.take(i).any(target::intersects)) return AppStrings.sync_groups_overlap
        if (any { target.intersects(it.source.location) }) return AppStrings.ui_target_path_cannot_within_source_directory
    }
    // Mutating a shared source in two runs could remove data before the other run reads it.
    for ((i, row) in withIndex()) {
        if (take(i).any { previous ->
            val a = previous.source.location
            val b = row.source.location
            (mode == SyncMode.BackupThenClean || mode == SyncMode.Bidirectional) && a.intersects(b) ||
                previous.group == row.group && a.type == b.type && a.ref == b.ref && a.path == b.path
        }) return AppStrings.sync_groups_source_conflict
    }
    return null
}

internal fun List<SyncFolderRow>.toFolderTasks(template: SyncTask, previous: List<SyncTask>): List<SyncTask> {
    require(size in 1..MAX_SYNC_PAIRS && sumOf { it.targets.size } in 1..MAX_SYNC_PAIRS)
    folderError(template.mode)?.let { throw IllegalArgumentException(it) }
    val batch = previous.firstOrNull()?.folderLink?.batch ?: Uuid.random().toString()
    val tasks = mutableListOf<SyncTask>()
    for (row in this) {
        val source = row.source.location
        // Destructive modes need the existing all-target preview and cleanup barrier.
        val networkGroup = row.targets.all { it.type == SyncEndpointType.Network } && previous.any {
            it.mode == SyncMode.Update && !it.backup && it.destinations.size > 1 &&
                it.sourceType == source.type && it.sourceRef == source.ref && it.sourcePath == source.path
        }
        val together = template.backup || (template.mode != SyncMode.Update || networkGroup) && row.targets.size > 1
        val chunks = if (together) listOf(row.targets) else row.targets.map { listOf(it) }
        for ((i, targets) in chunks.withIndex()) {
            val bases = if (together) row.bases else listOf(row.bases[i])
            val selections = if (together) row.selectedTargets else listOfNotNull(row.selectedTargets.getOrNull(i))
            val link = SyncFolderLink(batch, row.group, row.index, i, row.source.subdirectory, bases,
                source.networkEntryId, source.connectionBinding, if (bases == selections) emptyList() else selections)
            tasks += targets.first().applyTo(template).copy(
                id = 0L,
                folderLink = link,
                lastRunAt = 0L,
                lastStatus = SyncRunStatus.Idle,
                lastMessage = "",
                sourceType = source.type, sourceRef = source.ref, sourcePath = source.path,
                sourceStorageReference = source.storageReference,
                destinations = if (together) targets else emptyList(),
                selectRecommended = false, preferredEntryIds = emptyList(),
            )
        }
    }
    if (previous.isEmpty()) return tasks
    // Reserve unchanged paths before assigning IDs to edited paths.
    fun SyncTask.targetPaths() = configuredTargets().map { Triple(it.type, it.ref, it.path) }
    val overrideEnabled = previous.firstOrNull { it.id == template.id }?.enabled != template.enabled
    val unused = previous.toMutableList()
    val matches = tasks.map { task ->
        val old = unused.firstOrNull { prior ->
            prior.sourceType == task.sourceType && prior.sourceRef == task.sourceRef && prior.sourcePath == task.sourcePath &&
                prior.targetPaths() == task.targetPaths()
        }
        if (old != null) unused.remove(old)
        old
    }
    return tasks.mapIndexed { index, task ->
        val old = matches[index] ?: unused.removeFirstOrNull() ?: return@mapIndexed task
        task.copy(id = old.id, createdAt = old.createdAt, enabled = if (overrideEnabled) template.enabled else old.enabled,
            lastRunAt = old.lastRunAt, lastStatus = old.lastStatus,
            lastMessage = old.lastMessage, protectedRuleSource = old.protectedRuleSource ?: template.protectedRuleSource)
    }
}

suspend fun SyncState.prepareFolderTasks(
    template: SyncTask,
    groups: List<SyncFolderGroup<RuleLocation>>,
    previous: List<SyncTask>,
): Result<List<SyncTask>> = try {
    require(groups.validFolderCounts()) { AppStrings.sync_groups_incomplete }
    require(template.selectedSources.isEmpty())
    require(groups.all { group ->
        (group.sources.map { it.location } + group.targets).all { root ->
            root.path.isNotBlank() && root.path.split('/', '\\').none { it == ".." }
        }
    }) { AppStrings.sync_rule_ui_path_unavailable }
    // A rule can append a target suffix which does not exist until its first update.
    val selections = previous.mapNotNull { it.folderLink }.flatMap { it.bases.zip(it.selectedTargets) }.toMap()
    val rows = groups.flatMapIndexed { group, value ->
        value.sources.mapIndexed { index, source ->
            require(validSyncSubdirectory(source.subdirectory, value.sources.size > 1)) { AppStrings.sync_groups_invalid_folder }
            val input = source.location
            val bound = if (input.type == SyncEndpointType.Network && input.networkEntryId == null) {
                ruleLocation(input.type, input.ref, input.path, input.storageReference)
            } else input
            val from = inspectDirectory(RulePath(bound), emptyMap(), template.mode, true)
                ?.first ?: error(AppStrings.sync_rule_ui_path_unavailable)
            val suffix = source.outputFolder().takeUnless { it.isEmpty() }?.split('/').orEmpty()
            val roots = value.targets.map { selections[it] ?: it }
            val targets = value.targets.mapIndexed { i, base ->
                val root = roots[i]
                val extra = if (root.path == base.path) emptyList() else {
                    require(root.type == base.type && root.ref == base.ref) { AppStrings.sync_preview_expired }
                    val disk = resolveEndpoint(base.type, base.ref) ?: error(AppStrings.ui_target_endpoint_unavailable)
                    val separator = endpointFiles.endpointSeparator(root.type, disk)
                    val prefix = root.path.trimEnd(separator.single()) + separator
                    require(base.path.startsWith(prefix)) { AppStrings.sync_preview_expired }
                    base.path.removePrefix(prefix).split(separator).also { parts ->
                        require(parts.none { it.isEmpty() || it == ".." || it == "." || it.startsWith('$') })
                    }
                }
                val (target, creating) = inspectDirectory(RulePath(root, extra + suffix), emptyMap(), template.mode, false)
                    ?: error(AppStrings.sync_rule_ui_path_unavailable)
                require(!template.backup || !creating && target.type == SyncEndpointType.Network) { AppStrings.sync_rule_ui_network_targets }
                target
            }
            SyncFolderRow(group, index, source.copy(location = from), value.targets, targets, roots)
        }
    }
    Result.success(rows.toFolderTasks(template, previous))
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}
