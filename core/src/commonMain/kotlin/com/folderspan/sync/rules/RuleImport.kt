package com.folderspan.sync.rules

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.network.buildProtocolId
import com.folderspan.service.network.StorageReference
import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.SyncMode
import com.folderspan.ui.state.main.SyncState
import com.folderspan.ui.state.main.SyncTask
import com.folderspan.ui.state.main.ProtectedRuleSource
import com.folderspan.ui.state.main.matches
import com.folderspan.ui.state.main.requireDistinctStorageDestinations
import com.folderspan.ui.state.main.storageDestination
import com.folderspan.ui.state.main.syncModeEndpointError
import com.folderspan.ui.state.main.syncTargetInsideSourcePath
import com.russhwolf.settings.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import strings.AppStrings

data class RuleImportReceipt(val task: SyncTask, val mappingsSaved: Boolean, val tasks: List<SyncTask> = listOf(task))

data class RulePreviewRow(
    val group: Int,
    val index: Int,
    val source: RuleLocation?,
    val folder: String,
    val bases: List<RuleLocation?>,
    val targets: List<RuleLocation?>,
    val selectedTargets: List<RuleLocation> = emptyList(),
) {
    internal fun resolved(): SyncFolderRow? {
        if (source == null || null in bases || null in targets) return null
        return SyncFolderRow(group, index, SyncFolderSource(source, folder), bases.filterNotNull(), targets.filterNotNull(), selectedTargets)
    }
}

data class RuleImportPreview(
    val source: RuleLocation?,
    val targets: List<RuleLocation?>,
    val missing: Set<String>,
    val error: String?,
    val creating: Set<Int>,
    val duplicate: Boolean,
    internal val fingerprint: String,
    val rows: List<RulePreviewRow> = emptyList(),
)

data class RuleGroupIndices(val sources: IntRange, val targets: IntRange)

/** Keep stable edit keys for the original expressions. Extra keys address per-source output folders. */
class RuleImportPaths(rule: SyncRule, subdirectories: Map<Int, String>) {
    private val originals = rule.locations
    val groups = buildList {
        var start = 0
        for (group in rule.folderGroups) {
            val split = start + group.sources.size
            add(RuleGroupIndices(start until split, split until split + group.targets.size))
            start = split + group.targets.size
        }
    }
    private val folders = buildMap {
        if (rule.groups.isNotEmpty()) groups.forEachIndexed { i, indices ->
            indices.sources.forEachIndexed { j, index -> put(folderKey(index), rule.groups[i].sources[j].subdirectory) }
        }
    }
    fun folderKey(index: Int): Int = originals.size + index
    fun isSource(index: Int): Boolean = groups.any { index in it.sources }
    init {
        require(subdirectories.keys.all { it in originals.indices || it in folders })
    }

    val expressions = originals.mapIndexed { index, expression ->
        val suffix = subdirectories[index] ?: return@mapIndexed expression
        val root = expression.substringBefore('/')
        if (suffix.isEmpty()) root else "$root/$suffix"
    }
    val outputFolders = folders.mapValues { (key, value) -> subdirectories[key] ?: value }
    val invalid = subdirectories.keys.filterTo(mutableSetOf()) { index ->
        if (index in folders) {
            val source = index - originals.size
            val multiple = groups.single { source in it.sources }.sources.count() > 1
            return@filterTo !validSyncSubdirectory(outputFolders.getValue(index), multiple)
        }
        val expression = expressions[index]
        try {
            SyncRuleVariables.validate(rule.variables, listOf(expression))
            SyncRulePackage.checkPath(expression)
            isSource(index) && expression.split('/').drop(1).any { it.startsWith('$') && it.drop(1) !in fragments(0) }
        } catch (_: IllegalArgumentException) {
            true
        }
    }
    val duplicates = groups.flatMap { group ->
        listOf(group.sources, group.targets).flatMap { indices ->
            indices.groupBy { expressions[it] }.values.filter { it.size > 1 }.flatten()
        }
    }.toSet()
    val valid: Boolean get() = invalid.isEmpty() && duplicates.isEmpty()

    fun originalSuffix(index: Int): String = folders[index] ?: originals[index].substringAfter('/', "")

    companion object {
        fun fragments(index: Int): Set<String> = if (index == 0) {
            SyncRuleVariables.fragments - "sourceName" - "targetDeviceName"
        } else SyncRuleVariables.fragments
    }
}

fun SyncState.ruleLocation(
    type: SyncEndpointType,
    ref: String,
    path: String,
    storageReference: StorageReference? = null,
): RuleLocation {
    if (type != SyncEndpointType.Network) return RuleLocation(type, ref, path, storageReference)
    val entry = networkState.entries.singleOrNull { it.network.buildProtocolId() == ref }
        ?: error(AppStrings.ui_network_endpoint_unavailable)
    return entry.storageDestination(path, storageReference)
}

suspend fun SyncState.requireRuleSourceDirectory(task: SyncTask) {
    val disk = resolveEndpoint(task.sourceType, task.sourceRef) ?: error(AppStrings.ui_source_endpoint_unavailable)
    val info = endpointFiles.readPathInfo(task.sourceType, task.sourceRef, disk, task.sourcePath, sourceLocation(task)).getOrThrow()
    require(info?.isDirectory == true && !info.isSymbolicLink) { AppStrings.sync_mode_directory_required }
}

private fun SyncState.ruleEndpoint(location: RuleLocation) = resolveEndpoint(location.type, location.ref)?.takeIf {
    when (location.type) {
        SyncEndpointType.Network -> networkState.entries.singleOrNull { entry ->
            entry.network.buildProtocolId() == location.ref
        }?.let { entry -> location.matches(entry) } == true
        SyncEndpointType.Device -> location.ref.isNotBlank()
        SyncEndpointType.Local -> location.ref.isEmpty()
    }
}

internal suspend fun SyncState.inspectDirectory(
    path: RulePath,
    values: Map<String, String>,
    mode: SyncMode,
    source: Boolean,
): Pair<RuleLocation, Boolean>? {
    val root = path.root
    val disk = ruleEndpoint(root) ?: return null
    val separator = endpointFiles.endpointSeparator(root.type, disk)
    val result = path.expand(separator, values)
    val permissions = endpointFiles.capabilities(disk).getOrThrow()
    if (syncModeEndpointError(mode, source, true, permissions) != null) return null
    val write = !source || mode in setOf(SyncMode.BackupThenClean, SyncMode.Bidirectional)
    var current = root
    for (depth in 0..path.segments.size) {
        val candidate = path.copy(segments = path.segments.take(depth)).expand(separator, values)
        val reference = FileSimpleInfo.pathFileSimpleInfo(candidate.path).withCopy(storageReference = candidate.storageReference)
        val info = endpointFiles.readPathInfo(root.type, root.ref, disk, candidate.path, reference).getOrThrow()
        if (info == null) {
            // Only a suffix below a verified writable selection may be created by the eventual run.
            if (source || depth == 0 || mode != SyncMode.Update) return null
            return result to true
        }
        if (!info.isDirectory || info.isSymbolicLink) return null
        if (root.type == SyncEndpointType.Local && !checkRuleDirectory(candidate.path, write && (depth == path.segments.size ||
                !source && mode == SyncMode.Update))) return null
        current = candidate.copy(storageReference = info.storageReference ?: candidate.storageReference)
    }
    return current to false
}

class RuleScope(
    private val environment: SyncRuleEnvironment,
    private val account: String,
    settings: Settings,
    private val currentAccount: suspend () -> String,
) {
    val mappings = RuleMappings(settings, account, environment.hostId)

    suspend fun preview(
        state: SyncState,
        rule: SyncRule,
        choices: Map<String, RuleLocation>,
        subdirectories: Map<Int, String> = emptyMap(),
    ): RuleImportPreview {
        SyncRulePackage.validate(rule)
        val paths = RuleImportPaths(rule, subdirectories)
        require(paths.valid)
        // Private mappings belong to the original package, never to an edited import.
        val digest = Json.encodeToString(rule).ruleDigest()
        val resolver = RuleResolver(rule.variables, environment.os, choices, mappings.read(), environment.directories, digest)
        val creating = linkedSetOf<Int>()
        var targetNumber = 0
        val rows = paths.groups.flatMapIndexed { group, indices ->
            indices.sources.mapIndexed { index, sourceIndex ->
                val sourceExpression = paths.expressions[sourceIndex]
                val sourcePath = resolver.resolve(sourceExpression)
                val sourceName = sourcePath?.let { state.ruleEndpoint(it.root)?.name }.orEmpty()
                val values = mutableMapOf(
                    "os" to environment.os, "osVersion" to environment.osVersion, "arch" to environment.arch,
                    "deviceName" to environment.deviceName, "deviceType" to environment.deviceType,
                    "ruleName" to rule.name, "taskName" to rule.name,
                    "sourceDeviceName" to if (sourcePath?.root?.type == SyncEndpointType.Local) environment.deviceName else sourceName,
                )
                suspend fun inspect(expression: String, path: RulePath?, source: Boolean): RuleLocation? {
                    if (path == null) return null
                    val checked = try {
                        state.inspectDirectory(path, values, rule.mode, source)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (checked == null) resolver.missing += expression.substringBefore('/').drop(1)
                    if (!source && checked?.second == true) creating += targetNumber
                    return checked?.first
                }
                val source = inspect(sourceExpression, sourcePath, true)
                if (source != null) values["sourceName"] = source.folderName()
                val folder = paths.outputFolders[paths.folderKey(sourceIndex)].orEmpty()
                val suffix = folder.takeIf { it.isNotEmpty() }?.split('/').orEmpty()
                val bases = mutableListOf<RuleLocation?>()
                val selections = mutableListOf<RuleLocation>()
                val targets = indices.targets.map { targetIndex ->
                    val expression = paths.expressions[targetIndex]
                    val path = resolver.resolve(expression)
                    if (path != null) selections += path.root
                    values["targetDeviceName"] = if (path?.root?.type == SyncEndpointType.Local) environment.deviceName
                        else path?.let { state.ruleEndpoint(it.root)?.name }.orEmpty()
                    val checked = inspect(expression, path?.copy(segments = path.segments + suffix), false)
                    bases += if (checked != null && path != null && suffix.isNotEmpty()) {
                        val disk = checkNotNull(state.ruleEndpoint(path.root))
                        path.expand(state.endpointFiles.endpointSeparator(path.root.type, disk), values)
                    } else checked
                    targetNumber++
                    checked
                }
                RulePreviewRow(group, index, source, folder, bases, targets, selections)
            }
        }
        val targets = rows.flatMap { it.targets }
        val resolved = rows.mapNotNull { it.resolved() }
        val error = when {
            currentAccount() != account || environment.hostId.isBlank() || account.isBlank() -> AppStrings.sync_preview_expired
            rule.backup && (creating.isNotEmpty() || targets.any { it != null && it.type != SyncEndpointType.Network }) ->
                AppStrings.sync_rule_ui_network_targets
            resolved.size != rows.size -> null
            else -> resolved.folderError(rule.mode) ?: resolved.firstNotNullOfOrNull {
                state.checkRuleTargets(rule, it.source.location, it.targets)
            }
        }
        return RuleImportPreview(rows.first().source, targets, resolver.missing, error, creating,
            state.tasks.any { it.name == rule.name },
            Json.encodeToString(listOf(account, environment.hostId, digest) + paths.expressions + paths.outputFolders.values).ruleDigest(), rows)
    }

    suspend fun save(
        state: SyncState,
        rule: SyncRule,
        choices: Map<String, RuleLocation>,
        remember: Set<String>,
        enabled: Boolean,
        preview: RuleImportPreview,
        confirmReverseTasks: Boolean,
        subdirectories: Map<Int, String> = emptyMap(),
        verifySource: (suspend () -> ProtectedRuleSource)? = null,
    ): Result<RuleImportReceipt> {
        val fresh = preview(state, rule, choices, subdirectories)
        if (fresh != preview || fresh.source == null || fresh.error != null || fresh.missing.isNotEmpty() ||
            fresh.targets.any { it == null } || currentAccount() != account) {
            return Result.failure(IllegalStateException(fresh.error ?: AppStrings.sync_preview_expired))
        }
        val rows = fresh.rows.map { it.resolved() ?: return Result.failure(IllegalStateException(AppStrings.sync_preview_expired)) }
        val targets = fresh.targets.filterNotNull()
        val native = rule.groups.isEmpty() && (targets.size == 1 ||
            fresh.creating.isEmpty() && targets.all { it.type == SyncEndpointType.Network })
        val template = SyncRuleExtraction.instantiate(
            if (native) rule else rule.copy(groups = emptyList(), targets = rule.targets.take(1)),
            fresh.source, if (native) targets else targets.take(1), enabled,
        ).copy(protectedRuleSource = verifySource?.invoke())
        val tasks = if (native) listOf(template) else rows.toFolderTasks(template, emptyList())
        check(currentAccount() == account) { AppStrings.sync_preview_expired }
        val resolver = RuleResolver(rule.variables, environment.os, choices, emptyMap(), emptyMap(), Json.encodeToString(rule).ruleDigest())
        val used = SyncRuleVariables.roots(rule.locations +
            rule.variables.mapNotNull { it.overrides[environment.os] ?: it.defaultPath })
        val bindings = choices.filterKeys { it in remember && it in used }
        return state.createOrUpdateTasks(tasks, confirmReverseTasks).map { saved ->
            // The task is committed. A preference write failure must never prompt a second import.
            val mappingsSaved = try {
                if (bindings.isNotEmpty() && currentAccount() != account) {
                    false
                } else {
                    bindings.forEach { (name, value) -> mappings.update(resolver.key(name), value) }
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            RuleImportReceipt(saved.first(), mappingsSaved, saved)
        }
    }
}

private suspend fun SyncState.checkRuleTargets(rule: SyncRule, source: RuleLocation, targets: List<RuleLocation>): String? {
    for (target in targets) {
        validateTask(rule.name, source.type, source.ref, source.path, target.type, target.ref, target.path)?.let { return it }
        if (source.type == target.type && source.ref == target.ref) {
            val separator = ruleEndpoint(target)?.pathSeparator ?: return AppStrings.ui_target_endpoint_unavailable
            if (syncTargetInsideSourcePath(target.path, source.path, separator)) return AppStrings.ui_target_path_cannot_within_source_directory
        }
    }
    if (rule.useIgnoreFiles) {
        val available = discoverSourceIgnoreFileNames(source.type, source.ref, source.path, source.storageReference)
            .getOrElse {
                if (it is CancellationException) throw it
                return AppStrings.sync_rule_ui_path_unavailable
            }
        rule.ignoreFileNames.firstOrNull { it !in available }?.let {
            return AppStrings.ui_ignore_file_not_found_in_source_arg0.format(arg0 = it)
        }
    }
    return try {
        requireDistinctStorageDestinations(targets)
        null
    } catch (_: IllegalArgumentException) {
        AppStrings.ui_storage_duplicate_target
    }
}
