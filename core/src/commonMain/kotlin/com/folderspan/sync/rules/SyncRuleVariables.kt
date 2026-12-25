package com.folderspan.sync.rules

import com.folderspan.service.network.forPath
import com.folderspan.ui.state.main.StorageDestination
import com.folderspan.ui.state.main.SyncEndpointType
import kotlinx.serialization.Serializable

typealias RuleLocation = StorageDestination

@Serializable
data class SyncRuleVariable(
    val name: String,
    val purpose: String = "",
    val label: String = "",
    val description: String = "",
    val defaultPath: String? = null,
    val overrides: Map<String, String> = emptyMap(),
    val connection: Boolean = false,
)

object SyncRuleVariables {
    val directories = setOf("home", "documents", "downloads", "photos", "pictures", "videos",
        "music", "audio", "recordings", "screenshots", "projects", "archives", "shared", "temporary")
    val locations = setOf("local", "external", "remote", "network", "cloud", "backup", "sync",
        "workspace", "receive", "export")
    val fragments = setOf("deviceName", "deviceType", "os", "osVersion", "arch", "ruleName",
        "taskName", "sourceName", "sourceDeviceName", "targetDeviceName")
    val platforms = setOf("windows", "macos", "linux", "android", "ios")
    val positions = directories + locations
    private val reserved = (positions + fragments).mapTo(mutableSetOf()) { it.lowercase() }
    private val identifier = Regex("[a-zA-Z][a-zA-Z0-9_]{0,63}")
    private val reservedFile = Regex("^(con|prn|aux|nul|com[1-9]|lpt[1-9])([.].*)?$", RegexOption.IGNORE_CASE)
    private val forbidden = "/\\:*?\"<>|$"
    private val encodedEscape = Regex("%[a-fA-F0-9]{2}")

    private fun unsafe(c: Char) = c in forbidden || c.isISOControl() ||
        c in '\u202a'..'\u202e' || c in '\u2066'..'\u2069'

    private fun validSegment(segment: String) = segment.isNotBlank() &&
        segment.encodeToByteArray().size <= 255 && !segment.endsWith('.') && segment == segment.trim() &&
        !segment.any(::unsafe) && !reservedFile.matches(segment) && !encodedEscape.containsMatchIn(segment)

    fun fragment(value: String): String {
        val result = value.map { if (unsafe(it)) '_' else it }.joinToString("").trim { it == '.' || it.isWhitespace() }
        require(validSegment(result))
        return result
    }

    fun roots(paths: List<String>): Set<String> =
        paths.mapTo(linkedSetOf()) { it.substringBefore('/').removePrefix("$") }

    fun validate(variables: List<SyncRuleVariable>, paths: List<String>) {
        require(variables.size <= 64)
        val names = reserved.toMutableSet()
        val custom = variables.associateBy { it.name }
        for (v in variables) {
            require(identifier.matches(v.name) && names.add(v.name.lowercase()))
            require(v.purpose.isEmpty() || v.purpose in positions)
            require(v.overrides.keys.all { it in platforms })
            require(v.label.length <= 128 && v.description.length <= 1024)
        }
        fun checkExpression(path: String): String {
            require(path.length in 2..4096 && path.startsWith('$'))
            val segments = path.split('/')
            require(segments.size <= 64)
            val root = segments.first().drop(1)
            require(root in positions || root in custom)
            for (part in segments.drop(1)) {
                if (part.startsWith('$')) require(part.drop(1) in fragments)
                else require(validSegment(part))
            }
            return root
        }
        paths.forEach(::checkExpression)
        val dependencies = variables.associate { variable ->
            variable.name to (listOfNotNull(variable.defaultPath) + variable.overrides.values).map(::checkExpression)
        }
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun visit(name: String) {
            if (name in visited) return
            require(visiting.add(name))
            dependencies[name]?.forEach(::visit)
            visiting.remove(name)
            visited.add(name)
        }
        custom.keys.forEach(::visit)
    }
}

internal data class RulePath(val root: RuleLocation, val segments: List<String> = emptyList()) {
    fun expand(separator: String, values: Map<String, String>): RuleLocation {
        require(separator == "/" || separator == "\\")
        if (segments.isEmpty()) return root
        val parts = segments.map {
            if (it.startsWith('$')) SyncRuleVariables.fragment(requireNotNull(values[it.drop(1)])) else it
        }
        val result = root.path.trimEnd(separator.single()) + separator + parts.joinToString(separator)
        require(result.length <= 4096 && parts.size <= 64)
        return root.copy(path = result, storageReference = root.storageReference?.let {
            requireNotNull(it.forPath(root.path, result, true))
        })
    }
}

/** Only an absent layer may fall through. A stale explicit binding must be repaired. */
internal class RuleResolver(
    variables: List<SyncRuleVariable>,
    private val os: String,
    private val choices: Map<String, RuleLocation>,
    private val remembered: Map<String, RuleLocation>,
    private val directories: Map<String, String>,
    private val ruleKey: String,
) {
    private val custom = variables.associateBy { it.name }
    private val cache = mutableMapOf<String, RulePath?>()
    val missing = linkedSetOf<String>()

    fun key(name: String): String {
        val variable = custom[name] ?: return name
        return variable.purpose.ifEmpty { "$ruleKey/$name" }
    }

    fun resolve(expression: String): RulePath? {
        val name = expression.substringBefore('/').drop(1)
        if (name !in cache) cache[name] = findRoot(name)
        val base = cache[name] ?: return null
        return base.copy(segments = base.segments + expression.split('/').drop(1))
    }

    private fun findRoot(name: String): RulePath? {
        val variable = custom[name]
        val explicit = choices[name] ?: remembered[key(name)]
        val default = variable?.overrides?.get(os) ?: variable?.defaultPath
        val path = when {
            explicit != null -> RulePath(explicit)
            default != null -> resolve(default) ?: return null
            else -> directories[variable?.purpose?.ifBlank { name } ?: name]?.let {
                RulePath(RuleLocation(SyncEndpointType.Local, "", it))
            }
        }
        if (path == null || path.root.path.isBlank() ||
            (variable?.connection == true && path.root.type == SyncEndpointType.Local)) {
            missing += name
            return null
        }
        return path
    }
}
