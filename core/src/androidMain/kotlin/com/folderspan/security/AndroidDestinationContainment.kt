package com.folderspan.security

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes

class AndroidDestinationContainment : DestinationContainment {
    override suspend fun resolve(
        authorizedRoot: String,
        relativePath: UntrustedRelativePath,
        operation: DestinationOperation,
        noFollowPolicy: NoFollowPolicy,
    ): Result<ContainedDestination> = runCatching {
        val root = Paths.get(authorizedRoot).toAbsolutePath().normalize()
        requireDirectoryRoot(root)
        val canonicalRoot = root.toRealPath()
        val target = relativePath.segments.fold(canonicalRoot) { current, segment ->
            current.resolve(segment)
        }.normalize()
        if (!target.startsWith(canonicalRoot)) {
            throw SecurityBoundaryException("DESTINATION_ESCAPE", "Destination escapes the authorized root")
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

    private fun requireDirectoryRoot(root: Path) {
        if (
            !Files.exists(root, LinkOption.NOFOLLOW_LINKS) ||
            Files.isSymbolicLink(root) ||
            !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw SecurityBoundaryException(
                "INVALID_AUTHORIZED_ROOT",
                "Authorized destination root must be an existing non-link directory",
            )
        }
    }

    private fun verifyExistingChain(root: Path, target: Path, policy: NoFollowPolicy) {
        var current = root
        val relative = root.relativize(target)
        relative.forEachIndexed { index, segment ->
            current = current.resolve(segment)
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) return
            val attributes = Files.readAttributes(
                current,
                BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS,
            )
            val finalComponent = index == relative.nameCount - 1
            if (attributes.isSymbolicLink && (policy == NoFollowPolicy.Required || !finalComponent)) {
                throw SecurityBoundaryException(
                    "SYMLINK_DESTINATION",
                    "Destination contains a symbolic-link component",
                )
            }
            if (!finalComponent && !attributes.isDirectory) {
                throw SecurityBoundaryException(
                    "NON_DIRECTORY_ANCESTOR",
                    "Destination ancestor is not a directory",
                )
            }
        }
    }
}

private val androidDestinationContainment by lazy { AndroidDestinationContainment() }

actual fun platformDestinationContainment(): DestinationContainment = androidDestinationContainment
