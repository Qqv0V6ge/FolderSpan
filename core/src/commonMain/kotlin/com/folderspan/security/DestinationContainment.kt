package com.folderspan.security

enum class DestinationOperation {
    Read,
    Write,
    Create,
    Rename,
    Delete,
    ArchiveExtract,
}

enum class NoFollowPolicy {
    Required,
    ExistingAncestorsOnly,
}

data class ContainedDestination(
    val authorizedRoot: String,
    val targetPath: String,
    val relativePath: UntrustedRelativePath,
    val operation: DestinationOperation,
    val noFollowPolicy: NoFollowPolicy,
)

interface DestinationContainment {
    suspend fun resolve(
        authorizedRoot: String,
        relativePath: UntrustedRelativePath,
        operation: DestinationOperation,
        noFollowPolicy: NoFollowPolicy = NoFollowPolicy.Required,
    ): Result<ContainedDestination>
}

expect fun platformDestinationContainment(): DestinationContainment
