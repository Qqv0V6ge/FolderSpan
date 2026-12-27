package com.folderspan.sync.rules

import java.nio.file.Files
import java.nio.file.Path

private val xdgPurposes = mapOf(
    "DOCUMENTS" to "documents",
    "DOWNLOAD" to "downloads",
    "PICTURES" to "pictures",
    "VIDEOS" to "videos",
    "MUSIC" to "music",
    "PUBLICSHARE" to "shared",
)
private val xdgEntry = Regex("""XDG_([A-Z]+)_DIR\s*=\s*"((?:\\.|[^"\\])*)"\s*(?:#.*)?""")
private const val XDG_USER_DIRS_MAX_BYTES = 64 * 1024

internal fun linuxSyncRuleDirectories(home: Path?, configHome: String?, temporary: String?): Map<String, String> {
    val config = absoluteSyncRulePath(configHome) ?: home?.resolve(".config")
    val configured = config?.resolve("user-dirs.dirs")?.let { file ->
        runCatching {
            if (!Files.isRegularFile(file)) return@runCatching emptyMap()
            Files.newInputStream(file).use { input ->
                val bytes = input.readNBytes(XDG_USER_DIRS_MAX_BYTES + 1)
                if (bytes.size > XDG_USER_DIRS_MAX_BYTES) emptyMap()
                else parseXdgSyncRuleDirectories(bytes.decodeToString(throwOnInvalidSequence = true), home)
            }
        }.getOrDefault(emptyMap())
    }.orEmpty()
    return buildMap {
        home?.let { put("home", it.toString()) }
        temporary?.let { put("temporary", it) }
        putAll(configured)
        configured["pictures"]?.let { put("photos", it) }
    }
}

internal fun parseXdgSyncRuleDirectories(text: String, home: Path?): Map<String, String> = buildMap {
    for (line in text.lineSequence()) {
        val match = xdgEntry.matchEntire(line.trim()) ?: continue
        val purpose = xdgPurposes[match.groupValues[1]] ?: continue
        val value = match.groupValues[2]
        // A disabled or invalid reassignment must not revive an older location.
        remove(purpose)
        if (value == "\$HOME" || '\u0000' in value) continue
        val suffix = value.removePrefix("\$HOME/")
        val unescaped = unescapeXdgPath(suffix) ?: continue
        val path = if (suffix == value) {
            absoluteSyncRulePath(unescaped)
        } else {
            // Repeated slashes after "$HOME/" still address a child of the home directory.
            home?.resolve(unescaped.trimStart('/'))?.normalize()?.takeIf { it.startsWith(home) }
        }
        val normalized = path?.normalize() ?: continue
        if (normalized != home?.normalize() && normalized != normalized.root) put(purpose, normalized.toString())
    }
}

private fun unescapeXdgPath(value: String): String? = buildString {
    var index = 0
    while (index < value.length) {
        val char = value[index++]
        when {
            char == '$' || char == '`' -> return null
            char == '\\' && index < value.length && value[index] in "\\\"\$`" -> append(value[index++])
            else -> append(char)
        }
    }
}
