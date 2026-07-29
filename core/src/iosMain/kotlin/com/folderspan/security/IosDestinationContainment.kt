package com.folderspan.security

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

class IosDestinationContainment(
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : DestinationContainment {
    override suspend fun resolve(
        authorizedRoot: String,
        relativePath: UntrustedRelativePath,
        operation: DestinationOperation,
        noFollowPolicy: NoFollowPolicy,
    ): Result<ContainedDestination> = runCatching {
        val root = authorizedRoot.toPath(normalize = true)
        val rootMetadata = fileSystem.metadataOrNull(root)
        if (
            rootMetadata == null ||
            rootMetadata.symlinkTarget != null ||
            !rootMetadata.isDirectory
        ) {
            throw SecurityBoundaryException(
                "INVALID_AUTHORIZED_ROOT",
                "Authorized destination root must be an existing non-link directory",
            )
        }
        val canonicalRoot = fileSystem.canonicalize(root)
        val target = relativePath.segments.fold(canonicalRoot) { current, segment ->
            current / segment
        }
        verifyExistingChain(canonicalRoot, target, noFollowPolicy)
        ContainedDestination(
            authorizedRoot = canonicalRoot.toString(),
            targetPath = target.toString(),
            relativePath = relativePath,
            operation = operation,
            noFollowPolicy = noFollowPolicy,
        )
    }

    private fun verifyExistingChain(root: Path, target: Path, policy: NoFollowPolicy) {
        var current = root
        val segments = relativeSegments(root, target)
        segments.forEachIndexed { index, segment ->
            current = current / segment
            val metadata = fileSystem.metadataOrNull(current) ?: return
            val finalComponent = index == segments.lastIndex
            if (metadata.symlinkTarget != null && (policy == NoFollowPolicy.Required || !finalComponent)) {
                throw SecurityBoundaryException(
                    "SYMLINK_DESTINATION",
                    "Destination contains a symbolic-link component",
                )
            }
            if (!finalComponent && !metadata.isDirectory) {
                throw SecurityBoundaryException(
                    "NON_DIRECTORY_ANCESTOR",
                    "Destination ancestor is not a directory",
                )
            }
        }
    }

    private fun relativeSegments(root: Path, target: Path): List<String> {
        val rootSegments = root.segments
        val targetSegments = target.segments
        if (
            targetSegments.size < rootSegments.size ||
            targetSegments.take(rootSegments.size) != rootSegments
        ) {
            throw SecurityBoundaryException("DESTINATION_ESCAPE", "Destination escapes the authorized root")
        }
        return targetSegments.drop(rootSegments.size)
    }
}

private val iosDestinationContainment by lazy { IosDestinationContainment() }

actual fun platformDestinationContainment(): DestinationContainment = iosDestinationContainment
