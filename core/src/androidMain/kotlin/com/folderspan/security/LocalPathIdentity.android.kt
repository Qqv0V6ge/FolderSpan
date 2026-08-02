package com.folderspan.security

import java.io.File

internal actual fun canonicalLocalPathForSecurityComparison(path: String): Result<String> = runCatching {
    File(path).canonicalFile.absolutePath
}
