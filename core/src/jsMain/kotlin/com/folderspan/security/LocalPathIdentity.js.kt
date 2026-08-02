package com.folderspan.security

internal actual fun canonicalLocalPathForSecurityComparison(path: String): Result<String> = runCatching {
    require(path.isNotBlank())
    path.trim().replace('\\', '/').lowercase()
}
