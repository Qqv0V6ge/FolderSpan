package com.folderspan.utils

import com.folderspan.exception.AuthorityException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class FileSensitivity {
    @SerialName("none")
    None,

    @SerialName("sensitive")
    Sensitive,

    @SerialName("critical")
    Critical,
}

data class SensitivePathClassification(
    val sensitivity: FileSensitivity,
    val category: String = "",
    val isValid: Boolean = true,
) {
    val isProtected: Boolean
        get() = sensitivity != FileSensitivity.None
}

internal data class SensitivePathRule(
    val path: String,
    val sensitivity: FileSensitivity,
    val category: String,
    val includeDescendants: Boolean = true,
)

internal expect fun platformSensitivePathRules(): List<SensitivePathRule>

/**
 * 对外部文件请求执行不触碰文件系统的敏感路径分类。
 *
 * Token scope、设备角色和路径授权仍由各自服务负责；本策略只负责在授权之后阻止
 * FolderSpan 私有数据、凭据、运行态和恢复缓存被通用文件接口访问。
 */
object SensitiveFileAccessPolicy {
    private val rules: List<SensitivePathRule> by lazy {
        platformSensitivePathRules() + commonSensitivePathRules()
    }

    fun classify(path: String): SensitivePathClassification =
        classify(path, PathUtils.getPathSeparator(), rules)

    fun permissionForExternalPath(path: String): FileAccessPermission =
        if (classify(path).isProtected) FileAccessPermission.Denied else FileAccessPermission.Allowed

    fun deniedException(path: String): AuthorityException? {
        val classification = classify(path)
        if (!classification.isProtected) return null
        return AuthorityException(protectedPathMessage(classification))
    }

    fun protectedPathMessage(classification: SensitivePathClassification): String {
        val category = classification.category.ifBlank { INVALID_PATH_CATEGORY }
        return "Sensitive application data is protected ($category)"
    }

    internal fun classify(
        path: String,
        separator: String,
        rules: List<SensitivePathRule>,
    ): SensitivePathClassification {
        val target = comparablePath(path, separator)
            ?: return SensitivePathClassification(
                sensitivity = FileSensitivity.Critical,
                category = INVALID_PATH_CATEGORY,
                isValid = false,
            )

        val matched = rules.mapNotNull { rule ->
            val root = comparablePath(rule.path, separator) ?: return@mapNotNull null
            val matches = target == root || (
                rule.includeDescendants &&
                    target.startsWith(if (root.endsWith('/')) root else "$root/")
                )
            if (matches) root.length to rule else null
        }.maxWithOrNull(
            compareBy<Pair<Int, SensitivePathRule>> { item -> item.first }
                .thenBy { item -> item.second.sensitivity.ordinal }
        )?.second

        return if (matched == null) {
            SensitivePathClassification(FileSensitivity.None)
        } else {
            SensitivePathClassification(matched.sensitivity, matched.category)
        }
    }

    private fun commonSensitivePathRules(): List<SensitivePathRule> {
        val separator = PathUtils.getPathSeparator()
        val appPath = PathUtils.getAppPath()
        val cachePath = PathUtils.getCachePath()
        val rules = mutableListOf<SensitivePathRule>()

        fun addExact(base: String, name: String, sensitivity: FileSensitivity, category: String) {
            rules += SensitivePathRule(
                path = joinPath(base, name, separator),
                sensitivity = sensitivity,
                category = category,
                includeDescendants = false,
            )
        }

        fun addDirectory(base: String, name: String, sensitivity: FileSensitivity, category: String) {
            rules += SensitivePathRule(
                path = joinPath(base, name, separator),
                sensitivity = sensitivity,
                category = category,
            )
        }

        listOf("folderspan.db", "folderspan.db-wal", "folderspan.db-shm", "folderspan.db-journal")
            .forEach { name -> addExact(appPath, name, FileSensitivity.Critical, "database") }
        addDirectory(appPath, "tls-identity", FileSensitivity.Critical, "tls_identity")

        val runtimeDirectories = listOf(
            "sync-tasks" to "sync_tasks",
            "share-history" to "share_history",
            "task-runtime" to "task_runtime",
            "task-failure-results" to "task_failure_results",
            "sync-stage" to "sync_staging",
            "device_logs" to "device_logs",
        )
        val cacheDirectories = listOf(
            "file-editor-backups" to "editor_backups",
            "file-editor-recovery" to "editor_recovery",
            "editor-content" to "editor_content_cache",
            "file-editor-line-index" to "editor_line_index",
            "mcp-file-staging" to "mcp_staging",
        )
        runtimeDirectories.forEach { (name, category) ->
            addDirectory(appPath, name, FileSensitivity.Sensitive, category)
        }
        cacheDirectories.forEach { (name, category) ->
            addDirectory(cachePath, name, FileSensitivity.Sensitive, category)
        }
        return rules
    }

    private fun comparablePath(path: String, separator: String): String? {
        val normalized = normalizePathForSecurityBoundary(path, separator) ?: return null
        return if (separator == "\\") normalized.lowercase() else normalized
    }

    private fun joinPath(base: String, child: String, separator: String): String =
        base.trimEnd('/', '\\') + separator + child

    private const val INVALID_PATH_CATEGORY = "invalid_path"
}
