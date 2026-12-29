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

data class RuleImportReceipt(val task: SyncTask, val mappingsSaved: Boolean)

data class RuleImportPreview(
    val source: RuleLocation?,
    val targets: List<RuleLocation?>,
    val missing: Set<String>,
    val error: String?,
    val creating: Set<Int>,
    val duplicate: Boolean,
    internal val fingerprint: String,
)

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

private suspend fun SyncState.inspectDirectory(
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

    suspend fun preview(state: SyncState, rule: SyncRule, choices: Map<String, RuleLocation>): RuleImportPreview {
        SyncRulePackage.validate(rule)
        val digest = Json.encodeToString(rule).ruleDigest()
        val resolver = RuleResolver(rule.variables, environment.os, choices, mappings.read(), environment.directories, digest)
        val creating = linkedSetOf<Int>()
        val sourcePath = resolver.resolve(rule.source)
        val sourceName = sourcePath?.let { state.ruleEndpoint(it.root)?.name }.orEmpty()
        val values = mutableMapOf(
            "os" to environment.os, "osVersion" to environment.osVersion, "arch" to environment.arch,
            "deviceName" to environment.deviceName, "deviceType" to environment.deviceType,
            "ruleName" to rule.name, "taskName" to rule.name,
            "sourceDeviceName" to if (sourcePath?.root?.type == SyncEndpointType.Local) environment.deviceName else sourceName,
        )
        suspend fun inspect(expression: String, path: RulePath?, index: Int?): RuleLocation? {
            if (path == null) return null
            if (index != null) {
                values["targetDeviceName"] = if (path.root.type == SyncEndpointType.Local) environment.deviceName
                    else state.ruleEndpoint(path.root)?.name.orEmpty()
            }
            val checked = try {
                state.inspectDirectory(path, values, rule.mode, index == null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (checked == null) resolver.missing += expression.substringBefore('/').drop(1)
            if (index != null && checked?.second == true) creating += index
            return checked?.first
        }
        val source = inspect(rule.source, sourcePath, null)
        if (source != null) values["sourceName"] = source.path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
        val targets = rule.targets.mapIndexed { index, expression ->
            inspect(expression, resolver.resolve(expression), index)
        }
        val error = when {
            currentAccount() != account || environment.hostId.isBlank() || account.isBlank() -> AppStrings.sync_preview_expired
            (rule.backup || targets.size > 1) &&
                (creating.isNotEmpty() || targets.any { it != null && it.type != SyncEndpointType.Network }) ->
                AppStrings.sync_rule_ui_network_targets
            source == null || targets.any { it == null } -> null
            else -> state.checkRuleTargets(rule, source, targets.filterNotNull())
        }
        return RuleImportPreview(source, targets, resolver.missing, error, creating,
            state.tasks.any { it.name == rule.name },
            Json.encodeToString(listOf(account, environment.hostId, digest)).ruleDigest())
    }

    suspend fun save(
        state: SyncState,
        rule: SyncRule,
        choices: Map<String, RuleLocation>,
        remember: Set<String>,
        enabled: Boolean,
        preview: RuleImportPreview,
        confirmReverseTasks: Boolean,
        verifySource: (suspend () -> ProtectedRuleSource)? = null,
    ): Result<RuleImportReceipt> {
        val fresh = preview(state, rule, choices)
        if (fresh != preview || fresh.source == null || fresh.error != null || fresh.missing.isNotEmpty() ||
            fresh.targets.any { it == null } || currentAccount() != account) {
            return Result.failure(IllegalStateException(fresh.error ?: AppStrings.sync_preview_expired))
        }
        val task = SyncRuleExtraction.instantiate(rule, fresh.source, fresh.targets.filterNotNull(), enabled)
            .copy(protectedRuleSource = verifySource?.invoke())
        check(currentAccount() == account) { AppStrings.sync_preview_expired }
        val resolver = RuleResolver(rule.variables, environment.os, choices, emptyMap(), emptyMap(), Json.encodeToString(rule).ruleDigest())
        val used = SyncRuleVariables.roots(listOf(rule.source) + rule.targets +
            rule.variables.mapNotNull { it.overrides[environment.os] ?: it.defaultPath })
        val bindings = choices.filterKeys { it in remember && it in used }
        return state.createOrUpdateTask(task, confirmReverseTasks).map { saved ->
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
            RuleImportReceipt(saved, mappingsSaved)
        }
    }
}

private fun SyncState.checkRuleTargets(rule: SyncRule, source: RuleLocation, targets: List<RuleLocation>): String? {
    for (target in targets) {
        validateTask(rule.name, source.type, source.ref, source.path, target.type, target.ref, target.path)?.let { return it }
        if (source.type == target.type && source.ref == target.ref) {
            val separator = ruleEndpoint(target)?.pathSeparator ?: return AppStrings.ui_target_endpoint_unavailable
            if (syncTargetInsideSourcePath(target.path, source.path, separator)) return AppStrings.ui_target_path_cannot_within_source_directory
        }
    }
    return try {
        requireDistinctStorageDestinations(targets)
        SyncRuleExtraction.instantiate(rule, source, targets)
        null
    } catch (_: IllegalArgumentException) {
        AppStrings.ui_storage_duplicate_target
    }
}
