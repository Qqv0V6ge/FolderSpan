package com.folderspan.sync.rules

import com.folderspan.service.webui.WebUiHostInfo
import com.folderspan.utils.isPathInsideRootLexically

data class SyncRuleEnvironment(
    val os: String,
    val osVersion: String,
    val arch: String,
    val deviceName: String,
    val deviceType: String,
    val directories: Map<String, String>,
    val hostId: String,
)

expect suspend fun syncRuleEnvironment(): SyncRuleEnvironment

/** Checks an existing directory without creating files or granting new access. */
expect suspend fun checkRuleDirectory(path: String, write: Boolean): Boolean

internal fun syncRuleArchitecture(value: String): String = when (val arch = value.lowercase()) {
    "aarch64", "arm64-v8a" -> "arm64"
    "amd64", "x64" -> "x86_64"
    "i386", "i486", "i586", "i686" -> "x86"
    "armeabi-v7a" -> "armv7"
    else -> arch
}

internal fun WebUiHostInfo?.toSyncRuleEnvironment() = SyncRuleEnvironment(
    os = this?.os.orEmpty(),
    osVersion = this?.osVersion.orEmpty(),
    arch = this?.arch.orEmpty(),
    deviceName = this?.deviceName.orEmpty(),
    deviceType = this?.deviceType.orEmpty(),
    directories = this?.directories?.filter { (purpose, path) ->
        purpose in SyncRuleVariables.directories && os.isNotBlank() &&
            (separator == "/" || separator == "\\") &&
            !isPathInsideRootLexically(cache, path, separator) &&
            roots.any { isPathInsideRootLexically(it.path, path, separator) }
    }.orEmpty(),
    hostId = this?.deviceId.orEmpty(),
)
