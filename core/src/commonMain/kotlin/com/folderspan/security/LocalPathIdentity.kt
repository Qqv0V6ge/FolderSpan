package com.folderspan.security

/** Resolves a local path to a platform-normalized, symlink-resolved comparison identity. */
internal expect fun canonicalLocalPathForSecurityComparison(path: String): Result<String>
