package com.folderspan.security

import platform.Foundation.NSURL

internal actual fun canonicalLocalPathForSecurityComparison(path: String): Result<String> = runCatching {
    require(path.isNotBlank())
    val fileUrl = requireNotNull(NSURL.fileURLWithPath(path))
    val resolved = requireNotNull(fileUrl.URLByResolvingSymlinksInPath)
    val standardized = requireNotNull(resolved.URLByStandardizingPath)
    requireNotNull(standardized.path).lowercase()
}
