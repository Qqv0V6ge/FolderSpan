package com.folderspan.security

/**
 * Converts the relative suffix used by transfer manifests into validated segments.
 *
 * Transfer collectors historically represented a relative suffix with one leading
 * endpoint separator. Exactly one separator is accepted for compatibility; a
 * second separator remains visible to [UntrustedRelativePath] and is rejected.
 */
fun parseTransferRelativePath(value: String): UntrustedRelativePath {
    if (value.isEmpty()) return UntrustedRelativePath.root()
    val relative = if (value.first() == '/' || value.first() == '\\') {
        value.drop(1)
    } else {
        value
    }
    if (relative.isEmpty()) return UntrustedRelativePath.root()
    return UntrustedRelativePath.parse(relative)
}

fun joinValidatedTransferPath(
    rootPath: String,
    relativePath: UntrustedRelativePath,
    separator: String,
): String {
    if (relativePath.segments.isEmpty()) return rootPath
    val pathSeparator = separator.ifBlank { "/" }
    val normalizedRoot = rootPath.trimEnd('/', '\\')
    val prefix = when {
        normalizedRoot.isNotEmpty() -> normalizedRoot
        rootPath.startsWith('\\') -> "\\"
        else -> "/"
    }
    val joiner = if (prefix.endsWith(pathSeparator)) "" else pathSeparator
    return prefix + joiner + relativePath.segments.joinToString(pathSeparator)
}

fun relativePathWithinEndpointRoot(
    authorizedRoot: String,
    targetPath: String,
    separator: String,
    allowRoot: Boolean = true,
): UntrustedRelativePath {
    val normalizedRoot = normalizeEndpointPathForBoundary(authorizedRoot, separator)
    val normalizedTarget = normalizeEndpointPathForBoundary(targetPath, separator)
    if (normalizedTarget == normalizedRoot) {
        if (allowRoot) return UntrustedRelativePath.root()
        throw SecurityBoundaryException(
            "TRAVERSAL_CYCLE",
            "Endpoint entry repeats the authorized root",
        )
    }
    val prefix = if (normalizedRoot.endsWith('/')) normalizedRoot else "$normalizedRoot/"
    if (!normalizedTarget.startsWith(prefix)) {
        throw SecurityBoundaryException(
            "DESTINATION_ESCAPE",
            "Endpoint path escapes the authorized root",
        )
    }
    return UntrustedRelativePath.parse(normalizedTarget.removePrefix(prefix))
}

suspend fun resolveContainedTransferPath(
    authorizedRoot: String,
    relativePath: UntrustedRelativePath,
    operation: DestinationOperation,
): Result<String> = resolveContainedTransferDestination(
    authorizedRoot = authorizedRoot,
    relativePath = relativePath,
    operation = operation,
).map { destination -> destination.targetPath }

suspend fun resolveContainedTransferDestination(
    authorizedRoot: String,
    relativePath: UntrustedRelativePath,
    operation: DestinationOperation,
): Result<ContainedDestination> {
    if (relativePath.segments.isEmpty()) {
        return resolveContainedAbsoluteDestination(authorizedRoot, operation)
    }
    return platformDestinationContainment()
        .resolve(
            authorizedRoot = authorizedRoot,
            relativePath = relativePath,
            operation = operation,
        )
}

suspend fun resolveContainedAbsoluteTarget(
    targetPath: String,
    operation: DestinationOperation,
): Result<String> = resolveContainedAbsoluteDestination(targetPath, operation)
    .map { destination -> destination.targetPath }

suspend fun resolveContainedAbsoluteDestination(
    targetPath: String,
    operation: DestinationOperation,
): Result<ContainedDestination> = runCatching {
    val (parent, name) = absoluteParentAndName(targetPath)
    platformDestinationContainment()
        .resolve(
            authorizedRoot = parent,
            relativePath = UntrustedRelativePath.parse(name),
            operation = operation,
        )
        .getOrThrow()
}

private fun absoluteParentAndName(targetPath: String): Pair<String, String> {
    if (targetPath.isBlank()) {
        throw SecurityBoundaryException("EMPTY_PATH", "Absolute destination path is empty")
    }
    val normalized = targetPath.trimEnd('/', '\\')
    if (normalized.isEmpty() || normalized.length == 2 && normalized[1] == ':') {
        throw SecurityBoundaryException(
            "INVALID_DESTINATION_ROOT",
            "A filesystem root cannot be used as a transfer target",
        )
    }
    val separatorIndex = maxOf(normalized.lastIndexOf('/'), normalized.lastIndexOf('\\'))
    if (separatorIndex < 0 || separatorIndex == normalized.lastIndex) {
        throw SecurityBoundaryException(
            "INVALID_DESTINATION_PATH",
            "Transfer target must have an existing parent directory",
        )
    }
    val parent = when {
        separatorIndex == 0 -> normalized.substring(0, 1)
        separatorIndex == 2 && normalized[1] == ':' -> normalized.substring(0, 3)
        else -> normalized.substring(0, separatorIndex)
    }
    return parent to normalized.substring(separatorIndex + 1)
}

private fun normalizeEndpointPathForBoundary(path: String, separator: String): String {
    val separatorChar = separator.ifBlank { "/" }.firstOrNull() ?: '/'
    val normalized = path
        .trim()
        .replace(separatorChar, '/')
        .replace('\\', '/')
        .replace(Regex("/+"), "/")
    return when {
        normalized == "/" -> "/"
        normalized.endsWith(":/") -> normalized
        else -> normalized.trimEnd('/')
    }
}
