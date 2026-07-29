package com.folderspan.security

actual fun platformDestinationContainment(): DestinationContainment = UnsupportedDestinationContainment

private object UnsupportedDestinationContainment : DestinationContainment {
    override suspend fun resolve(
        authorizedRoot: String,
        relativePath: UntrustedRelativePath,
        operation: DestinationOperation,
        noFollowPolicy: NoFollowPolicy,
    ): Result<ContainedDestination> = Result.failure(
        SecurityBoundaryException(
            "DESTINATION_CONTAINMENT_UNAVAILABLE",
            "Filesystem destination containment is unavailable on WebAssembly",
        )
    )
}
