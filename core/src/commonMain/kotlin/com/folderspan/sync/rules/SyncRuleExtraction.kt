package com.folderspan.sync.rules

import com.folderspan.ui.state.main.SyncBidiConflictPolicy
import com.folderspan.ui.state.main.SyncConflictPolicy
import com.folderspan.ui.state.main.SyncEndpointType
import com.folderspan.ui.state.main.SyncMode
import com.folderspan.ui.state.main.SyncNotifyLevel
import com.folderspan.ui.state.main.SyncScheduleType
import com.folderspan.ui.state.main.SyncTask
import com.folderspan.ui.state.main.requireDistinctStorageDestinations
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** The portable allowlist. Never serialize a task, an endpoint or an authorization into a rule. */
@Serializable
data class SyncRule(
    val name: String,
    val description: String = "",
    val source: String,
    val targets: List<String>,
    val variables: List<SyncRuleVariable> = emptyList(),
    val includeSubdirectories: Boolean = true,
    val includeEmptyDirectories: Boolean = true,
    val filterRaw: String = "",
    val useIgnoreFiles: Boolean = false,
    val ignoreFileNames: List<String> = emptyList(),
    val conflictPolicy: SyncConflictPolicy = SyncConflictPolicy.Replace,
    val scheduleType: SyncScheduleType = SyncScheduleType.Manual,
    val intervalMinutes: Long = 0,
    val backup: Boolean = false,
    val retryCount: Int = 1,
    val timeoutSeconds: Int = 120,
    val parallelism: Int = 1,
    val mode: SyncMode = SyncMode.Update,
    val bidiConflictPolicy: SyncBidiConflictPolicy = SyncBidiConflictPolicy.KeepBoth,
    val recycleEnabled: Boolean = true,
    val recycleRetentionDays: Int = 30,
    val deleteThreshold: Int = 100,
    val includeRaw: String = "",
    val scheduleTimeMinutes: Int = 120,
    val scheduleWeekdays: Int = 0,
    val triggerOnDeviceConnect: Boolean = false,
    val triggerOnNetworkAvailable: Boolean = false,
    val requireWifi: Boolean = false,
    val requireCharging: Boolean = false,
    val notifyLevel: SyncNotifyLevel = SyncNotifyLevel.FailuresAndConfirmations,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val groups: List<SyncFolderGroup<String>> = emptyList(),
) {
    val folderGroups: List<SyncFolderGroup<String>> get() =
        groups.ifEmpty { listOf(SyncFolderGroup(listOf(SyncFolderSource(source, "")), targets)) }

    val locations: List<String> get() = folderGroups.flatMap { group -> group.sources.map { it.location } + group.targets }

    fun withGroups(value: List<SyncFolderGroup<String>>) = copy(
        source = value.first().sources.first().location, targets = value.first().targets, groups = value,
    )
}

object SyncRuleExtraction {
    /** The caller checks that the concrete source is a directory before offering export. */
    fun extract(
        task: SyncTask,
        directories: Map<String, String> = emptyMap(),
        mappings: Map<String, RuleLocation> = emptyMap(),
        deviceName: String = "",
        members: List<SyncTask> = listOf(task),
    ): SyncRule {
        require(members.isNotEmpty() && task in members)
        members.forEach(::checkExportable)

        val groups = if (task.folderLink == null) emptyList() else restoreFolderGroups(members)

        // Match the importer's saved purpose before falling back to a system directory.
        val roots = buildMap {
            mappings.forEach { (key, value) ->
                if (key in SyncRuleVariables.positions && value.type == SyncEndpointType.Local) put(key, value.path)
            }
            directories.forEach { (key, path) ->
                if (key in SyncRuleVariables.directories && key !in mappings) put(key, path)
            }
        }
        val deviceSegments = listOfNotNull(deviceName, task.ownerDeviceName)
            .filter(String::isNotBlank)
            .mapNotNull { runCatching { SyncRuleVariables.fragment(it) }.getOrNull() }
        val variables = mutableListOf<SyncRuleVariable>()
        fun expression(type: SyncEndpointType, path: String, variable: String): String {
            if (type == SyncEndpointType.Local) {
                localExpression(path, roots, deviceSegments)?.let { return it }
            }
            variables += SyncRuleVariable(name = variable, connection = type != SyncEndpointType.Local)
            return "$" + variable
        }

        var sourceIndex = 0
        var targetIndex = 0
        val portable = groups.map { group ->
            SyncFolderGroup(
                group.sources.map { source ->
                    val root = source.location
                    val key = "sourceFolder" + (++sourceIndex)
                    SyncFolderSource(expression(root.type, root.path, key), source.subdirectory)
                },
                group.targets.map { target -> expression(target.type, target.path, "targetFolder" + (++targetIndex)) },
            )
        }
        val source = portable.firstOrNull()?.sources?.first()?.location ?: expression(task.sourceType, task.sourcePath, "sourceFolder")
        val targets = portable.firstOrNull()?.targets ?: task.configuredTargets().mapIndexed { index, destination ->
            expression(destination.type, destination.path, "targetFolder" + (index + 1))
        }
        val rule = SyncRule(
            name = task.name,
            source = source,
            targets = targets,
            variables = variables,
            groups = portable,
            includeSubdirectories = task.includeSubdirectories,
            includeEmptyDirectories = task.includeEmptyDirectories,
            filterRaw = task.filterRaw,
            useIgnoreFiles = task.useIgnoreFiles,
            ignoreFileNames = task.ignoreFileNames,
            conflictPolicy = task.conflictPolicy,
            scheduleType = task.scheduleType,
            intervalMinutes = task.intervalMinutes,
            backup = task.backup,
            retryCount = task.retryCount,
            timeoutSeconds = task.timeoutSeconds,
            parallelism = task.parallelism,
            mode = task.mode,
            bidiConflictPolicy = task.bidiConflictPolicy,
            recycleEnabled = task.recycleEnabled,
            recycleRetentionDays = task.recycleRetentionDays,
            deleteThreshold = task.deleteThreshold,
            includeRaw = task.includeRaw,
            scheduleTimeMinutes = task.scheduleTimeMinutes,
            scheduleWeekdays = task.scheduleWeekdays,
            triggerOnDeviceConnect = task.triggerOnDeviceConnect,
            triggerOnNetworkAvailable = task.triggerOnNetworkAvailable,
            requireWifi = task.requireWifi,
            requireCharging = task.requireCharging,
            notifyLevel = task.notifyLevel,
        )
        SyncRulePackage.validate(rule)
        return rule
    }

    private fun checkExportable(task: SyncTask) {
        if (task.protectedRuleSource != null) throw SyncRulePackageException(SyncRulePackageError.Protected)
        if (task.selectedSources.isNotEmpty() || task.selectRecommended) {
            throw SyncRulePackageException(SyncRulePackageError.UnsupportedSelection)
        }
        if (task.sourceStorageReference != null || task.targetStorageReference != null ||
            task.destinations.any { it.storageReference != null } || task.currentSourceReferences.isNotEmpty()
        ) {
            throw SyncRulePackageException(SyncRulePackageError.UnsupportedReference)
        }
        if (task.folderLink?.bases?.any { it.storageReference != null } == true) {
            throw SyncRulePackageException(SyncRulePackageError.UnsupportedReference)
        }
    }

    /** Only trust recognized, concrete host directories. Never compare host paths with remote paths. */
    private fun localExpression(path: String, roots: Map<String, String>, deviceSegments: List<String>): String? {
        val windows = path.getOrNull(1) == ':' || path.startsWith("\\\\")
        fun normalized(value: String) = (if (windows) value.replace('\\', '/') else value).trimEnd('/')
        val candidate = normalized(path)
        val root = roots.asSequence()
            .map { it.key to normalized(it.value) }
            .filter { (_, base) ->
                base.isNotBlank() && (candidate.equals(base, ignoreCase = windows) ||
                    candidate.startsWith("$base/", ignoreCase = windows))
            }
            .maxByOrNull { it.second.length } ?: return null
        val suffix = candidate.substring(root.second.length)
        // A literal "$deviceName" in an author's folder must not become a dynamic segment.
        if ('$' in suffix) throw SyncRulePackageException(SyncRulePackageError.Unsafe)
        val portable = suffix.split('/').joinToString("/") { segment ->
            if (deviceSegments.any { segment.equals(it, ignoreCase = windows) }) "\$deviceName" else segment
        }
        return "$" + root.first + portable
    }

    /** Produce an unsaved, independent task. createOrUpdateTask supplies its ID and owner on confirmation. */
    fun instantiate(
        rule: SyncRule,
        source: RuleLocation,
        targets: List<RuleLocation>,
        enabled: Boolean = false,
    ): SyncTask {
        SyncRulePackage.validate(rule)
        require(rule.groups.isEmpty() && targets.size == rule.targets.size)
        val target = targets.first()
        val destinations = if (targets.size > 1 || rule.backup) {
            targets.toList().also(::requireDistinctStorageDestinations)
        } else {
            emptyList()
        }
        return SyncTask(
            id = 0,
            name = rule.name,
            enabled = enabled,
            sourceType = source.type,
            sourceRef = source.ref,
            sourcePath = source.path,
            sourceStorageReference = source.storageReference,
            targetType = target.type,
            targetRef = target.ref,
            targetPath = target.path,
            targetStorageReference = target.storageReference,
            destinations = destinations,
            includeSubdirectories = rule.includeSubdirectories,
            includeEmptyDirectories = rule.includeEmptyDirectories,
            filterRaw = rule.filterRaw,
            useIgnoreFiles = rule.useIgnoreFiles,
            ignoreFileNames = rule.ignoreFileNames,
            conflictPolicy = rule.conflictPolicy,
            scheduleType = rule.scheduleType,
            intervalMinutes = rule.intervalMinutes,
            backup = rule.backup,
            retryCount = rule.retryCount,
            timeoutSeconds = rule.timeoutSeconds,
            parallelism = rule.parallelism,
            mode = rule.mode,
            bidiConflictPolicy = rule.bidiConflictPolicy,
            recycleEnabled = rule.recycleEnabled,
            recycleRetentionDays = rule.recycleRetentionDays,
            deleteThreshold = rule.deleteThreshold,
            includeRaw = rule.includeRaw,
            scheduleTimeMinutes = rule.scheduleTimeMinutes,
            scheduleWeekdays = rule.scheduleWeekdays,
            triggerOnDeviceConnect = rule.triggerOnDeviceConnect,
            triggerOnNetworkAvailable = rule.triggerOnNetworkAvailable,
            requireWifi = rule.requireWifi,
            requireCharging = rule.requireCharging,
            notifyLevel = rule.notifyLevel,
        )
    }
}
