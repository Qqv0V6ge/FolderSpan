package com.folderspan.security

import android.system.Os
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HandleBoundLocalPathAccessAndroidDeviceTest {
    private lateinit var root: File
    private lateinit var outside: File

    @Before
    fun setUp() {
        val cacheDir = runCatching {
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        }.getOrElse {
            val smokeRoot = System.getenv("FOLDERSPAN_SMOKE_ROOT")
                ?: error("FOLDERSPAN_SMOKE_ROOT is required outside instrumentation")
            File(smokeRoot)
        }
        val suffix = System.nanoTime().toString()
        root = File(cacheDir, "handle-bound-root-$suffix").apply {
            check(mkdirs())
        }
        outside = File(cacheDir, "handle-bound-outside-$suffix").apply {
            check(mkdirs())
        }
    }

    @After
    fun tearDown() {
        val swappedAncestor = File(root, "swapped")
        runCatching { Os.remove(swappedAncestor.absolutePath) }
        root.deleteRecursively()
        outside.deleteRecursively()
    }

    @Test
    fun lifecycleUsesHandleBoundDescendants() {
        val access = platformHandleBoundLocalPathAccess()
        val directory = destination("nested/child", DestinationOperation.Create)
        val source = destination("nested/child/payload.bin", DestinationOperation.Write)
        val published = destination("nested/child/published.bin", DestinationOperation.Rename)
        val payload = "android-handle-bound".encodeToByteArray()

        assertTrue(access.createDirectories(directory).getOrThrow())
        assertTrue(access.writeRange(source, payload.size.toLong(), payload, 0L).getOrThrow())
        assertEquals(payload.size.toLong(), access.fileInfo(source).getOrThrow().size)

        val opened = access.openRead(source).getOrThrow()
        try {
            assertArrayEquals(payload, opened.read(0L, payload.size).getOrThrow())
        } finally {
            opened.close()
        }

        assertEquals(listOf("payload.bin"), access.list(directory).getOrThrow().map { it.name })
        assertTrue(access.move(source, published, replaceExisting = false).getOrThrow())
        assertFalse(access.exists(source).getOrThrow())
        assertTrue(access.exists(published).getOrThrow())
        assertTrue(access.deleteFile(published).getOrThrow())
        assertTrue(access.deleteDirectory(directory).getOrThrow())
    }

    @Test
    fun openReadRemainsBoundAfterParentPathReplacement() {
        val access = platformHandleBoundLocalPathAccess()
        val originalParent = File(root, "slot").apply { check(mkdirs()) }
        val original = "trusted-content".encodeToByteArray()
        File(originalParent, "payload.bin").writeBytes(original)
        val source = destination("slot/payload.bin", DestinationOperation.Read)

        val opened = access.openRead(source).getOrThrow()
        try {
            val renamedParent = File(root, "slot-original")
            assertTrue(originalParent.renameTo(renamedParent))
            val replacementParent = File(root, "slot").apply { check(mkdirs()) }
            File(replacementParent, "payload.bin").writeText("replacement-content")

            assertArrayEquals(original, opened.read(0L, original.size).getOrThrow())
        } finally {
            opened.close()
        }
    }

    @Test
    fun ancestorSymlinkSwapCannotRedirectWriteOutsideRoot() {
        val access = platformHandleBoundLocalPathAccess()
        val originalAncestor = File(root, "swapped").apply { check(mkdirs()) }
        val protected = File(outside, "protected.bin").apply { writeText("outside-original") }
        val destination = destination("swapped/protected.bin", DestinationOperation.Write)

        assertTrue(originalAncestor.renameTo(File(root, "swapped-original")))
        Os.symlink(outside.absolutePath, File(root, "swapped").absolutePath)

        val result = access.writeRange(
            destination = destination,
            fileSize = 8L,
            data = "attacker".encodeToByteArray(),
            offset = 0L,
        )

        assertTrue("ancestor symlink swap must fail closed", result.isFailure)
        assertEquals("outside-original", protected.readText())
    }

    @Test
    fun noReplaceMovePreservesExistingDestination() {
        val access = platformHandleBoundLocalPathAccess()
        val sourceFile = File(root, "source.bin").apply { writeText("new-content") }
        val destinationFile = File(root, "destination.bin").apply { writeText("existing-content") }
        val source = destination(sourceFile.name, DestinationOperation.Rename)
        val destination = destination(destinationFile.name, DestinationOperation.Rename)

        val result = access.move(source, destination, replaceExisting = false)

        assertTrue("exclusive publication must reject an existing destination", result.isFailure)
        assertEquals("new-content", sourceFile.readText())
        assertEquals("existing-content", destinationFile.readText())
    }

    private fun destination(relativePath: String, operation: DestinationOperation): ContainedDestination {
        val relative = UntrustedRelativePath.parse(relativePath)
        return ContainedDestination(
            authorizedRoot = root.canonicalPath,
            targetPath = File(root, relative.normalized).absolutePath,
            relativePath = relative,
            operation = operation,
            noFollowPolicy = NoFollowPolicy.Required,
        )
    }
}
