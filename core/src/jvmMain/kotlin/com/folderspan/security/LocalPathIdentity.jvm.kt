package com.folderspan.security

import java.io.File
import java.util.Locale

internal actual fun canonicalLocalPathForSecurityComparison(path: String): Result<String> = runCatching {
    val canonical = File(path).canonicalFile.absolutePath
    val osName = System.getProperty("os.name").lowercase(Locale.ROOT)
    if (osName.contains("win") || osName.contains("mac")) canonical.lowercase(Locale.ROOT) else canonical
}
