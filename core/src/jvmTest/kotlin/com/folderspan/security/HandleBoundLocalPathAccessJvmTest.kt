package com.folderspan.security

import java.nio.file.Files
import kotlin.io.path.absolutePathString
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class HandleBoundLocalPathAccessJvmTest {
    private val access = platformHandleBoundLocalPathAccess()

    @Test
    fun writeFailsClosedWhenValidatedAncestorIsReplacedBySymlink() = runBlocking {
        val root = Files.createTempDirectory("handle-write-root")
        val outside = Files.createTempDirectory("handle-write-outside")
        val parent = root.resolve("pending")
        try {
            Files.createDirectory(parent)
            val destination = platformDestinationContainment().resolve(
                authorizedRoot = root.absolutePathString(),
                relativePath = UntrustedRelativePath.parse("pending/file.bin"),
                operation = DestinationOperation.Write,
            ).getOrThrow()

            parent.deleteIfExists()
            Files.createSymbolicLink(parent, outside)

            assertTrue(access.writeRange(destination, 3L, byteArrayOf(1, 2, 3), 0L).isFailure)
            assertFalse(Files.exists(outside.resolve("file.bin")))
        } finally {
            root.toFile().deleteRecursively()
            outside.toFile().deleteRecursively()
        }
    }

    @Test
    fun openedReadHandleRemainsBoundAfterPathReplacement() = runBlocking {
        val root = Files.createTempDirectory("handle-read-root")
        val outside = Files.createTempDirectory("handle-read-outside")
        val victim = root.resolve("victim.bin")
        try {
            Files.write(victim, byteArrayOf(1, 2, 3))
            val secret = outside.resolve("secret.bin")
            Files.write(secret, byteArrayOf(9, 8, 7))
            val destination = platformDestinationContainment().resolve(
                authorizedRoot = root.absolutePathString(),
                relativePath = UntrustedRelativePath.parse("victim.bin"),
                operation = DestinationOperation.Read,
            ).getOrThrow()
            val handle = access.openRead(destination).getOrThrow()
            try {
                Files.move(victim, root.resolve("original.bin"))
                Files.createSymbolicLink(victim, secret)

                assertContentEquals(byteArrayOf(1, 2, 3), handle.read(0L, 3).getOrThrow())
            } finally {
                handle.close()
            }
        } finally {
            root.toFile().deleteRecursively()
            outside.toFile().deleteRecursively()
        }
    }

    @Test
    fun createWriteMoveReadAndDeleteStayWithinAuthorizedRoot() = runBlocking {
        val root = Files.createTempDirectory("handle-lifecycle-root")
        try {
            val directory = platformDestinationContainment().resolve(
                authorizedRoot = root.absolutePathString(),
                relativePath = UntrustedRelativePath.parse("nested"),
                operation = DestinationOperation.Create,
            ).getOrThrow()
            val source = platformDestinationContainment().resolve(
                authorizedRoot = root.absolutePathString(),
                relativePath = UntrustedRelativePath.parse("nested/source.bin"),
                operation = DestinationOperation.Write,
            ).getOrThrow()
            val target = platformDestinationContainment().resolve(
                authorizedRoot = root.absolutePathString(),
                relativePath = UntrustedRelativePath.parse("nested/target.bin"),
                operation = DestinationOperation.Rename,
            ).getOrThrow()

            assertTrue(access.createDirectories(directory).getOrThrow())
            assertTrue(access.writeRange(source, 4L, byteArrayOf(4, 5, 6, 7), 0L).getOrThrow())
            assertTrue(access.move(source, target).getOrThrow())
            assertEquals(listOf("target.bin"), access.list(directory).getOrThrow().map { it.name })
            assertContentEquals(byteArrayOf(4, 5, 6, 7), access.readRange(target, 0L, 4L).getOrThrow())
            assertTrue(access.deleteFile(target).getOrThrow())
            assertTrue(access.deleteDirectory(directory).getOrThrow())
            assertFalse(Files.exists(root.resolve("nested")))
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
