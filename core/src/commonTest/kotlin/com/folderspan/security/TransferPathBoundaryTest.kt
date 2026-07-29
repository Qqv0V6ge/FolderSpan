package com.folderspan.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TransferPathBoundaryTest {
    @Test
    fun transferSuffixAcceptsOneCompatibilitySeparator() {
        assertEquals(
            listOf("folder", "file.txt"),
            parseTransferRelativePath("/folder/file.txt").segments,
        )
        assertEquals(
            listOf("folder", "file.txt"),
            parseTransferRelativePath("\\folder\\file.txt").segments,
        )
        assertEquals(UntrustedRelativePath.root(), parseTransferRelativePath(""))
    }

    @Test
    fun transferSuffixRejectsEscapesAndAbsolutePrefixes() {
        listOf(
            "../escape",
            "/../escape",
            "//server/share",
            "\\\\server\\share",
            "/C:/escape",
            "/safe/%2fescape",
            "/safe/%252fescape",
        ).forEach { value ->
            assertFailsWith<SecurityBoundaryException> {
                parseTransferRelativePath(value)
            }
        }
    }

    @Test
    fun validatedJoinUsesOnlyParsedSegments() {
        val relative = parseTransferRelativePath("/folder/file.txt")

        assertEquals("/target/folder/file.txt", joinValidatedTransferPath("/target", relative, "/"))
        assertEquals(
            "C:\\target\\folder\\file.txt",
            joinValidatedTransferPath("C:\\target", relative, "\\"),
        )
    }

    @Test
    fun endpointRelativePathRequiresAStrictRootBoundary() {
        assertEquals(
            listOf("folder", "file.txt"),
            relativePathWithinEndpointRoot(
                authorizedRoot = "/sync/root",
                targetPath = "/sync/root/folder/file.txt",
                separator = "/",
            ).segments,
        )
        assertEquals(
            UntrustedRelativePath.root(),
            relativePathWithinEndpointRoot("C:\\sync", "C:\\sync\\", "\\"),
        )
        assertFailsWith<SecurityBoundaryException> {
            relativePathWithinEndpointRoot("/sync/root", "/sync/root-escape/file", "/")
        }
        assertFailsWith<SecurityBoundaryException> {
            relativePathWithinEndpointRoot("/sync/root", "/sync/root/../escape", "/")
        }
        assertFailsWith<SecurityBoundaryException> {
            relativePathWithinEndpointRoot("/sync/root", "/sync/root", "/", allowRoot = false)
        }
    }
}
