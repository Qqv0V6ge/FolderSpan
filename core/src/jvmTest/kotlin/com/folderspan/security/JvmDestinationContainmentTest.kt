package com.folderspan.security

import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class JvmDestinationContainmentTest {
    private val containment = JvmDestinationContainment()

    @Test
    fun safeDestinationRemainsInsideCanonicalRoot() = runBlocking {
        val root = Files.createTempDirectory("containment-safe")
        try {
            Files.createDirectory(root.resolve("nested"))

            val result = containment.resolve(
                authorizedRoot = root.absolutePathString(),
                relativePath = UntrustedRelativePath.parse("nested/file.txt"),
                operation = DestinationOperation.Create,
            )

            assertTrue(result.isSuccess)
            assertEquals(
                root.toRealPath().resolve("nested/file.txt").toString(),
                result.getOrThrow().targetPath,
            )
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun symlinkEscapeIsRejected() = runBlocking {
        val root = Files.createTempDirectory("containment-root")
        val outside = Files.createTempDirectory("containment-outside")
        try {
            Files.createSymbolicLink(root.resolve("escape"), outside)

            val result = containment.resolve(
                authorizedRoot = root.absolutePathString(),
                relativePath = UntrustedRelativePath.parse("escape/stolen.txt"),
                operation = DestinationOperation.Write,
            )

            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is SecurityBoundaryException)
        } finally {
            root.toFile().deleteRecursively()
            outside.toFile().deleteRecursively()
        }
    }

    @Test
    fun revalidationRejectsAncestorReplacedBySymlink() = runBlocking {
        val root = Files.createTempDirectory("containment-swap-root")
        val outside = Files.createTempDirectory("containment-swap-outside")
        val parent = root.resolve("pending")
        try {
            Files.createDirectory(parent)
            val relative = UntrustedRelativePath.parse("pending/file.txt")
            assertTrue(
                containment.resolve(root.absolutePathString(), relative, DestinationOperation.Create).isSuccess,
            )

            parent.deleteIfExists()
            Files.createSymbolicLink(parent, outside)

            val afterSwap = containment.resolve(
                root.absolutePathString(),
                relative,
                DestinationOperation.Create,
            )
            assertTrue(afterSwap.isFailure)
        } finally {
            root.toFile().deleteRecursively()
            outside.toFile().deleteRecursively()
        }
    }
}
