package com.folderspan.service.network

import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.UntrustedRelativePath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RemoteEntryAdmissionTest {
    @Test
    fun remoteEntryNameRejectsTraversalAbsoluteMixedAndEncodedSeparators() {
        listOf(
            "../escape",
            "..\\escape",
            "/absolute",
            "\\\\server\\share",
            "C:\\escape",
            "nested/file",
            "nested\\file",
            "encoded%2Ffile",
            "encoded%5Cfile",
        ).forEach { name ->
            assertFailsWith<SecurityBoundaryException>(name) {
                requireSafeRemoteEntryName(name)
            }
        }
        assertEquals("report.txt", requireSafeRemoteEntryName("report.txt"))
    }

    @Test
    fun remoteEntryNameMustMatchValidatedPathLeaf() {
        val relativePath = UntrustedRelativePath.parse("folder/report.txt")

        assertEquals(
            "report.txt",
            requireMatchingRemoteEntryName("report.txt", relativePath),
        )
        assertFailsWith<SecurityBoundaryException> {
            requireMatchingRemoteEntryName("other.txt", relativePath)
        }
    }

    @Test
    fun remoteDirectoryListingAcceptsExactLimitAndStopsAtOneOver() {
        assertEquals(
            listOf("0", "1", "2", "3"),
            collectBoundedRemoteDirectoryEntries(
                entries = 0 until 4,
                maxEntries = 4,
                transform = { value -> value.toString() },
            ),
        )

        var pulled = 0
        val unboundedEntries = sequence {
            while (true) {
                pulled += 1
                yield(pulled)
            }
        }.asIterable()

        assertFailsWith<SecurityBoundaryException> {
            collectBoundedRemoteDirectoryEntries(
                entries = unboundedEntries,
                maxEntries = 4,
                transform = { value -> value.toString() },
            )
        }
        assertEquals(5, pulled)
    }
}
